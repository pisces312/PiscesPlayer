/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026 for PixelPlayerOSS
 * (docs/rhythm-chart-ladder-plan.md §17).
 */
package com.pisces312.piscesplayer.data.rhythm

/**
 * Note filters that used to run between analysis and [RhythmChartGenerator.renderMaster].
 *
 * They now run at derivation time, so a master keeps every onset and the filters cost no decode.
 * The order is fixed — loudness first, then density — because that is the order the generation
 * path applied them in; swapping it changes the kept set.
 */
internal object RhythmDeriveFilters {

    private const val DENSITY_WINDOW_MS = 1_000

    /** Apply both filters in the historical order. `null` means the filter is off. */
    fun apply(
        notes: List<RhythmNote>,
        minRms: Float?,
        maxLocalNps: Double?,
    ): List<RhythmNote> {
        var filtered = notes
        if (minRms != null) filtered = applyLoudness(filtered, minRms)
        if (maxLocalNps != null) filtered = applyDensityCap(filtered, maxLocalNps)
        return filtered
    }

    /**
     * Drop notes whose onset RMS sits below [threshold].
     *
     * The threshold is the absolute value the master stored, never a percentile recomputed over
     * the onsets: the generation-time cutoffs came from the full-song envelope, a different
     * population. `rms == 0` means "unknown" (osu imports, legacy masters) and is kept.
     */
    fun applyLoudness(notes: List<RhythmNote>, threshold: Float): List<RhythmNote> =
        notes.filter { it.rms == 0f || it.rms >= threshold }

    /** Keep stronger onsets first while respecting every half-open one-second window. */
    fun applyDensityCap(notes: List<RhythmNote>, limit: Double): List<RhythmNote> {
        val ranked = notes.indices.sortedByDescending { notes[it].strength }
        val kept = selectWithinDensity(ranked, limit) { notes[it].timeMs }.toHashSet()
        return notes.filterIndexed { index, _ -> index in kept }
    }

    /** Given items in priority order, admit each one only if all windows containing it still fit. */
    fun <T> selectWithinDensity(
        items: List<T>,
        limit: Double,
        reservedTimes: Collection<Int> = emptyList(),
        timeMs: (T) -> Int,
    ): List<T> {
        val budget = limit.toInt().coerceAtLeast(1)
        if (items.size + reservedTimes.size <= budget) return items
        val times = ArrayList(reservedTimes.sorted())
        return items.filter { item ->
            val time = timeMs(item)
            val found = times.binarySearch(time)
            val index = if (found < 0) -found - 1 else found
            times.add(index, time)
            val first = (index - budget).coerceAtLeast(0)
            val last = index.coerceAtMost(times.lastIndex - budget)
            val tooDense = (first..last).any { start ->
                times[start + budget] - times[start] < DENSITY_WINDOW_MS
            }
            if (tooDense) times.removeAt(index)
            !tooDense
        }
    }
}
