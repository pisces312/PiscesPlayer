package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.game.GameNote
import com.pisces312.piscesplayer.data.stems.StemSource
import java.io.ByteArrayInputStream
import java.io.StringWriter
import javax.sound.midi.MetaMessage
import javax.sound.midi.MidiSystem
import javax.sound.midi.ShortMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExtractedScoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val melody = MelodyInput(
        3_200, listOf(250, 750, 1_250, 1_700, 2_100, 2_600, 3_000), 0, 4,
        listOf(GameNote(0.0, 1.0, 72), GameNote(1.0, 1.25, 72)), chords = null,
    )
    private val backing = melody.copy(
        beatsMs = listOf(0, 600, 1_200, 1_800, 2_400, 3_000), beatsPerBar = 3,
        notes = listOf(GameNote(0.25, 1.25, 48), GameNote(0.75, 1.25, 64)),
        originalAudio = true,
        part = ScorePart.ORIGINAL,
    )

    @Test fun `combined score requantizes cached backing on the melody grid`() {
        val score = buildMelodyScore(melody.copy(accompanimentNotes = backing.notes))
        val accompaniment = score.parts().last().second
        assertEquals(ScorePart.ACCOMPANIMENT, score.parts().last().first)
        assertEquals(0, score.measures.first().number)
        assertEquals(listOf(0L, 250L, 2_100L), score.measures.map { it.startMs })
        assertEquals(score.measures.map { it.tempoChanges }, accompaniment.measures.map { it.tempoChanges })
        assertEquals(score.measures.map { it.ticks }, accompaniment.measures.map { it.ticks })
        assertEquals(48, accompaniment.measures[1].bassEvents.first().ticks)
        assertTrue(score.measures[0].events.first().tieStart)
        assertTrue(score.measures[1].events.first().tieStop)
        val xml = StringWriter().also { writeMelodyMusicXml("Score", score, it) }.toString()
        assertTrue(xml.contains("<part-name>Melody</part-name>"))
        assertTrue(xml.contains("<part-name>Accompaniment</part-name>"))
        assertTrue(xml.contains("<staves>2</staves>"))
    }

    @Test fun `SMF contains only written notes with separate parts and no tie attacks`() {
        val score = buildMelodyScore(melody.copy(accompanimentNotes = backing.notes))
        val midi = writeScoreMidi(score, ScoreAudition.ENSEMBLE)
        val sequence = MidiSystem.getSequence(ByteArrayInputStream(midi.bytes))
        assertEquals(0L, midi.measurePositionsMs.first())
        assertEquals(250L, midi.measurePositionsMs[1])
        assertEquals(2_100L, midi.measurePositionsMs[2])
        val tempoTrack = sequence.tracks.first()
        assertTrue((0 until tempoTrack.size()).any { (tempoTrack[it].message as? MetaMessage)?.type == 0x51 })
        fun notes(track: Int, command: Int): List<Triple<Long, Int, Int>> {
            val source = sequence.tracks[track]
            return (0 until source.size()).mapNotNull {
                val event = source[it]
                val message = event.message as? ShortMessage
                if (message?.command == command) Triple(event.tick, message.channel, message.data1) else null
            }
        }
        assertEquals(listOf(Triple(0L, 0, 72), Triple(960L, 0, 72)), notes(1, ShortMessage.NOTE_ON))
        assertEquals(listOf(Triple(960L, 0, 72), Triple(1_200L, 0, 72)), notes(1, ShortMessage.NOTE_OFF))
        assertEquals(listOf(Triple(240L, 1, 48), Triple(720L, 1, 64)), notes(2, ShortMessage.NOTE_ON))
        assertEquals(setOf(Triple(1_200L, 1, 48), Triple(1_200L, 1, 64)), notes(2, ShortMessage.NOTE_OFF).toSet())
    }

    @Test fun `audition from a bar plays only the remainder of a tie from the pickup`() {
        val notation = buildMelodyScore(melody.copy(accompanimentNotes = backing.notes))
        val preview = writeScoreMidi(notation, ScoreAudition.MELODY, startMeasure = 1)
        val midi = MidiSystem.getSequence(ByteArrayInputStream(preview.bytes))
        val lead = midi.tracks[1]
        val tones = (0 until lead.size()).mapNotNull { i ->
            val event = lead[i]
            val message = event.message as? ShortMessage ?: return@mapNotNull null
            Triple(event.tick, message.command, message.data1)
        }
        assertEquals(listOf(0L, 1_850L), preview.measurePositionsMs)
        assertEquals(listOf(
            Triple(0L, ShortMessage.NOTE_ON, 72),
            Triple(720L, ShortMessage.NOTE_OFF, 72),
            Triple(720L, ShortMessage.NOTE_ON, 72),
            Triple(960L, ShortMessage.NOTE_OFF, 72),
        ), tones)
    }

    @Test fun `a standalone accompaniment offers only its written part`() {
        val score = buildMelodyScore(backing.copy(part = ScorePart.ACCOMPANIMENT))
        assertEquals(listOf(ScoreAudition.ACCOMPANIMENT), score.auditions())
        val xml = StringWriter().also { writeMelodyMusicXml("Backing", score, it) }.toString()
        assertTrue(xml.contains("<part-name>Accompaniment</part-name>"))
        assertEquals(emptyList<ScoreAudition>(), buildMelodyScore(backing.copy(notes = emptyList())).auditions())
    }

    @Test fun `accompaniment cache rejects other source revisions and stem generations`() {
        val source = StemSource("content://media/42", "song.flac", 800, 1)
        val backingCache = MelodyCache(folder.newFolder("backing"), "basic-pitch", originalAudio = true)
        val mixedCache = MelodyCache(folder.newFolder("original"), "basic-pitch", originalAudio = true)
        backingCache.save(source, "result-1", backing)
        assertEquals(backing, backingCache.load(source, "result-1", backing.durationMs))
        assertNull(backingCache.load(source, "result-2", backing.durationMs))
        assertNull(backingCache.load(source.copy(modified = 2), "result-1", backing.durationMs))
        assertNull(mixedCache.load(source, "result-1", backing.durationMs))
    }
}
