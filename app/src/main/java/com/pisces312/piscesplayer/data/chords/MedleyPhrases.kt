package com.pisces312.piscesplayer.data.chords

import io.github.pisces312.music.score.ChordSymbol
import kotlin.math.abs

internal data class MedleyRange(val startMs: Long, val endMs: Long) {
    init {
        require(startMs >= 0 && endMs > startMs)
    }

    val durationMs get() = endMs - startMs
}

internal data class MedleyPhrase(
    val range: MedleyRange,
    val symbols: List<ChordSymbol>,
    val durations: List<Long>,
    val confidence: Double,
) {
    val pattern get() = symbols.map { it.transposed(-symbols.first().root) }
}

internal data class MedleyLoop(val range: MedleyRange, val occurrences: Int)

internal fun ChordTimeline.medleyLoops(): List<MedleyLoop> {
    val spans = medleySpans()
    val phrases = (2..8).flatMap { size -> medleyPhrases(spans, size).filterNot { it.hasShorterCycle() }.toList() }
    // Count repetitions at the same pitch within a song. Transpositions are allowed across songs.
    val ranked = phrases.groupBy(MedleyPhrase::symbols).values.mapNotNull { group ->
        val occurrences = mutableListOf<MedleyPhrase>()
        for (phrase in group) {
            if (occurrences.isEmpty() || (
                    phrase.range.startMs >= occurrences.last().range.endMs &&
                        phrase.similarTiming(occurrences.first(), withinSong = true)
                    )
            ) occurrences += phrase
        }
        if (occurrences.size < 2) return@mapNotNull null
        val typicalLength = occurrences.map { it.range.durationMs }.sorted()[occurrences.size / 2]
        val coverage = occurrences.sumOf { it.range.durationMs * it.confidence }
        val lengthWeight = minOf(typicalLength / 9_000.0, 1.0)
        occurrences to coverage * lengthWeight
    }.sortedByDescending { (_, score) -> score }

    val choices = mutableListOf<MedleyLoop>()
    for ((occurrences, _) in ranked) {
        for (phrase in occurrences.sortedWith(compareByDescending<MedleyPhrase> { it.confidence }
            .thenBy { it.range.startMs })) {
            val range = phrase.range
            if (choices.none { abs(it.range.startMs - range.startMs) < 600 }) {
                choices += MedleyLoop(range, occurrences.size)
                if (choices.size == 6) return choices
            }
        }
    }
    return choices
}

internal fun ChordTimeline.medleyPhrase(range: MedleyRange): MedleyPhrase? {
    val spans = medleySpans(range)
    if (spans.size !in 2..8) return null
    return medleyPhrases(spans, spans.size).firstOrNull()
}

internal fun ChordTimeline.findMedleyPhrase(query: MedleyPhrase): MedleyPhrase? {
    val pattern = query.pattern
    return medleyPhrases(medleySpans(), pattern.size)
        .filter { it.pattern == pattern && it.similarTiming(query, withinSong = false) }
        .maxByOrNull { it.confidence - abs(it.range.durationMs.toDouble() / query.range.durationMs - 1) * 0.3 }
}

private data class MedleySpan(
    val range: MedleyRange,
    val symbol: ChordSymbol,
    val confidentMs: Long,
)

private fun ChordTimeline.medleySpans(range: MedleyRange = MedleyRange(0, durationMs)): List<MedleySpan> {
    val spans = mutableListOf<MedleySpan>()
    for ((index, segment) in segments.withIndex()) {
        val start = maxOf(segment.startMs, range.startMs)
        val end = minOf(segments.getOrNull(index + 1)?.startMs ?: durationMs, range.endMs)
        if (start >= end) continue
        val symbol = segment.symbol.forMatching()
        val confidentMs = if (!segment.uncertain || segment.edited) end - start else 0
        val previous = spans.lastOrNull()
        if (previous?.symbol == symbol) {
            spans[spans.lastIndex] = previous.copy(
                range = MedleyRange(previous.range.startMs, end),
                confidentMs = previous.confidentMs + confidentMs,
            )
        } else {
            spans += MedleySpan(MedleyRange(start, end), symbol, confidentMs)
        }
    }
    return spans
}

private fun medleyPhrases(spans: List<MedleySpan>, size: Int): Sequence<MedleyPhrase> =
    spans.asSequence().windowed(size).mapNotNull { window ->
        if (window.any { it.symbol == ChordSymbol.NoChord }) return@mapNotNull null
        val range = MedleyRange(window.first().range.startMs, window.last().range.endMs)
        if (range.durationMs !in 2_500..40_000) return@mapNotNull null
        val confidence = window.sumOf(MedleySpan::confidentMs).toDouble() / range.durationMs
        if (confidence < 0.65) return@mapNotNull null
        MedleyPhrase(range, window.map(MedleySpan::symbol), window.map { it.range.durationMs }, confidence)
    }

private fun MedleyPhrase.hasShorterCycle(): Boolean = (2..symbols.size / 2).any { period ->
    symbols.size % period == 0 && (period until symbols.size).all { index ->
        val first = index % period
        symbols[index] == symbols[first] && abs(durations[index] - durations[first]) <= maxOf(180, durations[first] / 4)
    }
}

private fun MedleyPhrase.similarTiming(other: MedleyPhrase, withinSong: Boolean): Boolean {
    val ratio = range.durationMs.toDouble() / other.range.durationMs
    val tolerance = if (withinSong) 0.25 else 0.45
    if (abs(ratio - 1.0) > tolerance) return false
    val difference = durations.indices.sumOf { index ->
        abs(durations[index].toDouble() / range.durationMs - other.durations[index].toDouble() / other.range.durationMs)
    }
    return difference < if (withinSong) 0.35 else 0.5
}
