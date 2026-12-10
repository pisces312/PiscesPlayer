package com.pisces312.piscesplayer.data.game

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class GameVocalTest {
    @Test
    fun `a clearly silent gap splits a model note but a short dip stays connected`() {
        val wave = FloatArray(GAME_SAMPLE_RATE) { frame ->
            val percent = frame * 100 / GAME_SAMPLE_RATE
            if (percent in 43..65 || percent in 24..29) 0f else 0.2f
        }
        val notes = filterVocalNotes(wave, listOf(GameNote(0.05, 0.97, 65)))
        assertEquals(listOf(GameNote(0.05, 0.43, 65), GameNote(0.66, 0.97, 65)), notes)
    }

    @Test
    fun `a completely quiet stem stays silent`() {
        val wave = FloatArray(GAME_SAMPLE_RATE)
        assertEquals(emptyList<GameNote>(), filterVocalNotes(wave, listOf(GameNote(0.1, 0.7, 65))))
    }

    @Test
    fun `streamed WAV supports seeking and can be retried after cancellation`(@TempDir temp: File) {
        val wav = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(48).put("WAVE".toByteArray())
        wav.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
        wav.putInt(44_100).putInt(176_400).putShort(4).putShort(16)
        wav.put("data".toByteArray()).putInt(12)
        wav.putShort(0).putShort(0).putShort(4096).putShort(12288).putShort(-16384).putShort(0)
        val file = File(temp, "vocals.wav").apply { writeBytes(wav.array()) }
        GameWav.open(file) {}.use { audio ->
            assertEquals(3, audio.frames)
            assertThrows(CancellationException::class.java) { audio.read(1, 3) { throw CancellationException() } }
            assertArrayEquals(floatArrayOf(0.25f, -0.25f), audio.read(1, 3) {}, 0f)
        }
    }
}
