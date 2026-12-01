package com.pisces312.piscesplayer.data.metronome

import kotlin.math.roundToInt

internal class TapTempo {
    data class Result(val bpm: Int, val anchorNanos: Long)

    private var lastTapNanos: Long? = null
    private val recentIntervals = ArrayDeque<Long>(HISTORY_SIZE)

    fun tap(nowNanos: Long): Result? {
        val previousTap = lastTapNanos
        if (previousTap == null) {
            lastTapNanos = nowNanos
            return null
        }

        val interval = nowNanos - previousTap
        if (interval < MIN_TAP_GAP_NANOS) return null
        lastTapNanos = nowNanos

        val previousInterval = recentIntervals.lastOrNull()
        val changedTempo = previousInterval != null &&
            maxOf(interval, previousInterval) > minOf(interval, previousInterval) * 1.4
        if (interval !in MIN_INTERVAL_NANOS..MAX_INTERVAL_NANOS || changedTempo) {
            recentIntervals.clear()
            return null
        }

        if (recentIntervals.size == HISTORY_SIZE) recentIntervals.removeFirst()
        recentIntervals.addLast(interval)
        val bpm = (NANOS_PER_MINUTE / recentIntervals.average()).roundToInt()
        return Result(bpm.coerceIn(TempoPreset.MIN_BPM, TempoPreset.MAX_BPM), nowNanos)
    }

    fun reset() {
        lastTapNanos = null
        recentIntervals.clear()
    }

    private companion object {
        const val HISTORY_SIZE = 4
        const val NANOS_PER_MINUTE = 60_000_000_000.0
        const val MIN_TAP_GAP_NANOS = 50_000_000L
        const val MIN_INTERVAL_NANOS = 140_000_000L
        const val MAX_INTERVAL_NANOS = 3_000_000_000L
    }
}
