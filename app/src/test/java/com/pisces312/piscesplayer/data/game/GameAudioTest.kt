package com.pisces312.piscesplayer.data.game

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class GameAudioTest {
    @Test
    fun floatWavPreservesDesktopStereoMeanWithoutQuantizing() {
        val wav = ByteBuffer.allocate(60).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(52).put("WAVE".toByteArray())
        wav.put("fmt ".toByteArray()).putInt(16).putShort(3).putShort(2)
        wav.putInt(44_100).putInt(352_800).putShort(8).putShort(32)
        wav.put("data".toByteArray()).putInt(16)
        wav.putFloat(0.00001f).putFloat(0.00003f).putFloat(-0.5f).putFloat(0.25f)

        val audio = readGameWav(ByteArrayInputStream(wav.array())) {}

        assertArrayEquals(floatArrayOf((0.00001f + 0.00003f) / 2, -0.125f), audio, 0f)
    }

    @Test
    fun overlappingWindowsOwnEachCoreAndKeepTheTail() {
        val windows = gameWindows(70 * GAME_SAMPLE_RATE)
        assertEquals(listOf(0, 21, 45), windows.map { it.inputStart / GAME_SAMPLE_RATE })
        assertEquals(listOf(24, 48, 70), windows.map { it.coreEnd / GAME_SAMPLE_RATE })
        assertEquals(1, gameWindows(30 * GAME_SAMPLE_RATE).size)

        val notes = mutableListOf<GameNote>()
        stitchGameNotes(notes, windows[0], listOf(GameNote(23.5, 24.5, 60)))
        stitchGameNotes(notes, windows[1], listOf(GameNote(2.5, 3.5, 60), GameNote(4.0, 4.5, 60)))
        stitchGameNotes(notes, windows[2], listOf(GameNote(24.5, 25.2, 62)))

        assertEquals(
            listOf(GameNote(23.5, 24.5, 60), GameNote(25.0, 25.5, 60), GameNote(69.5, 70.0, 62)),
            notes,
        )
    }
}
