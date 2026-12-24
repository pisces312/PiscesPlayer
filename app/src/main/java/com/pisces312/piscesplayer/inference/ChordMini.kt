package com.pisces312.piscesplayer.inference

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.pisces312.piscesplayer.data.chords.CHORD_MINI_MAX_DURATION_MS
import com.pisces312.piscesplayer.data.chords.ChordAnalyzer
import com.pisces312.piscesplayer.data.chords.ChordMiniSmoothing
import com.pisces312.piscesplayer.data.chords.ChordSegment
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import io.github.pisces312.inference.pcm.readPcmBytes
import io.github.pisces312.music.score.ChordSymbol
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

private const val RATE = 22050
private const val HOP = 2048
private const val BINS = 144
private const val CLASSES = 170
private const val WINDOW = 108
private const val BATCH = 16

internal fun inferChordMini(
    pcm: FileChannel,
    rate: Int,
    channels: Int,
    plan: ByteArray,
    vocabulary: List<String>,
    model: File,
    smoothing: ChordMiniSmoothing = ChordMiniSmoothing.STANDARD,
    check: () -> Unit,
): ChordTimeline {
    require(rate > 0 && channels > 0)
    val frames = pcm.size() / (channels * 2)
    val duration = (frames * 1000.0 / rate).roundToLong().coerceAtLeast(1)
    require(duration <= CHORD_MINI_MAX_DURATION_MS)
    val features = ChordMiniPlan(plan).features(resampleChordMini(pcm, rate, channels, check), check)
    val totalFrames = features.size / BINS
    val segments = mutableListOf<ChordSegment>()
    val symbols = vocabulary.map(::chordMiniSymbol)
    require(symbols.size == CLASSES)
    val environment = OrtEnvironment.getEnvironment()
    val batchFrames = BATCH * WINDOW
    val input = FloatArray(batchFrames * BINS)
    OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        check()
        environment.createSession(model.absolutePath, options).use { session ->
            for (first in 0 until totalFrames step batchFrames) {
                check()
                val validFrames = minOf(batchFrames, totalFrames - first)
                input.fill(0f)
                features.copyInto(input, 0, first * BINS, (first + validFrames) * BINS)
                OnnxTensor.createTensor(
                    environment, FloatBuffer.wrap(input), longArrayOf(BATCH.toLong(), WINDOW.toLong(), BINS.toLong()),
                ).use { tensor ->
                    session.run(mapOf("features" to tensor)).use { batch ->
                        val logits = (batch[0] as OnnxTensor).floatBuffer
                        for (index in 0 until validFrames) {
                            val time = ((first + index) * (HOP * 1000.0 / RATE)).roundToLong()
                            if (time >= duration) break
                            val label = smoothedChordIndex(logits, index, smoothing)
                            val symbol = symbols[label]
                            val uncertain = vocabulary[label] == "X"
                            val previous = segments.lastOrNull()
                            if (previous == null || previous.symbol != symbol || previous.uncertain != uncertain) {
                                segments += ChordSegment(time, symbol, uncertain)
                            }
                        }
                    }
                }
            }
        }
    }
    return ChordTimeline(duration, segments, ChordAnalyzer.estimateKey(segments, duration))
}

internal fun chordMiniSymbol(label: String): ChordSymbol {
    if (label == "N" || label == "X") return ChordSymbol.NoChord
    val root = label.substringBefore(':')
    val quality = label.substringAfter(':', "")
    val suffix = when (quality) {
        "min", "minmaj7" -> "m"
        "min7" -> "m7"
        "min6" -> "m6"
        "maj6" -> "6"
        "hdim7" -> "m7b5"
        else -> quality
    }
    return requireNotNull(ChordSymbol.parse(root + suffix))
}

internal fun smoothedChordIndex(logits: FloatBuffer, frame: Int, smoothing: ChordMiniSmoothing): Int {
    val radius = smoothing.frames / 2
    val start = maxOf(frame / WINDOW * WINDOW, frame - radius)
    val end = minOf(frame / WINDOW * WINDOW + WINDOW - 1, frame + radius)
    var best = 0
    var bestScore = Float.NEGATIVE_INFINITY
    for (label in 0 until CLASSES) {
        var total = 0f
        for (neighbor in start..end) total += logits.get(neighbor * CLASSES + label)
        if (total > bestScore) {
            best = label
            bestScore = total
        }
    }
    return best
}

