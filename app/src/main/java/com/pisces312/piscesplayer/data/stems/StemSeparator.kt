package com.pisces312.piscesplayer.data.stems

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmAudio
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

private const val FFT_SIZE = 4096
private const val HOP = 1024
private const val MODEL_BINS = 1024
private const val BATCH_FRAMES = 512
private const val CHANNELS = 2
private const val MODEL_CHANNEL_SIZE = BATCH_FRAMES * MODEL_BINS
private const val MODEL_SIZE = CHANNELS * MODEL_CHANNEL_SIZE

internal val spleeterSegmentation get() = "fft=$FFT_SIZE hop=$HOP batch=$BATCH_FRAMES"
internal const val PCM_FRAME_BYTES = CHANNELS * 2

internal fun separateStems(
    pcm: RhythmPcmFile,
    vocalsModel: File,
    accompanimentModel: File,
    vocalsWav: File,
    accompanimentWav: File,
    checkCancellation: () -> Unit,
    onProgress: (Float) -> Unit,
    onModelLoaded: () -> Unit = {},
): Long {
    val environment = OrtEnvironment.getEnvironment()
    checkCancellation()
    OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setCPUArenaAllocator(false)
        options.addConfigEntry("session.intra_op.allow_spinning", "0")
        environment.createSession(vocalsModel.absolutePath, options).use { vocals ->
            checkCancellation()
            environment.createSession(accompanimentModel.absolutePath, options).use { accompaniment ->
                checkCancellation()
                onModelLoaded()
                return writeSeparatedPcm(
                    pcm, vocalsWav, accompanimentWav, checkCancellation, onProgress,
                ) { magnitude, mask ->
                    OnnxTensor.createTensor(
                        environment,
                        FloatBuffer.wrap(magnitude),
                        longArrayOf(CHANNELS.toLong(), 1, BATCH_FRAMES.toLong(), MODEL_BINS.toLong()),
                    ).use { input ->
                        val inputs = mapOf("x" to input)
                        vocals.run(inputs).use { voice ->
                            checkCancellation()
                            accompaniment.run(inputs).use { backing ->
                                checkCancellation()
                                val voicePower = (voice[0] as OnnxTensor).floatBuffer
                                val backingPower = (backing[0] as OnnxTensor).floatBuffer
                                check(voicePower.remaining() == MODEL_SIZE && backingPower.remaining() == MODEL_SIZE) {
                                    "Unexpected Spleeter output size"
                                }
                                for (index in mask.indices) {
                                    val v = voicePower.get()
                                    val a = backingPower.get()
                                    mask[index] = (v * v + 5e-11f) / (v * v + a * a + 1e-10f)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun writeSeparatedPcm(
    pcm: RhythmPcmAudio,
    vocalsWav: File,
    accompanimentWav: File,
    checkCancellation: () -> Unit,
    onProgress: (Float) -> Unit,
    estimateMask: (magnitude: FloatArray, mask: FloatArray) -> Unit,
): Long = writeSeparatedPcm(
    SeparationPcm(pcm.sampleRate, pcm.channels, pcm.frames) { frame, channel ->
        val index = ((frame * pcm.channels + channel) * 2).toInt()
        readPcm16(pcm.bytes, index)
    },
    vocalsWav, accompanimentWav, checkCancellation, onProgress, estimateMask,
)

internal fun writeSeparatedPcm(
    pcm: RhythmPcmFile,
    vocalsWav: File,
    accompanimentWav: File,
    checkCancellation: () -> Unit,
    onProgress: (Float) -> Unit,
    estimateMask: (magnitude: FloatArray, mask: FloatArray) -> Unit,
): Long = withSeparationPcm(pcm) { input ->
    writeSeparatedPcm(input, vocalsWav, accompanimentWav, checkCancellation, onProgress, estimateMask)
}

internal fun <T> withSeparationPcm(pcm: RhythmPcmFile, read: (SeparationPcm) -> T): T =
    RandomAccessFile(pcm.file, "r").use { file ->
        val reader = PcmFileReader(file)
        val input = SeparationPcm(pcm.sampleRate, pcm.channels, pcm.frames) { frame, channel ->
            reader.sample((frame * pcm.channels + channel) * 2)
        }
        read(input)
    }

private fun writeSeparatedPcm(
    input: SeparationPcm,
    vocalsWav: File,
    accompanimentWav: File,
    checkCancellation: () -> Unit,
    onProgress: (Float) -> Unit,
    estimateMask: (magnitude: FloatArray, mask: FloatArray) -> Unit,
): Long {
    val frameCount = input.frameCount
    val header = wavHeader(frameCount)
    val stft = SeparationStft(input)
    // Pad half a window at the beginning. Add all frames whose starts fall before
    // EOF so the final sample has the same Hann overlap as the interior.
    val windowCount = ((frameCount + FFT_SIZE / 2 + HOP - 1) / HOP).toInt()
    vocalsWav.outputStream().buffered().use { voice ->
        accompanimentWav.outputStream().buffered().use { backing ->
            voice.write(header)
            backing.write(header)
            for (first in 0 until windowCount step BATCH_FRAMES) {
                val count = minOf(BATCH_FRAMES, windowCount - first)
                stft.analyze(first, count, checkCancellation)
                checkCancellation()
                estimateMask(stft.magnitude, stft.mask)
                stft.synthesize(first, count, voice, backing, checkCancellation)
                val complete = first + count
                if (complete < windowCount) onProgress(complete.toFloat() / windowCount)
            }
            check(stft.written == frameCount)
        }
    }
    checkCancellation()
    onProgress(1f)
    return frameCount
}

private class SeparationStft(private val input: SeparationPcm) {
    val magnitude = FloatArray(MODEL_SIZE)
    val mask = FloatArray(MODEL_SIZE)
    var written = 0L
        private set

    private val fft = SeparationFft()
    private val window = FloatArray(FFT_SIZE) { (0.5 - 0.5 * cos(2.0 * PI * it / FFT_SIZE)).toFloat() }
    private val real = FloatArray(FFT_SIZE)
    private val imaginary = FloatArray(FFT_SIZE)
    private val spectrumReal = FloatArray(MODEL_SIZE)
    private val spectrumImaginary = FloatArray(MODEL_SIZE)
    private val inputRing = Array(CHANNELS) { FloatArray(FFT_SIZE) }
    private val vocalRing = Array(CHANNELS) { FloatArray(FFT_SIZE) }
    private val normalization = FloatArray(FFT_SIZE)
    private val voiceBytes = ByteArray(HOP * PCM_FRAME_BYTES)
    private val backingBytes = ByteArray(HOP * PCM_FRAME_BYTES)
    private var loadedUntil = 0L

    fun analyze(first: Int, count: Int, checkCancellation: () -> Unit) {
        if (count < BATCH_FRAMES) magnitude.fill(0f)
        for (frame in 0 until count) {
            checkCancellation()
            val start = windowStart(first + frame)
            val end = minOf(input.frameCount, start + FFT_SIZE)
            for (n in loadedUntil until end) {
                val slot = ringIndex(n)
                for (channel in 0 until CHANNELS) inputRing[channel][slot] = input.sample(n, channel)
            }
            loadedUntil = end
            for (channel in 0 until CHANNELS) {
                for (n in real.indices) {
                    val absolute = start + n
                    val sample = if (absolute >= 0 && absolute < end) inputRing[channel][ringIndex(absolute)] else 0f
                    real[n] = sample * window[n]
                }
                imaginary.fill(0f)
                fft.transform(real, imaginary)
                val index = channel * MODEL_CHANNEL_SIZE + frame * MODEL_BINS
                real.copyInto(spectrumReal, index, 0, MODEL_BINS)
                imaginary.copyInto(spectrumImaginary, index, 0, MODEL_BINS)
                for (bin in 0 until MODEL_BINS) {
                    val r = real[bin]
                    val i = imaginary[bin]
                    magnitude[index + bin] = sqrt(r * r + i * i)
                }
            }
        }
    }

    fun synthesize(
        first: Int,
        count: Int,
        voice: OutputStream,
        backing: OutputStream,
        checkCancellation: () -> Unit,
    ) {
        for (frame in 0 until count) {
            checkCancellation()
            val start = windowStart(first + frame)
            val from = maxOf(0L, -start).toInt()
            val to = minOf(FFT_SIZE.toLong(), input.frameCount - start).toInt()
            for (channel in 0 until CHANNELS) {
                real.fill(0f)
                imaginary.fill(0f)
                val index = channel * MODEL_CHANNEL_SIZE + frame * MODEL_BINS
                for (bin in 0 until MODEL_BINS) {
                    val gain = mask[index + bin]
                    val r = spectrumReal[index + bin] * gain
                    val i = spectrumImaginary[index + bin] * gain
                    real[bin] = r
                    imaginary[bin] = i
                    if (bin > 0) {
                        real[FFT_SIZE - bin] = r
                        imaginary[FFT_SIZE - bin] = -i
                    }
                }
                fft.transform(real, imaginary, inverse = true)
                for (n in from until to) {
                    vocalRing[channel][ringIndex(start + n)] += real[n] * window[n]
                }
            }
            for (n in from until to) normalization[ringIndex(start + n)] += window[n] * window[n]
            emitUntil(minOf(input.frameCount, start + HOP), voice, backing)
        }
    }

    private fun emitUntil(end: Long, voice: OutputStream, backing: OutputStream) {
        var byteIndex = 0
        while (written < end) {
            val slot = ringIndex(written)
            val weight = normalization[slot]
            check(weight > 0f)
            for (channel in 0 until CHANNELS) {
                val source = pcm16(input.sample(written, channel))
                val vocal = pcm16(vocalRing[channel][slot] / weight)
                    .coerceIn(maxOf(-32768, source - 32767), minOf(32767, source + 32768))
                // Route energy beyond the model's 1024 bins into the backing track.
                putSample(voiceBytes, byteIndex, vocal)
                putSample(backingBytes, byteIndex, source - vocal)
                vocalRing[channel][slot] = 0f
                byteIndex += 2
            }
            normalization[slot] = 0f
            written++
        }
        voice.write(voiceBytes, 0, byteIndex)
        backing.write(backingBytes, 0, byteIndex)
    }

    private fun windowStart(frame: Int) = frame.toLong() * HOP - FFT_SIZE / 2

    private fun ringIndex(frame: Long) = frame.toInt() and (FFT_SIZE - 1)
}

internal fun interface SourceSample {
    fun read(frame: Long, channel: Int): Float
}

internal class SeparationPcm(
    private val sourceRate: Int,
    private val sourceChannels: Int,
    private val sourceFrames: Long,
    private val sourceSample: SourceSample,
) {
    init {
        require(sourceRate > 0 && sourceChannels > 0 && sourceFrames > 0)
    }

    val frameCount = (sourceFrames.toDouble() * STEM_SAMPLE_RATE / sourceRate).roundToLong()
        .coerceAtLeast(1L)
    private val resamplingKernel = if (sourceRate == STEM_SAMPLE_RATE) null else makeKernel(sourceRate)

    fun sample(frame: Long, channel: Int): Float {
        val sourceChannel = minOf(channel, sourceChannels - 1)
        val kernel = resamplingKernel ?: return sourceSample.read(frame, sourceChannel)
        val position = frame * sourceRate
        val sourceFrame = position / STEM_SAMPLE_RATE
        val phase = ((position % STEM_SAMPLE_RATE) * RESAMPLE_PHASES / STEM_SAMPLE_RATE).toInt()
        val coeffs = kernel[phase]
        var value = 0f
        for (tap in coeffs.indices) {
            val source = (sourceFrame + tap - RESAMPLE_TAPS / 2 + 1).coerceIn(0L, sourceFrames - 1)
            value += coeffs[tap] * sourceSample.read(source, sourceChannel)
        }
        return value
    }
}

private const val PCM_FILE_PAGE = 65_536

private class PcmFileReader(private val file: RandomAccessFile) {
    private val size = file.length()
    // Resampling may look on either side of the current page boundary.
    private val pages = Array(2) { ByteArray(PCM_FILE_PAGE) }
    private val loaded = longArrayOf(-1, -1)

    fun sample(byteOffset: Long): Float {
        val pageIndex = byteOffset / PCM_FILE_PAGE
        val slot = (pageIndex % pages.size).toInt()
        val page = pages[slot]
        if (loaded[slot] != pageIndex) {
            val start = pageIndex * PCM_FILE_PAGE
            file.seek(start)
            file.readFully(page, 0, minOf(PCM_FILE_PAGE.toLong(), size - start).toInt())
            loaded[slot] = pageIndex
        }
        return readPcm16(page, (byteOffset % PCM_FILE_PAGE).toInt())
    }
}

private fun readPcm16(bytes: ByteArray, index: Int): Float {
    val bits = (bytes[index].toInt() and 0xff) or (bytes[index + 1].toInt() shl 8)
    return bits.toShort() / 32768f
}

private const val RESAMPLE_TAPS = 32
private const val RESAMPLE_PHASES = 256

private fun makeKernel(sourceRate: Int): Array<FloatArray> {
    val cutoff = 0.94 * minOf(1.0, STEM_SAMPLE_RATE.toDouble() / sourceRate)
    return Array(RESAMPLE_PHASES) { phase ->
        val weights = FloatArray(RESAMPLE_TAPS) { tap ->
            val x = tap - RESAMPLE_TAPS / 2 + 1 - phase.toDouble() / RESAMPLE_PHASES
            val sinc = if (x == 0.0) cutoff else sin(PI * cutoff * x) / (PI * x)
            val angle = 2.0 * PI * x / RESAMPLE_TAPS
            (sinc * (0.42 + 0.5 * cos(angle) + 0.08 * cos(2.0 * angle))).toFloat()
        }
        val total = weights.sum()
        for (tap in weights.indices) weights[tap] /= total
        weights
    }
}

private class SeparationFft {
    private val shift = Int.SIZE_BITS - FFT_SIZE.countTrailingZeroBits()
    private val reversed = IntArray(FFT_SIZE) { Integer.reverse(it) ushr shift }
    private val cosines = FloatArray(FFT_SIZE / 2) { cos(2.0 * PI * it / FFT_SIZE).toFloat() }
    private val sines = FloatArray(FFT_SIZE / 2) { sin(2.0 * PI * it / FFT_SIZE).toFloat() }

    fun transform(real: FloatArray, imaginary: FloatArray, inverse: Boolean = false) {
        for (i in 0 until FFT_SIZE) {
            val j = reversed[i]
            if (j <= i) continue
            val r = real[i]
            real[i] = real[j]
            real[j] = r
            val im = imaginary[i]
            imaginary[i] = imaginary[j]
            imaginary[j] = im
        }
        val direction = if (inverse) 1 else -1
        var width = 2
        while (width <= FFT_SIZE) {
            val half = width / 2
            val step = FFT_SIZE / width
            for (start in 0 until FFT_SIZE step width) {
                for (offset in 0 until half) {
                    val twiddle = offset * step
                    val wr = cosines[twiddle]
                    val wi = direction * sines[twiddle]
                    val i = start + offset
                    val j = i + half
                    val r = wr * real[j] - wi * imaginary[j]
                    val im = wi * real[j] + wr * imaginary[j]
                    real[j] = real[i] - r
                    imaginary[j] = imaginary[i] - im
                    real[i] += r
                    imaginary[i] += im
                }
            }
            width *= 2
        }
        if (inverse) {
            for (i in 0 until FFT_SIZE) real[i] /= FFT_SIZE.toFloat()
        }
    }
}

internal fun wavHeader(frames: Long): ByteArray {
    val size = frames * PCM_FRAME_BYTES
    require(size <= 0xffffffffL - 36) { "Audio is too long for PCM WAV" }
    return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray(Charsets.US_ASCII)).putInt((size + 36).toInt())
        .put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
        .putShort(1).putShort(CHANNELS.toShort()).putInt(STEM_SAMPLE_RATE)
        .putInt(STEM_SAMPLE_RATE * PCM_FRAME_BYTES).putShort(PCM_FRAME_BYTES.toShort()).putShort(16)
        .put("data".toByteArray(Charsets.US_ASCII)).putInt(size.toInt()).array()
}

internal fun pcm16(sample: Float) = (sample * 32768f).roundToInt().coerceIn(-32768, 32767)

internal fun putSample(bytes: ByteArray, index: Int, sample: Int) {
    bytes[index] = sample.toByte()
    bytes[index + 1] = (sample shr 8).toByte()
}
