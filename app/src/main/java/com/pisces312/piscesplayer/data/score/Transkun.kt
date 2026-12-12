// Transkun v2 inference adapted from Yujia Yan (MIT, assets/licenses/Transkun.txt).
package com.pisces312.piscesplayer.data.score

import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import com.pisces312.piscesplayer.data.rhythm.RealFft
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.expm1
import kotlin.math.ln
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private const val RATE = 44100
private const val FFT = 4096
private const val HOP = 1024
private const val MELS = 229
private const val WINDOWS = 6
private const val SYMBOLS = 90
private const val WIDTH = 256

private fun File.floats(): FloatArray {
    val buffer = ByteBuffer.wrap(readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(buffer.remaining()).also { buffer.get(it) }
}

private const val SAMPLES = RATE * 16
private const val FRAMES = (SAMPLES + HOP - 1) / HOP + 1
private const val BATCH = 3

internal class PianoPcm(private val file: RandomAccessFile, private val rate: Int, val channels: Int) {
    init { require(channels in 1..2 && rate > 0) }

    private val sourceFrames = file.length() / (channels * 2)
    val frames = (sourceFrames * RATE + rate - 1) / rate
    private val bytes = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN)
    private val radius = 16
    private val phases by lazy {
        val cutoff = minOf(1.0, RATE.toDouble() / rate)
        Array(1024) { phase ->
            val taps = DoubleArray(radius * 2) { i ->
                val t = i - radius + 1 - phase / 1024.0
                val x = PI * t * cutoff
                (if (x == 0.0) 1.0 else sin(x) / x) * (.5 + .5 * cos(PI * t / radius))
            }
            val sum = taps.sum()
            FloatArray(taps.size) { (taps[it] / sum).toFloat() }
        }
    }

    fun read(start: Long, signals: Array<FloatArray>, check: () -> Unit) {
        signals.forEach { it.fill(0f) }
        var first = maxOf(0L, start)
        val end = minOf(frames, start + SAMPLES)
        while (first < end) {
            check()
            val base = maxOf(0L, first * rate / RATE - radius)
            val count = minOf(sourceFrames - base, bytes.capacity().toLong() / (2 * channels)).toInt()
            file.seek(base * channels * 2)
            file.readFully(bytes.array(), 0, count * channels * 2)
            val limit = if (base + count == sourceFrames) end else minOf(end, (base + count - radius) * RATE / rate)
            while (first < limit) {
                val index = (first * rate / RATE - base).toInt()
                val pos = (first - start).toInt() + FFT / 2
                val taps = if (rate == RATE) null else phases[((first * rate % RATE) * 1024 / RATE).toInt()]
                for (c in signals.indices) {
                    var sample = 0f
                    if (taps == null) sample = bytes.getShort((index * channels + c) * 2).toFloat()
                    else for (i in taps.indices) {
                        val j = index + i - radius + 1
                        if (j in 0 until count) sample += taps[i] * bytes.getShort((j * channels + c) * 2)
                    }
                    signals[c][pos] = sample / 32768f
                }
                first++
            }
        }
    }
}

private class Spectrum(folder: File) {
    private val fft = RealFft(FFT)
    private val windows = File(folder, "windows.f32").floats().let { data ->
        Array(WINDOWS) { data.copyOfRange(it * FFT, (it + 1) * FFT) }
    }
    private val filters = File(folder, "mel.f32").floats().let { data ->
        data.indices.filter { data[it] != 0f }.map { Bin(it / MELS, it % MELS, data[it]) }.toTypedArray()
    }
    private data class Bin(val index: Int, val band: Int, val weight: Float)

    fun compute(signals: Array<FloatArray>, check: () -> Unit): FloatArray {
        val channels = signals.size
        val frames = FRAMES
        var sum = 0.0
        var square = 0.0
        for (signal in signals) for (frame in 0 until frames) {
            if (frame % 16 == 0) check()
            for (i in frame * HOP until frame * HOP + FFT) {
                val x = signal[i].toDouble()
                sum += x
                square += x * x
            }
        }
        val count = channels * frames * FFT
        val mean = (sum / count).toFloat()
        val std = sqrt(maxOf(0.0, square - sum * sum / count) / (count - 1)).toFloat()
        val magnitude = FloatArray(FFT / 2 + 1)
        val out = FloatArray(frames * MELS * WINDOWS)
        for (signal in signals) for (i in signal.indices) signal[i] = (signal[i] - mean) / (std + 1e-8f)
        for (signal in signals) for (frame in 0 until frames) {
            if (frame % 16 == 0) check()
            for (w in windows.indices) {
                fft.magnitude(signal, frame * HOP, windows[w], magnitude)
                for (k in filters.indices) {
                    val filter = filters[k]
                    val value = magnitude[filter.index]
                    out[(frame * MELS + filter.band) * WINDOWS + w] += value * value / FFT * filter.weight
                }
            }
        }
        val base = ln(1e-5f)
        for (i in out.indices) out[i] = (ln(out[i] / channels + 1e-5f) - base) / -base
        return out
    }
}

