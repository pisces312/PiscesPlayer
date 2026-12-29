package com.pisces312.piscesplayer.data.talkingpiano

import com.pisces312.piscesplayer.data.rhythm.RhythmMidiParser
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TalkingPianoHistoryTest {
    @TempDir
    lateinit var directory: File

    @Test
    fun historyReopensMidiExactlyAndIgnoresIncompleteWrites() = runBlocking {
        val store = TalkingPianoHistory(directory)
        val midi = SpeechMidi.write(listOf(SpeechMidiNote(69, 110, 16, 128)), 500)
        val source = TalkingPianoSource("Voice", SavedVocalRange("content://media/1", VocalRange(94_000, 94_500)))
        val result = store.save(midi, 500, source)
        File(directory, "interrupted.part").writeBytes(midi.copyOf(12))

        val reopened = TalkingPianoHistory(directory)
        assertEquals(listOf(result), reopened.list())
        val bytes = reopened.read(result)
        assertArrayEquals(midi, bytes)
        val note = RhythmMidiParser.parse(bytes).parts.single().notes.single()
        assertEquals(16, note.startMs)
        assertEquals(112, note.durationMs)
        assertEquals(69, note.pitch)
        assertEquals(110, note.velocity)
        assertEquals(500, result.durationMs)
        assertEquals(source, result.source)

        reopened.delete(result)
        assertTrue(TalkingPianoHistory(directory).list().isEmpty())
    }
}
