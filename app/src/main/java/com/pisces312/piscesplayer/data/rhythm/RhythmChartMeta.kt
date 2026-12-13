/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work, adapted in 2026 from the author's local RhythmChartLab prototype
 * (unified chart model semantics, docs/rhythm-game-integration-plan.md §4).
 */
package com.pisces312.piscesplayer.data.rhythm

import kotlinx.serialization.Serializable

/** Persisted per-song chart metadata and best score. */
@Serializable
data class RhythmChartMeta(
    val chartId: String,
    var songId: String,
    val source: String,
    val difficultyName: String,
    val noteCount: Int,
    val averageNps: Double,
    val durationMs: Int,
    val importedAtMs: Long,
    var bestScore: Int = 0,
    /**
     * `"raw"` for the single master chart, a [DspDifficulty] name in lower case for derived
     * charts, [DspDifficultySpec.KEY_CUSTOM] for a custom difficulty, null for osu imports and
     * for charts stored before the ladder existed.
     */
    val difficultyKey: String? = null,
    /**
     * Grid divisor the derivation snapped with ([DspDifficultySpec.gridDiv]); null for charts
     * stored before custom difficulties existed, where [difficultyKey] recovers it instead.
     * Play-time re-baking needs it, and a custom difficulty has no rung to recover it from.
     */
    val difficultyGridDiv: Int? = null,
    /** Derived charts point at the master they came from; the master itself has no parent. */
    val parentChartId: String? = null,
    /**
     * [importedAtMs] of the master at derivation time. When it no longer matches the current
     * master's timestamp the chart was derived from an older analysis (different beat grid),
     * which the list surfaces as a "master updated" hint.
     */
    val masterGeneratedAtMs: Long? = null,
)

@Serializable
internal data class RhythmLibraryData(
    val schemaVersion: Int = 1,
    val songs: MutableMap<String, MutableList<RhythmChartMeta>> = mutableMapOf(),
)
