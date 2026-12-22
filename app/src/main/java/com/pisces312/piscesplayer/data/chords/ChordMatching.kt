package com.pisces312.piscesplayer.data.chords

import io.github.pisces312.music.score.ChordQuality
import io.github.pisces312.music.score.ChordSymbol

internal data class ChordClip(
    val rows: IntRange,
    val firstChordRows: IntRange,
    val startMs: Long,
    val endMs: Long,
    val symbols: List<ChordSymbol>,
)

internal fun ChordTimeline.chordClipStartingAt(row: Int): ChordClip? =
    chordClips().firstOrNull { row in it.firstChordRows }

internal fun ChordTimeline.findChordMatch(query: ChordClip): ChordClip? {
    val pattern = query.symbols.relativePattern()
    return chordClips().firstOrNull { it.symbols.relativePattern() == pattern }
}

private fun ChordTimeline.chordClips(): Sequence<ChordClip> {
    val symbols = segments.map { segment ->
        segment.symbol.takeIf { it != ChordSymbol.NoChord && (!segment.uncertain || segment.edited) }
    }
    val changes = symbols.indices.asSequence().filter { index ->
        index == 0 || symbols[index]?.forMatching() != symbols[index - 1]?.forMatching()
    }
    return (changes + segments.size).windowed(5).mapNotNull { boundaries ->
        val chords = boundaries.take(4).map { symbols[it] ?: return@mapNotNull null }
        val start = boundaries.first()
        val end = boundaries.last()
        ChordClip(
            rows = start until end,
            firstChordRows = start until boundaries[1],
            startMs = segments[start].startMs,
            endMs = segments.getOrNull(end)?.startMs ?: durationMs,
            symbols = chords,
        )
    }
}

private fun List<ChordSymbol>.relativePattern(): List<ChordSymbol> =
    map { it.forMatching().transposed(-first().root) }

internal fun ChordSymbol.forMatching(): ChordSymbol {
    val family = when (quality) {
        ChordQuality.DOMINANT_SEVENTH, ChordQuality.MAJOR_SEVENTH,
        ChordQuality.SIXTH, ChordQuality.ADD_NINTH -> ChordQuality.MAJOR
        ChordQuality.MINOR_SEVENTH, ChordQuality.MINOR_SIXTH -> ChordQuality.MINOR
        else -> quality
    }
    return ChordSymbol(root, family)
}
