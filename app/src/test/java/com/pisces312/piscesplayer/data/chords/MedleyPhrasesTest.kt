package com.pisces312.piscesplayer.data.chords

import io.github.pisces312.music.score.ChordSymbol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MedleyPhrasesTest {
    @Test
    fun ranksRepeatedPhraseAndOffersDifferentOccurrences() {
        val pattern = listOf("C", "G", "Am", "F")
        val timeline = timeline(listOf("Dm", "Em", "D", "B") + pattern + pattern + pattern + listOf("A", "E"))

        val loops = timeline.medleyLoops()

        assertEquals(MedleyLoop(MedleyRange(12_000, 24_000), 3), loops.first())
        assertTrue(MedleyLoop(MedleyRange(24_000, 36_000), 3) in loops)
        assertTrue(MedleyLoop(MedleyRange(36_000, 48_000), 3) in loops)
    }

    @Test
    fun prefersOneCycleToTwoIdenticalCycles() {
        val progression = listOf("C", "G", "Am", "F")
        val timeline = timeline(progression + progression + progression + progression, interval = 2_000)

        assertEquals(MedleyLoop(MedleyRange(0, 8_000), 4), timeline.medleyLoops().first())
    }

    @Test
    fun ignoresOverlappingWindowsAndDoesNotJoinAcrossSilence() {
        val short = timeline(listOf("C", "G", "C"))
        assertTrue(short.medleyLoops().isEmpty())
        val broken = timeline(listOf("C", "G", "N.C.", "Am", "F"))
        assertNull(broken.medleyPhrase(MedleyRange(0, broken.durationMs)))
    }

    @Test
    fun findsTransposedMatchWithSimilarTimingAndRejectsConflictingDurations() {
        val original = timeline(listOf("C", "G", "Am", "F"))
        val query = requireNotNull(original.medleyPhrase(MedleyRange(0, original.durationMs)))
        val transposed = timeline(listOf("D", "A", "Bm7", "G"), interval = 3_500)
        val unbalanced = ChordTimeline(
            12_000,
            listOf("D", "A", "Bm", "G").zip(listOf(0L, 300L, 600L, 1_000L)) { symbol, start ->
                ChordSegment(start, requireNotNull(ChordSymbol.parse(symbol)))
            },
        )

        assertNotNull(transposed.findMedleyPhrase(query))
        assertNull(unbalanced.findMedleyPhrase(query))
    }

    @Test
    fun lowConfidenceRepeatsDoNotBecomeTheDefaultLoop() {
        val timeline = timeline(listOf("C", "F", "C", "F"))

        assertTrue(timeline.copy(segments = timeline.segments.map { it.copy(uncertain = true) }).medleyLoops().isEmpty())
    }

    private fun timeline(symbols: List<String>, interval: Long = 3_000L): ChordTimeline =
        ChordTimeline(interval * symbols.size, symbols.mapIndexed { index, symbol ->
            ChordSegment(index * interval, requireNotNull(ChordSymbol.parse(symbol)))
        })
}
