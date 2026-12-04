package com.pisces312.piscesplayer.data.karaoke

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class KaraokePcmSourceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun stereoMixReadsBothOffsetsAndPreservesChannelsWhenLimiting() {
        val backing = pcm("backing.wav", true, shortArrayOf(1, 2, 24000, 4000, 8000, -12000))
        val vocals = pcm("vocals.wav", true, shortArrayOf(24000, 8000, -4000, 4000, 3, 4))
        KaraokePcmSource(backing, 1, 2, vocals, 0, 2, { 1f }, { 1f }).use { source ->
            val mixed = ShortArray(4)
            assertEquals(2, source.read(0, mixed, 2))
            assertArrayEquals(shortArrayOf(32767, 8192, 3400, -6800), mixed)

            val last = ShortArray(2)
            assertEquals(1, source.read(1, last, 1))
            assertArrayEquals(shortArrayOf(3400, -6800), last)
            assertEquals(0, source.read(2, last, 1))
        }
    }

    @Test fun editedMonoVoiceIsCenteredAndMixFadesAtTheSelectedEdges() {
        val frames = 901
        val backing = pcm("backing.wav", true, ShortArray(frames * 2) { if (it % 2 == 0) 1000 else -1000 })
        val voice = pcm("voice.pcm", false, ShortArray(frames + 2) { if (it < 2) -1000 else 2000 })
        KaraokePcmSource(backing, 0, frames.toLong(), voice, 2, 1, { 1f }, { 1f }).use { source ->
            val stereo = ShortArray(2)
            source.read(0, stereo, 1)
            assertArrayEquals(shortArrayOf(0, 0), stereo)
            source.read(450, stereo, 1)
            assertArrayEquals(shortArrayOf(2550, 850), stereo)
            source.read(900, stereo, 1)
            assertArrayEquals(shortArrayOf(0, 0), stereo)
        }
    }

    @Test fun legacySingleTrackAtUnityRetainsOriginalSamples() {
        val original = shortArrayOf(-32768, 32767, 430, -1668)
        val backing = pcm("legacy.wav", true, original)
        KaraokePcmSource(backing, 0, 2, null, 0, 2, { 1f }, { 0f }).use { source ->
            val stereo = ShortArray(4)
            assertEquals(2, source.read(0, stereo, 2))
            assertArrayEquals(original, stereo)
        }
    }

    private fun pcm(name: String, wav: Boolean, samples: ShortArray): File {
        val bytes = ByteBuffer.allocate((if (wav) 44 else 0) + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        if (wav) bytes.position(44)
        for (sample in samples) bytes.putShort(sample)
        return temporary.newFile(name).apply { writeBytes(bytes.array()) }
    }
}