internal data class PianoInterval(val symbol: Int, val from: Int, val to: Int) {
    val pitch get() = when (symbol) {
        0 -> -64
        1 -> -67
        else -> symbol + 19
    }
}

private fun decode(scores: FloatBuffer, base: Int, forced: IntArray, check: () -> Unit): List<PianoInterval> = buildList {
    val best = FloatArray(FRAMES)
    val next = IntArray(FRAMES)
    repeat(BATCH) { local ->
        val symbol = base + local
        val offset = local * FRAMES * FRAMES
        for (start in FRAMES - 1 downTo 0) {
            if (start % 32 == 0) check()
            var value = if (start + 1 < FRAMES) best[start + 1] else 0f
            var chosen = 0
            for (end in start + 1 until FRAMES) {
                val candidate = scores[offset + end * FRAMES + start] + best[end]
                if (candidate > value) {
                    value = candidate
                    chosen = end
                }
            }
            best[start] = value + maxOf(0f, scores[offset + start * FRAMES + start])
            next[start] = chosen
        }
        var i = forced[symbol]
        while (i < FRAMES) {
            if (scores[offset + i * FRAMES + i] > 0) add(PianoInterval(symbol, i, i))
            if (next[i] > 0) add(PianoInterval(symbol, i, next[i]))
            i = if (next[i] > 0) next[i] else i + 1
        }
    }
}

internal data class PianoEvent(val interval: PianoInterval, val velocity: Int, val start: Double, val end: Double,
                 val onset: Boolean, val offset: Boolean)

private fun shift(logit: Float): Double {
    val x = logit.toDouble()
    val centered = if (abs(x) < .01) x / 12 - x * x * x / 720 else .5 + 1 / expm1(x) - 1 / x
    return (centered / .99).coerceIn(-.5, .5)
}

