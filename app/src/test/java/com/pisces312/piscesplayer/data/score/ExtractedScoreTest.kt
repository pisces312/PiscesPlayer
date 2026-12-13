package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.chords.ChordSegment
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.data.game.GameNote
import io.github.pisces312.music.score.AccompanimentPattern
import io.github.pisces312.music.score.ChordSymbol
import io.github.pisces312.music.score.ScoreAudition
import io.github.pisces312.music.score.ScoreMidi
import io.github.pisces312.music.score.measureIndexAt
import io.github.pisces312.music.score.writeMelodyMusicXml
import io.github.pisces312.music.score.writeScoreMidi
import java.io.ByteArrayInputStream
import java.io.StringWriter
import javax.sound.midi.MidiSystem
import javax.sound.midi.ShortMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtractedScoreTest {
    private val melody = MelodyInput(
        3_200, listOf(250, 750, 1_250, 1_700, 2_100, 2_600, 3_000), 0, 4,
        listOf(GameNote(0.0, 1.0, 72), GameNote(1.0, 1.25, 72)),
        ChordTimeline(3_200, listOf(
            ChordSegment(0, requireNotNull(ChordSymbol.parse("C/E"))),
            ChordSegment(750, ChordSymbol(7), uncertain = true),
            ChordSegment(1_250, ChordSymbol(7), edited = true),
            ChordSegment(2_100, ChordSymbol.NoChord),
        ), null),
    )

    @Test fun ensembleKeepsWrittenNotesAndUsesTheMarkedChordSpans() {
        val score = buildMelodyScore(melody)
        val midi = writeScoreMidi(score, ScoreAudition.ENSEMBLE, transpose = 2)
        assertEquals(listOf(0L, 250L, 2_100L), midi.measurePositionsMs)
        assertEquals(listOf(0L to 74, 960L to 74), messages(midi, 1, ShortMessage.NOTE_ON))
        assertEquals(listOf(960L to 74, 1_200L to 74), messages(midi, 1, ShortMessage.NOTE_OFF))
        assertEquals(listOf(42, 50, 54, 57), messages(midi, 2, ShortMessage.NOTE_ON)
            .filter { it.first == 0L }.map { it.second })
        assertEquals(setOf(720L, 2_160L), messages(midi, 2, ShortMessage.NOTE_OFF).map { it.first }.toSet())
        assertEquals(setOf(0L, 1_200L), messages(midi, 2, ShortMessage.NOTE_ON).map { it.first }.toSet())
        val xml = StringWriter().also { writeMelodyMusicXml("Score", score, it) }.toString()
        assertTrue(xml.contains("<part-name>Melody</part-name>"))
        assertTrue(xml.contains("<bass-step>E</bass-step>"))
        assertTrue(xml.contains("<kind text=\"N.C.\">none</kind>"))
        assertFalse(xml.contains("<staves>2</staves>"))
    }

    @Test fun rhythmicPatternsRespectPickupAndStrongBeats() {
        val score = buildMelodyScore(melody)
        val bass = writeScoreMidi(score, ScoreAudition.ACCOMPANIMENT, pattern = AccompanimentPattern.BASS_CHORD)
        val arp = writeScoreMidi(score, ScoreAudition.ACCOMPANIMENT, pattern = AccompanimentPattern.ARPEGGIO)
        val bassAttacks = messages(bass, 1, ShortMessage.NOTE_ON)
        val arpAttacks = messages(arp, 1, ShortMessage.NOTE_ON)
        assertEquals(listOf(240L to 40), bassAttacks.filter { it.first == 240L })
        assertEquals(listOf(0L to 40, 240L to 40, 480L to 48), arpAttacks.take(3))
        assertTrue(arpAttacks.none { it.first in 720L until 1_200L })
        val seek = writeScoreMidi(score, ScoreAudition.ACCOMPANIMENT, startMeasure = 1)
        assertEquals(listOf(40, 48, 52, 55), messages(seek, 1, ShortMessage.NOTE_ON)
            .filter { it.first == 0L }.map { it.second })
    }

    @Test fun threeFourBassPatternReturnsToBassOnEachDownbeat() {
        val notation = buildMelodyScore(melody.copy(
            beatsPerBar = 3,
            chords = ChordTimeline(3_200, listOf(ChordSegment(0, ChordSymbol(0, bass = 4))), null),
        ))
        val midi = writeScoreMidi(notation, ScoreAudition.ACCOMPANIMENT, pattern = AccompanimentPattern.BASS_CHORD)
        val bassAttacks = messages(midi, 1, ShortMessage.NOTE_ON).filter { it.second == 40 }
        assertEquals(listOf(0L to 40, 240L to 40, 1_680L to 40, 3_120L to 40), bassAttacks)
    }

    @Test fun availableModesFollowWrittenNotesAndUsableChords() {
        assertEquals(listOf(ScoreAudition.MELODY), buildMelodyScore(melody.copy(chords = null)).auditions())
        assertEquals(listOf(ScoreAudition.ACCOMPANIMENT), buildMelodyScore(melody.copy(notes = emptyList())).auditions())
        assertEquals(listOf(ScoreAudition.ORIGINAL), buildMelodyScore(melody.copy(originalAudio = true)).auditions())
    }

    @Test fun `audition from a bar plays only the remainder of a tie from the pickup`() {
        val notation = buildMelodyScore(melody)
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

    @Test fun changingMidiSettingsResumesInsideTheBarAtTheLocalTempo() {
        val score = buildMelodyScore(melody.copy(notes = melody.notes + GameNote(1.25, 1.9, 67)))
        val time = 1_475L
        val index = score.measureIndexAt(time)
        val clip = writeScoreMidi(score, ScoreAudition.ENSEMBLE, index, transpose = 2, startPositionMs = time)
        assertEquals(listOf(0L, 625L), clip.measurePositionsMs)
        assertEquals(listOf(0L to 69), messages(clip, 1, ShortMessage.NOTE_ON))
        assertEquals(listOf(480L to 69), messages(clip, 1, ShortMessage.NOTE_OFF))
        assertEquals(listOf(45, 57, 61, 64), messages(clip, 2, ShortMessage.NOTE_ON).map { it.second })
        assertEquals(1_475L, clip.sourcePositionMs(score, index, time, 0L))
        assertEquals(1_600L, clip.sourcePositionMs(score, index, time, 125L))
        assertEquals(2_100L, clip.sourcePositionMs(score, index, time, 625L))
    }

    @Test fun aClippedPickupKeepsSongTimeWhenTheNextBarStarts() {
        val score = buildMelodyScore(melody)
        val clip = writeScoreMidi(score, ScoreAudition.MELODY, startPositionMs = 125L)
        assertEquals(listOf(0L, 125L, 1_975L), clip.measurePositionsMs)
        assertEquals(200L, clip.sourcePositionMs(score, 0, 125L, 75L))
        assertEquals(250L, clip.sourcePositionMs(score, 0, 125L, 125L))
        assertEquals(3_200L, clip.sourcePositionMs(score, 0, 125L, clip.durationMs))
    }

    private fun messages(midi: ScoreMidi, track: Int, command: Int): List<Pair<Long, Int>> {
        val events = MidiSystem.getSequence(ByteArrayInputStream(midi.bytes)).tracks[track]
        return (0 until events.size()).mapNotNull {
            val event = events[it]
            val message = event.message as? ShortMessage
            if (message?.command == command) event.tick to message.data1 else null
        }
    }
}
