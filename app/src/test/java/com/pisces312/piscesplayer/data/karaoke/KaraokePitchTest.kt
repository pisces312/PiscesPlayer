package com.pisces312.piscesplayer.data.karaoke

import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import com.pisces312.piscesplayer.data.stems.StemResult
import com.pisces312.piscesplayer.data.stems.wavHeader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class KaraokePitchTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun changesPitchAtOriginalDurationWithBothStemsOnTheSameTimeline() = runBlocking {
        val frames = 22_317
        val result = StemResult(tone("vocals.wav", frames, 2), tone("backing.wav", frames, 1), frames.toLong())
        for ((semitones, frequency) in listOf(-4 to 349, 4 to 554)) {
            val rendered = renderKaraokePitch(result, semitones, temporary.newFolder())
            assertEquals(frames.toLong(), rendered.frames)
            assertEquals(44L + frames * 4, rendered.backing.length())
            assertEquals(44L + frames * 4, rendered.vocals.length())

            val backing = samples(rendered.backing)
            val vocals = samples(rendered.vocals)
            var crossings = 0
            for (frame in 4_410 until 17_640) {
                val sample = frame * 2
                if (backing[sample] > 0 && backing[sample - 2] <= 0) crossings++
                assertEquals(0, backing[sample + 1].toInt())
                assertEquals(0, vocals[sample].toInt())
                assertEquals(backing[sample] * 2.0, vocals[sample + 1].toDouble(), 8.0)
            }
            assertEquals(frequency.toDouble(), crossings / 0.3, 5.0)
        }
    }

    private fun tone(name: String, frames: Int, channel: Int): File {
        val bytes = ByteBuffer.allocate(44 + frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put(wavHeader(frames.toLong()))
        for (frame in 0 until frames) {
            val value = (sin(frame * (2 * PI * 440 / STEM_SAMPLE_RATE)) * 4000).toInt()
            bytes.putShort(if (channel == 1) value.toShort() else 0)
            bytes.putShort(if (channel == 2) (2 * value).toShort() else 0)
        }
        return temporary.newFile(name).apply { writeBytes(bytes.array()) }
    }

    private fun samples(wav: File) = ByteBuffer.wrap(wav.readBytes(), 44, wav.length().toInt() - 44)
        .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
}