internal class Transkun private constructor(
    private val spectrum: Spectrum,
    private val encoder: OrtSession,
    private val projection: OrtSession,
    private val head: OrtSession,
    private val options: OrtSession.RunOptions,
    private val check: () -> Unit,
) {
    companion object {
        suspend fun <T> run(folder: File, cpuThreads: Int, block: (Transkun) -> T): T =
            OrtSession.RunOptions().use { options ->
                coroutineScope {
                    val check = { ensureActive() }
                    val cancelRun = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            options.setTerminate(true)
                        }
                    }
                    fun session(name: String) = OrtSession.SessionOptions().use {
                        check()
                        it.setIntraOpNumThreads(cpuThreads)
                        it.setInterOpNumThreads(1)
                        it.addConfigEntry("session.intra_op.allow_spinning", "0")
                        it.setCPUArenaAllocator(false)
                        it.setMemoryPatternOptimization(false)
                        OrtEnvironment.getEnvironment().createSession(File(folder, "$name.onnx").absolutePath, it)
                    }
                    try {
                        session("encoder").use { encoder ->
                            session("projection").use { projection ->
                                session("attributes").use { head ->
                                    check()
                                    block(Transkun(Spectrum(folder), encoder, projection, head, options, check))
                                }
                            }
                        }
                    } catch (failure: OrtException) {
                        check()
                        throw failure
                    } finally {
                        cancelRun.cancel()
                    }
                }
            }
    }

    private val ort = OrtEnvironment.getEnvironment()
    private fun buffer(size: Int) = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val scores = buffer(BATCH * FRAMES * FRAMES)
    private val chunk = buffer(BATCH * FRAMES * WIDTH)

    fun window(signals: Array<FloatArray>, forced: IntArray = IntArray(SYMBOLS)): List<PianoEvent> {
        val data = spectrum.compute(signals, check)
        val shape = longArrayOf(1, FRAMES.toLong(), MELS.toLong(), WINDOWS.toLong())
        val f = FRAMES.toLong()
        val n = BATCH.toLong()
        OnnxTensor.createTensor(ort, FloatBuffer.wrap(data), shape).use { input ->
            encoder.run(mapOf("features" to input), options).use { result ->
                val context = result[0] as OnnxTensor
                OnnxTensor.createTensor(ort, scores, longArrayOf(1, n, f, f)).use { matrix ->
                    OnnxTensor.createTensor(ort, chunk, longArrayOf(1, n, f, WIDTH.toLong())).use { vectors ->
                        val outputs = mapOf("scores" to matrix, "chunk" to vectors)
                        return buildList {
                            for (base in 0 until SYMBOLS step BATCH) {
                                check()
                                OnnxTensor.createTensor(ort, LongArray(BATCH) { base.toLong() + it }).use { ids ->
                                    projection.run(mapOf("context" to context, "ids" to ids), emptySet(), outputs, options).use {
                                        val path = decode(scores, base, forced, check)
                                        if (path.isNotEmpty()) addAll(attributes(path, base))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun attributes(path: List<PianoInterval>, base: Int): List<PianoEvent> {
        fun endpoints(first: Boolean): OnnxTensor {
            val values = FloatArray(path.size * WIDTH)
            val context = chunk.duplicate()
            path.forEachIndexed { i, item ->
                val frame = if (first) item.from else item.to
                context.position(((item.symbol - base) * FRAMES + frame) * WIDTH)
                context.get(values, i * WIDTH, WIDTH)
            }
            return OnnxTensor.createTensor(ort, FloatBuffer.wrap(values), longArrayOf(path.size.toLong(), WIDTH.toLong()))
        }
        endpoints(true).use { a ->
            endpoints(false).use { b ->
                head.run(mapOf("first" to a, "last" to b), options).use { attrs ->
                    val velocity = (attrs[0] as OnnxTensor).floatBuffer
                    val fine = (attrs[1] as OnnxTensor).floatBuffer
                    val last = DoubleArray(SYMBOLS)
                    return path.mapIndexed { i, p ->
                        val v = (0 until 128).maxBy { velocity[i * 128 + it] }
                        val from = maxOf(last[p.symbol], (p.from + shift(fine[i * 4])) * HOP / RATE)
                        val to = maxOf(from + 1e-8, (p.to + shift(fine[i * 4 + 1])) * HOP / RATE)
                        last[p.symbol] = to
                        PianoEvent(p, v, from, to, p.from > 0 || fine[i * 4 + 2] > 0,
                            p.to < Math.round(SAMPLES.toDouble() / HOP) || fine[i * 4 + 3] > 0)
                    }
                }
            }
        }
    }

    fun transcribe(pcm: PianoPcm, progress: (Float) -> Unit): List<PianoEvent> {
        val padding = SAMPLES / 2
        val step = (padding + HOP - 1) / HOP
        val stride = step.toLong() * HOP
        val windowCount = (pcm.frames + SAMPLES + stride - 1) / stride
        val forced = IntArray(SYMBOLS) { padding / HOP }
        val tracks = Array(SYMBOLS) { mutableListOf<PianoEvent>() }
        val signals = Array(pcm.channels) { FloatArray((FRAMES - 1) * HOP + FFT) }
        progress(0f)
        for (index in 0 until windowCount) {
            check()
            val start = index * stride - padding
            pcm.read(start, signals, check)
            val events = window(signals, forced)
            forced.fill(0)
            for (event in events) {
                val symbol = event.interval.symbol
                if (event.offset) forced[symbol] = maxOf(0, event.interval.to - step)
                val track = tracks[symbol]
                val previous = track.lastOrNull()
                val time = start.toDouble() / RATE
                val cur = event.copy(start = maxOf(0.0, time + event.start), end = maxOf(0.0, time + event.end))
                if (previous != null && cur.start < previous.end) {
                    track[track.lastIndex] = if (cur.onset) cur else
                        previous.copy(end = maxOf(previous.end, cur.end), offset = cur.offset)
                } else if (cur.onset) track.add(cur)
            }
            progress((index + 1).toFloat() / windowCount)
        }
        return tracks.flatMap { track ->
            track.filterIndexed { i, event -> (event.offset || i == track.lastIndex) && event.end > event.start }
        }.sortedBy { it.start }
    }
}