internal fun resampleChordMini(pcm: FileChannel, rate: Int, channels: Int, check: () -> Unit): FloatArray {
    require(rate in 8_000..384_000 && channels in 1..32)
    val bytesPerFrame = channels * 2
    val frames = (pcm.size() / bytesPerFrame).toInt()
    val result = FloatArray(((frames.toLong() * RATE + rate - 1) / rate).toInt())
    val radius = 32
    val block = 4096
    val gcd = java.math.BigInteger.valueOf(rate.toLong()).gcd(java.math.BigInteger.valueOf(RATE.toLong())).toInt()
    val phases = RATE / gcd
    val step = rate / gcd
    val cutoff = minOf(1.0, RATE.toDouble() / rate) * 0.94
    val kernels = if (rate == RATE) emptyArray() else Array(phases) { phase ->
        FloatArray(radius * 2) { i ->
            val x = i - radius + 1 - phase.toDouble() / phases
            val taper = 0.42 + 0.5 * cos(PI * x / radius) + 0.08 * cos(2 * PI * x / radius)
            val z = PI * x * cutoff
            ((if (abs(z) < 1e-12) 1.0 else sin(z) / z) * cutoff * taper).toFloat()
        }.also { coefficients ->
            val sum = coefficients.sum()
            for (i in coefficients.indices) coefficients[i] /= sum
        }
    }
    val capacity = (block.toLong() * rate / RATE).toInt() + radius * 2 + 2
    val bytes = ByteArray(capacity * bytesPerFrame)
    val mono = FloatArray(capacity)
    val scale = 1f / (channels * 32768f)
    for (first in result.indices step block) {
        check()
        val end = minOf(result.size, first + block)
        val position = first.toLong() * step
        var center = (position / phases).toInt()
        var phase = (position % phases).toInt()
        val start = maxOf(0, center - radius + 1)
        val stop = minOf(frames, ((end - 1).toLong() * step / phases).toInt() + radius + 1)
        pcm.readPcmBytes(start.toLong() * bytesPerFrame, bytes, (stop - start) * bytesPerFrame)
        for (index in 0 until stop - start) {
            val base = index * bytesPerFrame
            var sum = 0
            for (offset in base until base + bytesPerFrame step 2) {
                sum += (bytes[offset + 1].toInt() shl 8) or (bytes[offset].toInt() and 255)
            }
            mono[index] = sum * scale
        }
        if (rate == RATE) {
            mono.copyInto(result, first, first - start, end - start)
        } else {
            for (index in first until end) {
                val offset = center - radius + 1
                val kernel = kernels[phase]
                var sum = 0f
                for (i in maxOf(0, start - offset) until minOf(kernel.size, stop - offset)) {
                    sum += mono[offset + i - start] * kernel[i]
                }
                result[index] = sum
                phase += step
                center += phase / phases
                phase %= phases
            }
        }
    }
    return result
}

// CQT projection follows the pinned Musetric MIT reference.
// https://github.com/musetric/musetric/tree/c1ba7eb38dac38959d23c4221c0f046b867500b4/packages/cqt
private class ChordMiniPlan(bytes: ByteArray) {
    private val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    init {
        check(data.getInt(0) == 0x5451434d && data.getInt(4) == 1 &&
            data.getInt(12) == 1 && data.getInt(24) == 2048 &&
            data.getInt(28) == 144 && data.getInt(36) == 1)
    }

    private val rows = ints(76, 145)
    private val bins = ints(80, data.getInt(56))
    private val weights = floats(84, bins.size * 2)
    private val taps = floats(92, (data.getInt(52) + 1) / 2)
    private val octaveOffset = data.getInt(72)
    private val octaves = data.getInt(48)

    private fun ints(header: Int, count: Int) =
        IntArray(count) { data.getInt(data.getInt(header) + 4 * it) }

    private fun floats(header: Int, count: Int) =
        FloatArray(count) { data.getFloat(data.getInt(header) + 4 * it) }

    private fun halve(input: FloatArray, check: () -> Unit): FloatArray {
        val radius = taps.lastIndex
        val gain = sqrt(2f)
        return FloatArray((input.size + 1) / 2) { index ->
            if (index % 4096 == 0) check()
            val center = 2 * index
            var value = input[center] * taps[0]
            val both = minOf(radius, center, input.lastIndex - center)
            for (d in 1..both) value += (input[center - d] + input[center + d]) * taps[d]
            for (d in both + 1..minOf(radius, center)) value += input[center - d] * taps[d]
            for (d in both + 1..minOf(radius, input.lastIndex - center)) value += input[center + d] * taps[d]
            value * gain
        }
    }

    fun features(input: FloatArray, check: () -> Unit): FloatArray {
        val frames = 1 + ((input.size + 1) / 2) / 1024
        val result = FloatArray(frames * 144)
        var signal = input
        val fft = ComplexFft(512)
        for (octave in 0 until octaves) {
            signal = halve(signal, check)
            val base = octaveOffset + octave * 32
            val hop = data.getInt(base + 12)
            val first = data.getInt(base + 20)
            check(data.getInt(base + 16) == 512 && data.getInt(base + 24) == 24)
            for (frame in 0 until frames) {
                if (frame % 32 == 0) check()
                fft.compute(signal, frame * hop - 256)
                for (bin in first until first + 24) {
                    var r = 0.0
                    var i = 0.0
                    for (k in rows[bin] until rows[bin + 1]) {
                        val wr = weights[k * 2]
                        val wi = weights[k * 2 + 1]
                        val sr = fft.real[bins[k]]
                        val si = fft.imag[bins[k]]
                        r += wr * sr - wi * si
                        i += wr * si + wi * sr
                    }
                    result[frame * 144 + bin] = ln(sqrt(r * r + i * i) + 1e-6).toFloat()
                }
            }
        }
        return result
    }

    private class ComplexFft(private val n: Int) {
        val real = DoubleArray(n)
        val imag = DoubleArray(n)
        private val reversed = IntArray(n) { Integer.reverse(it) ushr (32 - Integer.numberOfTrailingZeros(n)) }
        private val cosine = DoubleArray(n / 2) { cos(2 * PI * it / n) }
        private val sine = DoubleArray(n / 2) { -sin(2 * PI * it / n) }
        fun compute(input: FloatArray, offset: Int) {
            imag.fill(0.0)
            for (i in 0 until n) real[reversed[i]] = input.getOrElse(offset + i) { 0f }.toDouble()
            var size = 2
            while (size <= n) {
                val half = size / 2
                val step = n / size
                for (start in 0 until n step size) {
                    for (i in 0 until half) {
                        val a = start + i
                        val b = a + half
                        val c = cosine[i * step]
                        val s = sine[i * step]
                        val tr = c * real[b] - s * imag[b]
                        val ti = s * real[b] + c * imag[b]
                        real[b] = real[a] - tr
                        imag[b] = imag[a] - ti
                        real[a] += tr
                        imag[a] += ti
                    }
                }
                size *= 2
            }
        }
    }
}
