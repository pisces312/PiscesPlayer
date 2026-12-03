package com.pisces312.piscesplayer.data.stems

import com.pisces312.piscesplayer.data.rhythm.RhythmPcmAudio
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StemSeparatorTest {
    @get:Rule
    val output = TemporaryFolder()

    @Test
    fun preservesStereoAndLengthAcrossBatches() {
        val inputFrames = 512 * 1024 + 135
        val pcm = ByteBuffer.allocate(inputFrames * 4).order(ByteOrder.LITTLE_ENDIAN)
        fun sample(frame: Int) = (10_000 * sin(frame * 2 * PI / 128)).roundToInt()
        repeat(inputFrames) { frame ->
            pcm.putShort(sample(frame).toShort())
            pcm.putShort((-sample(frame) / 2).toShort())
        }
        val vocals = output.newFile("vocals.wav")
        val accompaniment = output.newFile("backing.wav")
        val diskPcm = output.newFile("input.pcm").apply { writeBytes(pcm.array()) }
        val progress = mutableListOf<Float>()
        val length = writeSeparatedPcm(
            RhythmPcmFile(diskPcm, 44_100, 2), vocals, accompaniment,
            estimateMask = { _, mask -> mask.fill(0.5f) },
            checkCancellation = {}, onProgress = { progress += it },
        )

        assertEquals(inputFrames.toLong(), length)
        val v = wavPcm(vocals, inputFrames)
        val a = wavPcm(accompaniment, inputFrames)
        repeat(inputFrames) { frame ->
            assertNear(sample(frame), v.short.toInt() + a.short.toInt(), 1)
            assertNear(-sample(frame) / 2, v.short.toInt() + a.short.toInt(), 1)
        }
        // The mask remains consistent across the ONNX batch boundary.
        for (frame in 512 * 1024 - 6_000 until 512 * 1024 - 1_500 step 127) {
            assertNear(sample(frame) / 2, v.getShort(frame * 4).toInt(), 3)
            assertNear(-sample(frame) / 4, v.getShort(frame * 4 + 2).toInt(), 3)
        }
        assertEquals(1f, progress.last())
        assertTrue(progress.zipWithNext().all { (first, second) -> second >= first })
    }

    @Test
    fun resamplesAndDuplicatesMonoEvenForVeryShortAudio() {
        val pcm = ByteBuffer.allocate(160 * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(160) { pcm.putShort(6_000) }
        val vocals = output.newFile("vocals.wav")
        val accompaniment = output.newFile("backing.wav")
        val length = writeSeparatedPcm(
            RhythmPcmAudio(pcm.array(), 48_000, 1), vocals, accompaniment,
            estimateMask = { _, mask -> mask.fill(0f) },
            checkCancellation = {}, onProgress = {},
        )

        assertEquals(147L, length)
        val backing = wavPcm(accompaniment, 147)
        repeat(147) {
            assertEquals(6_000, backing.short.toInt())
            assertEquals(6_000, backing.short.toInt())
        }
    }

    @Test
    fun cancellationAfterInferenceDoesNotReportCompletion() {
        val vocals = output.newFile("vocals.wav")
        val accompaniment = output.newFile("backing.wav")
        val progress = mutableListOf<Float>()
        var cancelled = false
        assertThrows(CancellationException::class.java) {
            writeSeparatedPcm(
                RhythmPcmAudio(ByteArray(4096), 44_100, 1), vocals, accompaniment,
                checkCancellation = { if (cancelled) throw CancellationException() },
                onProgress = { progress += it },
                estimateMask = { _, _ -> cancelled = true },
            )
        }

        assertTrue(progress.isEmpty())
        assertEquals(44L, vocals.length())
        assertEquals(44L, accompaniment.length())
    }

    private fun wavPcm(file: File, frames: Int): ByteBuffer {
        val bytes = file.readBytes()
        val wav = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + frames * 4, bytes.size)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals(2, wav.getShort(22).toInt())
        assertEquals(44_100, wav.getInt(24))
        assertEquals(16, wav.getShort(34).toInt())
        assertEquals(frames * 4, wav.getInt(40))
        wav.position(44)
        return wav.slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun assertNear(expected: Int, actual: Int, tolerance: Int) {
        assertTrue("Expected $expected +/- $tolerance, was $actual", actual in expected - tolerance..expected + tolerance)
    }
}
