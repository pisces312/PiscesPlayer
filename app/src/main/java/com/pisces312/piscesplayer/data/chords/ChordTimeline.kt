package com.pisces312.piscesplayer.data.chords

import io.github.pisces312.music.score.ChordKey
import io.github.pisces312.music.score.ChordSymbol

internal data class ChordSegment(
    val startMs: Long,
    val symbol: ChordSymbol,
    val uncertain: Boolean = false,
    val edited: Boolean = false,
)

internal data class ChordTimeline(
    val durationMs: Long,
    val segments: List<ChordSegment>,
    val key: ChordKey? = null,
    val fromAccompaniment: Boolean = false,
) {
    init {
        require(durationMs > 0 && segments.firstOrNull()?.startMs == 0L && segments.last().startMs < durationMs)
        require(segments.zipWithNext().all { (left, right) -> left.startMs < right.startMs })
    }

    fun indexAt(positionMs: Long): Int {
        if (positionMs !in 0 until durationMs) return -1
        val result = segments.binarySearchBy(positionMs, selector = ChordSegment::startMs)
        return if (result >= 0) result else -result - 2
    }

    fun startRange(index: Int): LongRange {
        val next = segments.getOrNull(index + 1)?.startMs ?: durationMs
        return if (index == 0) 0L..0L else (segments[index - 1].startMs + 1) until next
    }

    fun correct(index: Int, startMs: Long, symbol: ChordSymbol): ChordTimeline {
        require(startMs in startRange(index))
        val newSegment = ChordSegment(startMs, symbol, edited = true)
        return copy(segments = segments.toMutableList().apply { this[index] = newSegment })
    }
}
