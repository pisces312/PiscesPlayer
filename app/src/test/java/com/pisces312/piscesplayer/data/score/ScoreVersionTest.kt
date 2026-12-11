package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.analysis.AnalysisVersionStore
import com.pisces312.piscesplayer.data.chords.ChordAnalysisSettings
import com.pisces312.piscesplayer.data.chords.ChordAnalysisSource
import com.pisces312.piscesplayer.data.chords.ChordChangeRate
import com.pisces312.piscesplayer.data.chords.ChordSegment
import com.pisces312.piscesplayer.data.chords.ChordSymbol
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.data.chords.ChordVersionData
import com.pisces312.piscesplayer.data.game.GameNote
import com.pisces312.piscesplayer.data.game.VocalNoteProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScoreVersionTest {
    @get:Rule val folder = TemporaryFolder()

    private val melody = MelodyInput(
        2_000, listOf(0, 500, 1_000, 1_500), 0, 4,
        listOf(GameNote(.125, .250, 65)), chords = null,
    )

    @Test fun melodyVersionsKeepTheNotesAndSettingsAndAnEmptyCatalogSurvivesReopening() {
        val root = folder.newFolder()
        val store = AnalysisVersionStore(root, MelodyVersionData::encode, MelodyVersionData::decode)
        val default = MelodyVersionData(melody)
        val adjusted = default.copy(
            notation = MelodyNotation(3, 1, 25, MelodyQuantization.EIGHTH, false),
            profile = VocalNoteProfile.CLEAN,
            stemGeneration = "result-vocals",
        )
        val first = AnalysisVersions<MelodyVersionData>().add(default)
        val second = first.add(adjusted, "Practice")
        val originalId = requireNotNull(first.activeId)
        val adjustedId = requireNotNull(second.activeId)
        store.save("melody.json", "original", second)
        val reopened = requireNotNull(store.load("melody.json", "original"))
        assertEquals(adjusted, reopened.active?.result)
        val renamed = reopened.rename(adjustedId, "Reading").select(originalId)
        assertEquals(default, renamed.active?.result)
        val fallback = renamed.delete(originalId)
        assertEquals("Reading", fallback.active?.name)
        store.save("melody.json", "original", fallback.delete(adjustedId))
        assertEquals(AnalysisVersions<MelodyVersionData>(), store.load("melody.json", "original"))
        assertNull(store.load("melody.json", "changed"))
    }

    @Test fun aChordCorrectionStaysInItsOwnVersionAndSurvivesReload() {
        val store = AnalysisVersionStore(folder.newFolder(), ChordVersionData::encode, ChordVersionData::decode)
        val initial = ChordVersionData(ChordTimeline(2_000, listOf(
            ChordSegment(0, ChordSymbol(0)), ChordSegment(500, ChordSymbol(7)),
        ), null, true))
        val first = AnalysisVersions<ChordVersionData>().add(initial)
        val corrected = initial.copy(timeline = initial.timeline.correct(1, 625, ChordSymbol(5, bass = 9)))
        val firstId = requireNotNull(first.activeId)
        val regenerated = initial.copy(
            settings = ChordAnalysisSettings(ChordAnalysisSource.MIX, ChordChangeRate.SENSITIVE),
            timeline = initial.timeline.copy(fromAccompaniment = false),
        )
        store.save("chords.json", "original", first.update(firstId, corrected).add(regenerated))
        val reopened = requireNotNull(store.load("chords.json", "original"))
        assertEquals(regenerated, reopened.active?.result)
        assertEquals(corrected, reopened.select(firstId).active?.result)
    }

    @Test fun quantizationChangesNotationWithoutChangingTheRawNotes() {
        val precise = buildMelodyScore(melody)
        val coarse = buildMelodyScore(melody, quantization = MelodyQuantization.EIGHTH, detectTriplets = false)
        assertEquals(6, precise.measures.first().events.first { it.pitch == 65 }.tick)
        assertEquals(12, coarse.measures.first().events.first { it.pitch == 65 }.tick)
        assertEquals(GameNote(.125, .250, 65), melody.notes.single())
    }
}
