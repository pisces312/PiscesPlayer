package com.pisces312.piscesplayer.data.talkingpiano

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TalkingPianoWaveformTest {
    @Test
    fun rangeCanReachTheLastThirtySecondsAndRespectsTheTrackBounds() {
        val duration = 200_000L
        val range = VocalRange(0, MAX_TALKING_PIANO_CLIP_MS).moveTo(199_000, duration)
        assertEquals(VocalRange(170_000, duration), range)
        assertEquals(range, range.adjustStart(0, duration))
        assertEquals(range, range.adjustEnd(250_000, duration))
        val short = range.adjustStart(duration, duration)
        assertEquals(VocalRange(199_900, duration), short)
        assertEquals(VocalRange(34, 114), VocalRange(0, 80).moveTo(100, 114))
    }

    @Test
    fun mergingPeakBucketsPreservesBurstsAndDuration() {
        val output = VocalWaveformOutput()
        repeat(48) { index ->
            output.write(pcm(16_000, if (index == 36) -16_384 else 0))
        }
        val waveform = output.waveform(16_000, 1)
        assertEquals(48_000L, waveform.durationMs)
        assertTrue(waveform.peaks.size <= 768)
        assertEquals(0.5f, waveform.peaks.max())
        val peakFraction = waveform.peaks.indexOfFirst { it > 0f }.toFloat() / waveform.peaks.size
        assertTrue(peakFraction in 0.74f..0.76f)
    }

    @Test
    fun recordingMeterUsesCapturedFramesAndClearsTheQuietHintWhenSpeechResumes() {
        val meter = RecordingWaveformMeter(16_000)
        val readings = mutableListOf<RecordingWaveform>()
        val silence = pcm(24_000, 0)
        meter.add(silence, 0, silence.size) { readings += it }
        assertEquals(1_500L, readings.last().elapsedMs)
        assertTrue(readings.last().quiet)
        assertEquals(30, readings.last().peaks.size)
        val audio = pcm(800, 8192)
        meter.add(audio, 0, audio.size) { readings += it }
        assertEquals(1_550L, readings.last().elapsedMs)
        assertFalse(readings.last().quiet)
        assertEquals(0.25f, readings.last().level)
        assertEquals(0.25f, readings.last().peaks.last())
    }

    private fun pcm(frames: Int, sample: Int) = ByteArray(frames * 2) { index ->
        if (index % 2 == 0) sample.toByte() else (sample shr 8).toByte()
    }
}
