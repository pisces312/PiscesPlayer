package com.pisces312.piscesplayer.data.game

internal val gameModelNames = listOf("encoder", "dur2bd", "segmenter", "bd2dur", "estimator")

internal data class GameInference(
    val notes: List<GameNote>,
    val loadMs: Long,
    val inferenceMs: Long,
    val windowCount: Int,
    val fixedSampling: Boolean,
    val engineBaselinePssKiB: Long = 0,
    val enginePeakPssKiB: Long = 0,
)
