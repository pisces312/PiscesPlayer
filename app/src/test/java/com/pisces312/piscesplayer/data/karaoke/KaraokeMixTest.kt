package com.pisces312.piscesplayer.data.karaoke

import com.pisces312.piscesplayer.data.stems.wavHeader
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KaraokeMixTest {
    @get:Rule val folder = TemporaryFolder()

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
    fun choosesTheFreshestPlaybackClockAcrossStalePositionPlateaus() {
        val initial = KaraokePlaybackClock(1_800, 2_000_000_000)
        val fresh = KaraokePlaybackClock(2_050, 2_055_000_000)
        val samples = KaraokeClockSamples(initial)
            .add(KaraokePlaybackClock(1_800, 2_050_000_000))
            .add(fresh)
            .add(KaraokePlaybackClock(2_050, 2_180_000_000))
            .add(KaraokePlaybackClock(2_200, 2_225_000_000))

        assertTrue(samples.hasAdvanced)
        assertEquals(fresh, samples.best)
        assertFalse(KaraokeClockSamples(initial).add(initial).hasAdvanced)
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

    @Test
    fun mixesTheSelectedStereoFramesWithMonoVoiceAndHeadroom() {
        val backing = folder.newFile("backing.wav")
        val voice = folder.newFile("voice.pcm")
        val output = folder.newFile("mix.wav")
        val frames = 2_200
        backing.outputStream().use {
            it.write(wavHeader(frames.toLong()))
            val pcm = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
            repeat(200) { pcm.putShort(-32_768).putShort(-32_768) }
            repeat(2_000) { pcm.putShort(32_767).putShort(0) }
            it.write(pcm.array())
        }
        val mono = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(200) { mono.putShort(-32_768) }
        repeat(2_000) { mono.putShort(32_767) }
        voice.writeBytes(mono.array())
        val original = backing.readBytes()

        RandomAccessFile(backing, "r").use {
            writeKaraokeMix(it, voice, output, KaraokePcmWindow(200, 200, 2_000)) {}
        }

        val result = ByteBuffer.wrap(output.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        fun sample(frame: Int, channel: Int) = result.getShort(44 + frame * 4 + channel * 2).toInt()
        assertEquals(8_000, result.getInt(40))
        assertTrue(sample(1_000, 0) in 30_000..32_000)
        assertTrue(sample(1_000, 1) in 17_000..19_000)
        assertEquals(0, sample(0, 0))
        assertEquals(0, sample(1_999, 0))
        assertFalse(sample(1_000, 0) == sample(1_000, 1))
        assertTrue(original.contentEquals(backing.readBytes()))
    }
}
