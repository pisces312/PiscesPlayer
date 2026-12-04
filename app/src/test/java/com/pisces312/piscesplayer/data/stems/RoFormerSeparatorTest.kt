package com.pisces312.piscesplayer.data.stems

import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RoFormerSeparatorTest {
    @get:Rule
    val output = TemporaryFolder()

    @Test
    fun preservesStemOrderAndStereoAlignmentAcrossPaddedTail() {
        val frames = 352_913
        val input = pcm(frames) { frame, channel ->
            if (channel == 0) frame % 1024 * 4 else -((frame + 71) % 1024) * 4
        }
        val vocals = output.newFile()
        val accompaniment = output.newFile()
        val progress = mutableListOf<Float>()
        var processedBlocks = 0

        val length = writeRoFormerPcm(input, vocals, accompaniment, {}, { progress += it }) { mix, sources ->
            assertEquals(processedBlocks, progress.size)
            processedBlocks++
            val planeSize = 2 * 352_800
            for (sample in 0 until planeSize) {
                sources.put(sample, mix.get(sample) * 0.25f)
                sources.put(sample + planeSize, mix.get(sample) * 0.5f)
            }
        }

        assertEquals(frames.toLong(), length)
        val voice = wavSamples(vocals, frames)
        val backing = wavSamples(accompaniment, frames)
        repeat(frames) { frame ->
            assertEquals(frame % 1024, voice.short.toInt())
            assertEquals(-((frame + 71) % 1024), voice.short.toInt())
            assertEquals(frame % 1024 * 2, backing.short.toInt())
            assertEquals(-((frame + 71) % 1024) * 2, backing.short.toInt())
        }
        assertTrue(progress.any { it > 0f && it < 1f })
        assertTrue(progress.zipWithNext().all { (first, second) -> first <= second })
        assertEquals(1f, progress.last())
    }

    @Test
    fun crossfadesDisagreeingBlocksWithoutAStepAtTheJoin() {
        val frames = 220_500
        val input = pcm(frames) { _, _ -> 0 }
        val vocals = output.newFile()
        var block = 0
        writeRoFormerPcm(input, vocals, output.newFile(), {}, {}) { _, sources ->
            val level = block++ * (2048f / 32768)
            for (sample in 0 until sources.capacity()) sources.put(sample, level)
        }

        val voice = wavSamples(vocals, frames)
        val samples = IntArray(frames) { voice.getShort(it * 4).toInt() }
        assertTrue(samples[176_400] < samples[176_400 + 17_640])
        assertTrue(samples[176_400 + 17_640] < samples[176_400 + 35_280])
        for (frame in 1 until frames) {
            assertTrue(kotlin.math.abs(samples[frame] - samples[frame - 1]) <= 1)
        }
    }

    @Test
    fun reflectsBothEdgesOfVeryShortAudio() {
        val input = pcm(3) { frame, channel -> (frame + 1) * if (channel == 0) 1024 else -1024 }
        val vocals = output.newFile()
        val samples = intArrayOf(3072, 2048, 1024, 2048, 3072, 2048, 1024)

        val length = writeRoFormerPcm(input, vocals, output.newFile(), {}, {}) { mix, sources ->
            for ((offset, sample) in samples.withIndex()) {
                val frame = 176_396 + offset
                assertEquals(sample.toFloat() / 32768, mix.get(frame), 0f)
                assertEquals(-sample.toFloat() / 32768, mix.get(frame + 352_800), 0f)
            }
            for (sample in 0 until mix.capacity()) sources.put(sample, mix.get(sample))
        }

        assertEquals(3L, length)
        val voice = wavSamples(vocals, 3)
        for (sample in intArrayOf(1024, -1024, 2048, -2048, 3072, -3072)) {
            assertEquals(sample, voice.short.toInt())
        }
    }

    @Test
    fun resamplesSingleFrameMonoAndDuplicatesItIntoStereo() {
        val input = pcm(1, channels = 1, rate = 48_000) { _, _ -> 6000 }
        val vocals = output.newFile()
        val length = writeRoFormerPcm(input, vocals, output.newFile(), {}, {}) { mix, sources ->
            for (sample in 0 until mix.capacity()) sources.put(sample, mix.get(sample))
        }

        assertEquals(1L, length)
        val voice = wavSamples(vocals, 1)
        assertEquals(6000, voice.short.toInt())
        assertEquals(6000, voice.short.toInt())
    }

    @Test
    fun cancellationAfterInferenceDoesNotWriteSamplesOrReportCompletion() {
        val input = pcm(2) { _, _ -> 0 }
        val vocals = output.newFile()
        val accompaniment = output.newFile()
        val progress = mutableListOf<Float>()
        var cancelled = false
        assertThrows(CancellationException::class.java) {
            writeRoFormerPcm(input, vocals, accompaniment, {
                if (cancelled) throw CancellationException()
            }, { progress += it }) { _, _ -> cancelled = true }
        }

        assertEquals(44L, vocals.length())
        assertEquals(44L, accompaniment.length())
        assertTrue(progress.isEmpty())
    }

    @Test
    fun cancellationTerminatesAnActiveRunAndPropagatesTheCancellation() {
        val cancelled = AtomicBoolean()
        val terminated = CountDownLatch(1)
        val cancellation = CancellationException("test cancelled")

        val thrown = assertThrows(CancellationException::class.java) {
            runRoFormerWithCancellation(
                checkCancellation = { if (cancelled.get()) throw cancellation },
                terminate = { terminated.countDown() },
            ) {
                cancelled.set(true)
                assertTrue(terminated.await(2, TimeUnit.SECONDS))
                throw IllegalStateException("test runtime reports a terminated run")
            }
        }

        assertSame(cancellation, thrown)
    }

    private fun pcm(
        frames: Int,
        channels: Int = 2,
        rate: Int = 44_100,
        sample: (frame: Int, channel: Int) -> Int,
    ): RhythmPcmFile {
        val pcm = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) { frame ->
            repeat(channels) { channel -> pcm.putShort(sample(frame, channel).toShort()) }
        }
        return RhythmPcmFile(output.newFile().apply { writeBytes(pcm.array()) }, rate, channels)
    }

    private fun wavSamples(file: File, frames: Int): ByteBuffer {
        val bytes = file.readBytes()
        val wav = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + frames * 4, bytes.size)
        assertEquals(2, wav.getShort(22).toInt())
        assertEquals(44_100, wav.getInt(24))
        assertEquals(frames * 4, wav.getInt(40))
        wav.position(44)
        return wav.slice().order(ByteOrder.LITTLE_ENDIAN)
    }
}
