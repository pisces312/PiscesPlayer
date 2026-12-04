package com.pisces312.piscesplayer.data.karaoke

import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import com.pisces312.piscesplayer.data.stems.putSample
import com.pisces312.piscesplayer.data.stems.wavHeader
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val NANOS_PER_SECOND = 1_000_000_000L
private const val WAV_HEADER_BYTES = 44
private const val STEREO_FRAME_BYTES = 4
private const val MONO_FRAME_BYTES = 2
private const val BLOCK_FRAMES = 4096
private const val EDGE_FADE_FRAMES = STEM_SAMPLE_RATE / 100
private const val BACKING_GAIN = 0.42
private const val VOICE_PEAK = 0.55 * 32768
private const val MAX_VOICE_GAIN = 2.0

internal data class KaraokePlaybackClock(val positionMs: Long, val timeNanos: Long)

internal data class KaraokeClockSamples(
    private val initial: KaraokePlaybackClock,
    val latest: KaraokePlaybackClock = initial,
    val best: KaraokePlaybackClock = initial,
) {
    val hasAdvanced get() = latest.positionMs > initial.positionMs

    fun add(sample: KaraokePlaybackClock): KaraokeClockSamples {
        // Media3 can return a cached position. At 1x, the most advanced epoch
        // comes from the read closest to a playback clock update.
        val positionGainNanos = (sample.positionMs - best.positionMs) * 1_000_000L
        val elapsedNanos = sample.timeNanos - best.timeNanos
        return copy(latest = sample, best = if (positionGainNanos > elapsedNanos) sample else best)
    }
}

internal fun karaokeCaptureStart(timeNanos: Long, frame: Long): Long =
    timeNanos - (frame * (NANOS_PER_SECOND.toDouble() / STEM_SAMPLE_RATE)).roundToLong()

internal data class KaraokePcmWindow(val backingStart: Long, val voiceStart: Long, val frames: Long) {
    companion object {
        fun resolve(
            playback: KaraokePlaybackClock,
            captureStartNanos: Long,
            stopNanos: Long,
            recordedFrames: Long,
            backingFrames: Long,
            lastBackingPositionMs: Long? = null,
        ): KaraokePcmWindow? {
            val framePerNano = STEM_SAMPLE_RATE.toDouble() / NANOS_PER_SECOND
            val firstBackingFrame = (playback.positionMs * (STEM_SAMPLE_RATE / 1000.0) +
                (captureStartNanos - playback.timeNanos) * framePerNano).roundToLong()
            val recordedUntilStop = ((stopNanos - captureStartNanos) * framePerNano).roundToLong()
            val backingStart = firstBackingFrame.coerceAtLeast(0)
            val voiceStart = (-firstBackingFrame).coerceAtLeast(0)
            val backingEnd = lastBackingPositionMs?.let {
                minOf(backingFrames, (it * (STEM_SAMPLE_RATE / 1000.0)).roundToLong())
            } ?: backingFrames
            val frames = minOf(backingEnd - backingStart, minOf(recordedFrames, recordedUntilStop) - voiceStart)
            return if (frames > 0) KaraokePcmWindow(backingStart, voiceStart, frames) else null
        }
    }
}

internal fun writeKaraokeMix(
    backing: RandomAccessFile,
    voice: File,
    output: File,
    window: KaraokePcmWindow,
    checkCancellation: () -> Unit,
) {
    val monoBytes = ByteArray(BLOCK_FRAMES * MONO_FRAME_BYTES)
    val stereoBytes = ByteArray(BLOCK_FRAMES * STEREO_FRAME_BYTES)
    val mono = ByteBuffer.wrap(monoBytes).order(ByteOrder.LITTLE_ENDIAN)
    val stereo = ByteBuffer.wrap(stereoBytes).order(ByteOrder.LITTLE_ENDIAN)

    RandomAccessFile(voice, "r").use { input ->
        val voiceOffset = window.voiceStart * MONO_FRAME_BYTES
        input.seek(voiceOffset)
        var peak = 1
        var remaining = window.frames
        while (remaining > 0) {
            checkCancellation()
            val count = minOf(remaining, BLOCK_FRAMES.toLong()).toInt()
            input.readFully(monoBytes, 0, count * MONO_FRAME_BYTES)
            for (index in 0 until count) peak = maxOf(peak, abs(mono.getShort(index * MONO_FRAME_BYTES).toInt()))
            remaining -= count
        }
        val voiceGain = (VOICE_PEAK / peak).coerceAtMost(MAX_VOICE_GAIN)

        input.seek(voiceOffset)
        backing.seek(WAV_HEADER_BYTES + window.backingStart * STEREO_FRAME_BYTES)
        output.outputStream().buffered().use { stream ->
            stream.write(wavHeader(window.frames))
            var written = 0L
            while (written < window.frames) {
                checkCancellation()
                val count = minOf(window.frames - written, BLOCK_FRAMES.toLong()).toInt()
                input.readFully(monoBytes, 0, count * MONO_FRAME_BYTES)
                backing.readFully(stereoBytes, 0, count * STEREO_FRAME_BYTES)
                for (index in 0 until count) {
                    val frame = written + index
                    val edge = minOf(frame, window.frames - frame - 1, EDGE_FADE_FRAMES.toLong())
                    val fade = edge.toDouble() / EDGE_FADE_FRAMES
                    val vocal = mono.getShort(index * MONO_FRAME_BYTES) * voiceGain
                    val offset = index * STEREO_FRAME_BYTES
                    for (channelOffset in offset..offset + 2 step 2) {
                        val sample = ((stereo.getShort(channelOffset) * BACKING_GAIN + vocal) * fade).roundToInt()
                        putSample(stereoBytes, channelOffset, sample)
                    }
                }
                stream.write(stereoBytes, 0, count * STEREO_FRAME_BYTES)
                written += count
            }
        }
    }
}
