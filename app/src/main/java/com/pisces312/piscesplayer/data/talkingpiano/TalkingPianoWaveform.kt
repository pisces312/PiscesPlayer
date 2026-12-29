package com.pisces312.piscesplayer.data.talkingpiano

import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.sqrt

internal const val MAX_TALKING_PIANO_CLIP_MS = SpeechMidi.MAX_SECONDS * 1_000L

internal data class VocalRange(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs

    fun adjustStart(value: Long, trackMs: Long) = VocalRange(
        value.coerceIn((endMs - MAX_TALKING_PIANO_CLIP_MS).coerceAtLeast(0), endMs - minOf(100, trackMs)),
        endMs,
    )

    fun adjustEnd(value: Long, trackMs: Long) = VocalRange(
        startMs,
        value.coerceIn(startMs + minOf(100, trackMs), (startMs + MAX_TALKING_PIANO_CLIP_MS).coerceAtMost(trackMs)),
    )

    fun moveTo(value: Long, trackMs: Long): VocalRange {
        val start = value.coerceIn(0, trackMs - durationMs)
        return VocalRange(start, start + durationMs)
    }
}

internal data class VocalWaveform(val peaks: FloatArray, val durationMs: Long)

internal data class RecordingWaveform(
    val elapsedMs: Long = 0,
    val peaks: FloatArray = FloatArray(0),
    val level: Float = 0f,
    val quiet: Boolean = false,
)

/** A bounded peak envelope. As the input grows, merge adjacent buckets and double the bucket width. */
internal class VocalWaveformOutput : OutputStream() {
    private val peaks = FloatArray(768)
    private var size = 0
    private var samplesPerPeak = 512
    private var samplesInPeak = 0
    private var pendingPeak = 0
    private var totalSamples = 0L

    override fun write(value: Int) = error("Expected a buffer of PCM16 samples")

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        check(length % 2 == 0)
        for (index in offset until offset + length step 2) {
            pendingPeak = maxOf(pendingPeak, abs(sampleAt(bytes, index)))
            if (++samplesInPeak < samplesPerPeak) continue
            peaks[size++] = pendingPeak / 32768f
            pendingPeak = 0
            samplesInPeak = 0
            if (size == peaks.size) {
                size /= 2
                for (i in 0 until size) peaks[i] = maxOf(peaks[2 * i], peaks[2 * i + 1])
                samplesPerPeak *= 2
            }
        }
        totalSamples += length / 2
    }

    fun waveform(rate: Int, channels: Int): VocalWaveform {
        check(totalSamples > 0 && rate > 0 && channels > 0)
        val duration = (totalSamples * 1_000 / (rate.toLong() * channels)).coerceAtLeast(1)
        val values = peaks.copyOf(size + if (samplesInPeak > 0) 1 else 0)
        if (samplesInPeak > 0) values[size] = pendingPeak / 32768f
        return VocalWaveform(values, duration)
    }
}

internal class RecordingWaveformMeter(private val sampleRate: Int) {
    private val peaks = FloatArray(SpeechMidi.MAX_SECONDS * 20)
    private var ready = 0
    private var samples = 0
    private var peak = 0
    private var energy = 0.0
    private var lastAudibleMs = 0L

    fun add(bytes: ByteArray, offset: Int, length: Int, report: (RecordingWaveform) -> Unit) {
        for (index in offset until offset + length step 2) {
            val sample = sampleAt(bytes, index)
            peak = maxOf(peak, abs(sample))
            energy += sample.toDouble() * sample
            if (++samples < sampleRate / 20 || ready == peaks.size) continue
            peaks[ready++] = peak / 32768f
            val elapsedMs = ready.toLong() * (sampleRate / 20) * 1_000 / sampleRate
            val level = (sqrt(energy / samples) / 32768).toFloat()
            if (level >= 0.006f) lastAudibleMs = elapsedMs
            report(RecordingWaveform(elapsedMs, peaks.copyOf(ready), level, elapsedMs - lastAudibleMs >= 1_500))
            samples = 0
            peak = 0
            energy = 0.0
        }
    }
}

private fun sampleAt(bytes: ByteArray, index: Int): Int =
    (bytes[index + 1].toInt() shl 8) or (bytes[index].toInt() and 0xff)
