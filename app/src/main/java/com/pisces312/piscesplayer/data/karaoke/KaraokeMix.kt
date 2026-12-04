package com.pisces312.piscesplayer.data.karaoke

import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import kotlin.math.roundToLong

private const val NANOS_PER_SECOND = 1_000_000_000L

internal data class KaraokePlaybackClock(val positionMs: Long, val timeNanos: Long)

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
            firstAllowedBackingFrame: Long = 0,
        ): KaraokePcmWindow? {
            val framePerNano = STEM_SAMPLE_RATE.toDouble() / NANOS_PER_SECOND
            val firstBackingFrame = (playback.positionMs * (STEM_SAMPLE_RATE / 1000.0) +
                (captureStartNanos - playback.timeNanos) * framePerNano).roundToLong()
            val recordedUntilStop = ((stopNanos - captureStartNanos) * framePerNano).roundToLong()
            val backingStart = firstBackingFrame.coerceAtLeast(firstAllowedBackingFrame)
            val voiceStart = backingStart - firstBackingFrame
            val backingEnd = lastBackingPositionMs?.let {
                minOf(backingFrames, (it * (STEM_SAMPLE_RATE / 1000.0)).roundToLong())
            } ?: backingFrames
            val frames = minOf(backingEnd - backingStart, minOf(recordedFrames, recordedUntilStop) - voiceStart)
            return if (frames > 0) KaraokePcmWindow(backingStart, voiceStart, frames) else null
        }
    }
}
