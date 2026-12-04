package com.pisces312.piscesplayer.data.karaoke

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KaraokeMixTest {
    @Test
    fun alignsFirstMicFrameAndTrimsAfterPlaybackStops() {
        val window = KaraokePcmWindow.resolve(
            playback = KaraokePlaybackClock(positionMs = 15_000, timeNanos = 2_000_000_000),
            captureStartNanos = karaokeCaptureStart(2_050_000_000, 4_410),
            stopNanos = 2_250_000_000,
            recordedFrames = 22_050,
            backingFrames = 882_000,
        )

        assertEquals(KaraokePcmWindow(659_295, 0, 13_230), window)
    }

    @Test
    fun trimsMicBeforeTrackStartAndStopsAtBackingEnd() {
        val window = KaraokePcmWindow.resolve(
            playback = KaraokePlaybackClock(positionMs = 0, timeNanos = 2_000_000_000),
            captureStartNanos = 1_900_000_000,
            stopNanos = 5_000_000_000,
            recordedFrames = 44_100,
            backingFrames = 8_820,
        )

        assertEquals(KaraokePcmWindow(0, 4_410, 8_820), window)
    }

    @Test
    fun excludesMicrophonePrerollWhenStartingInTheMiddleOfASong() {
        val window = KaraokePcmWindow.resolve(
            playback = KaraokePlaybackClock(positionMs = 10_000, timeNanos = 2_000_000_000),
            captureStartNanos = 1_900_000_000,
            stopNanos = 2_300_000_000,
            recordedFrames = 17_640,
            backingFrames = 882_000,
            lastBackingPositionMs = 10_200,
            firstAllowedBackingFrame = 441_000,
        )

        assertEquals(KaraokePcmWindow(441_000, 4_410, 8_820), window)
    }

    @Test
    fun rejectsAnEmptyOverlap() {
        assertNull(KaraokePcmWindow.resolve(
            KaraokePlaybackClock(1_000, 2_000_000_000), 2_000_000_000,
            2_200_000_000, 8_820, 44_100,
        ))
    }

    @Test
    fun stopsAtTheLastPlayedPositionWhenPlaybackAlreadyJumped() {
        val window = KaraokePcmWindow.resolve(
            KaraokePlaybackClock(2_000, 2_000_000_000), 2_000_000_000,
            2_400_000_000, 17_640, 441_000, lastBackingPositionMs = 2_300,
        )

        assertEquals(KaraokePcmWindow(88_200, 0, 13_230), window)
    }
}
