package com.pisces312.piscesplayer.data.rhythm

import com.google.common.truth.Truth.assertThat
import io.github.pisces312.inference.pcm.RhythmPcmAudio
import io.github.pisces312.inference.pcm.RhythmPcmFile
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class RhythmAnalysisPcmTest {
    @TempDir
    lateinit var directory: File

    @Test
    fun `surround mono preserves the original rhythm decoder channel selection`() {
        val frames = shortArrayOf(100, -300, 17_000, 18_000, 400, 800, -23_000, -24_000, 33, 71, 999, 999)
        val bytes = ByteBuffer.allocate(frames.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        frames.forEach { bytes.putShort(it) }
        val file = File(directory, "surround.pcm").apply { writeBytes(bytes.array()) }
        val reference = RhythmPcmAudio(bytes.array(), 48_000, 4).downmixToStereo().toMonoFloat()
        val analysis = RhythmAnalysisPcm(RhythmPcmFile(file, 48_000, 4), "fixture")

        assertThat(analysis.mono {}).isEqualTo(reference)
        assertThat(analysis.mono(2) {}).isEqualTo(floatArrayOf((reference[0] + reference[1]) / 2, reference[2]))
    }
}
