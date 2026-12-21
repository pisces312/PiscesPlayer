package com.pisces312.piscesplayer.data.chords

import com.google.common.truth.Truth.assertThat
import io.github.pisces312.music.score.ChordSymbol
import org.junit.jupiter.api.Test

class ChordMatchingTest {
    @Test
    fun `match across keys and preserve the earliest clip boundaries`() {
        val query = timeline("C", "G", "Am", "F").chordClipStartingAt(0)!!
        val candidate = timeline("N.C.", "G/B", "D7", "Em7", "Cmaj7", "G", "D", "Em", "C")
        val result = candidate.findChordMatch(query)

        assertThat(result?.startMs).isEqualTo(1_000L)
        assertThat(result?.endMs).isEqualTo(5_000L)
        assertThat(result?.symbols?.map { it.displayName }).containsExactly("G/B", "D7", "Em7", "Cmaj7").inOrder()
        assertThat(timeline("G", "D", "E", "C").findChordMatch(query)).isNull()
        assertThat(timeline("G", "Em", "D", "C").findChordMatch(query)).isNull()
    }

    @Test
    fun `a new inversion of the same chord does not advance the progression`() {
        val timeline = timeline("Cmaj7", "C/E", "G", "Am", "F")
        val fromInversion = timeline.chordClipStartingAt(1)

        assertThat(fromInversion).isEqualTo(timeline.chordClipStartingAt(0))
        assertThat(fromInversion?.rows).isEqualTo(0..4)
        assertThat(fromInversion?.endMs).isEqualTo(timeline.durationMs)
        assertThat(timeline.chordClipStartingAt(2)).isNull()
    }

    @Test
    fun `silence and uncorrected uncertain chords interrupt matches`() {
        val query = timeline("C", "G", "Am", "F").chordClipStartingAt(0)!!
        val candidate = timeline("G", "D", "Em", "C")
        val uncertain = candidate.copy(segments = candidate.segments.mapIndexed { index, segment ->
            if (index == 2) segment.copy(uncertain = true) else segment
        })

        assertThat(timeline("G", "D", "N.C.", "Em", "C").findChordMatch(query)).isNull()
        assertThat(uncertain.findChordMatch(query)).isNull()
        assertThat(uncertain.correct(2, 2_000L, requireNotNull(ChordSymbol.parse("Em"))).findChordMatch(query)).isNotNull()
    }

    private fun timeline(vararg chords: String): ChordTimeline = ChordTimeline(
        durationMs = chords.size * 1_000L,
        segments = chords.mapIndexed { index, chord ->
            ChordSegment(index * 1_000L, requireNotNull(ChordSymbol.parse(chord)))
        },
    )
}
