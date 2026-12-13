/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026 for PixelPlayerOSS
 * (docs/rhythm-dsp-chart-generation-plan.md §5.2).
 */
package com.pisces312.piscesplayer.data.rhythm

import io.github.pisces312.rhythm.DspDifficulty
import io.github.pisces312.rhythm.LaneStrategy
import io.github.pisces312.rhythm.RhythmChart

/**
 * Everything the *analysis* half of the pipeline needs. Difficulty is absent on purpose: the
 * master chart is produced once per song, and every difficulty is derived from it later.
 *
 * Loudness / density filtering is absent too: a master keeps every onset and both beat grids,
 * and those filters moved to derivation (`RhythmDeriveOptions`), where they cost no decode.
 */
data class RhythmAnalysisParams(
    /** Skip automatic BPM detection (the octave ambiguity is unsolvable for some songs). */
    val bpmOverride: Double? = null,
    /** Shifts the beat grids' phase; a generation-time alignment knob, not a playback setting. */
    val extraOffsetMs: Int = 0,
)

/**
 * Everything the generator lets the user tune, for the one-difficulty convenience path.
 *
 * The analysis knobs live in [analysis] because they only apply while the master chart is
 * built; a difficulty derived from an existing master cannot re-run them (they need the PCM).
 */
data class RhythmChartGenParams(
    val difficulty: DspDifficulty = DspDifficulty.EASY,
    val laneStrategy: LaneStrategy = LaneStrategy.BAND_ORDER,
    val analysis: RhythmAnalysisParams = RhythmAnalysisParams(),
)

/** Analysis facts worth showing after a run (and worth logging when quality looks off). */
data class DspDiagnostics(
    val detectedBpm: Double,
    val usedBpm: Double,
    val octaveCorrection: Double,
    /** Anchors in the tracked beat grid; 1 means the tracker fell back to a fixed-rate grid. */
    val timingPoints: Int,
    val onsetCount: Int,
    val noteCount: Int,
    val analysisMs: Long,
) {
    val beatMs: Double get() = 60_000.0 / usedBpm
}

/** A generated chart plus the facts needed to explain it. */
data class GeneratedChart(
    val chart: RhythmChart,
    val diagnostics: DspDiagnostics,
)
