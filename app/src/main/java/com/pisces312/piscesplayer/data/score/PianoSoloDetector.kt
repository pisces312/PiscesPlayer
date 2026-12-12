package com.pisces312.piscesplayer.data.score

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.pisces312.piscesplayer.data.rhythm.RealFft
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

internal const val SOLO_SAMPLE_RATE = 32_000
internal const val SOLO_CLIP_MS = 3_040L
private const val FFT = 2_048
private const val HOP = 500
private const val FRAMES = 64
private const val BINS = 256
private const val SECONDS_PER_CLIP = 3

internal fun detectPianoSolo(model: ByteArray, clips: List<FloatArray>, check: () -> Unit): Boolean? {
    val samples = SECONDS_PER_CLIP * SOLO_SAMPLE_RATE
    if (clips.size != 3 || clips.any { it.size < samples }) return null
    val levels = clips.map { clip ->
        DoubleArray(SECONDS_PER_CLIP) { second ->
            val first = second * SOLO_SAMPLE_RATE
            sqrt((first until first + SOLO_SAMPLE_RATE).sumOf { i ->
                val sample = clip[i].toDouble()
                sample * sample
            } / SOLO_SAMPLE_RATE)
        }
    }
    val rms = sqrt(levels.sumOf { group -> group.sumOf { it * it } } / (clips.size * SECONDS_PER_CLIP))
    val threshold = maxOf(1e-5, .02 * rms)
    val valid = levels.map { level -> level.indices.filter { level[it] > threshold } }
    if (valid.any { it.size < 2 }) return null

    val input = FloatArray(valid.sumOf(List<Int>::size) * FRAMES * BINS)
    val fft = RealFft(FFT)
    val window = FloatArray(FFT) { sin(PI * it / (FFT - 1)).toFloat() }
    val segment = FloatArray(SOLO_SAMPLE_RATE + FFT)
    val spectrogram = FloatArray(FFT / 2 + 1)
    val gain = (1 / (20 * rms)).toFloat()
    var offset = 0
    for ((index, clip) in clips.withIndex()) {
        for (second in valid[index]) {
            check()
            val start = second * SOLO_SAMPLE_RATE
            segment.fill(0f, 0, FFT / 2)
            for (i in FFT / 2 until segment.size) {
                val source = start + i - FFT / 2
                segment[i] = if (source < clip.size) clip[source] * gain else 0f
            }
            for (frame in 0 until FRAMES) {
                fft.magnitude(segment, frame * HOP, window, spectrogram)
                spectrogram.copyInto(input, offset, 0, BINS)
                offset += BINS
            }
        }
    }

    check()
    val ort = OrtEnvironment.getEnvironment()
    val scores = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.addConfigEntry("session.intra_op.allow_spinning", "0")
        ort.createSession(model, options).use { session ->
            val shape = longArrayOf((offset / (FRAMES * BINS)).toLong(), 1, FRAMES.toLong(), BINS.toLong())
            OnnxTensor.createTensor(ort, FloatBuffer.wrap(input), shape).use { tensor ->
                session.run(mapOf("spectrogram" to tensor)).use { it[0].value as FloatArray }
            }
        }
    }
    check()
    return when {
        scores.all { it >= .8f } -> true
        scores.count { it <= .2f } >= 2 -> false
        else -> null
    }
}

internal fun resampleSoloClip(input: FloatArray, inputRate: Int): FloatArray {
    if (inputRate == SOLO_SAMPLE_RATE || input.isEmpty()) return input
    val step = inputRate.toDouble() / SOLO_SAMPLE_RATE
    return FloatArray((input.size / step).toInt()) { index ->
        val position = index * step
        val first = position.toInt()
        val fraction = (position - first).toFloat()
        val next = input[minOf(first + 1, input.lastIndex)]
        input[first] + (next - input[first]) * fraction
    }
}
