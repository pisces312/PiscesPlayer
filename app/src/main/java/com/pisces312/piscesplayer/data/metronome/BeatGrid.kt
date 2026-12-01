package com.pisces312.piscesplayer.data.metronome

import kotlin.math.ceil
import kotlin.math.roundToLong

internal class BeatGrid(sampleRate: Int, bpm: Int, private val anchorFrame: Double) {
    init {
        require(sampleRate > 0)
        require(bpm in TempoPreset.MIN_BPM..TempoPreset.MAX_BPM)
    }

    private val framesPerBeat = sampleRate * 60.0 / bpm

    fun frameAt(beatIndex: Long): Long = (anchorFrame + beatIndex * framesPerBeat).roundToLong()

    fun firstBeatAtOrAfter(frame: Long): Long {
        val estimate = ceil((frame - 0.5 - anchorFrame) / framesPerBeat)
            .toLong().coerceAtLeast(0)
        return if (frameAt(estimate) < frame) estimate + 1 else estimate
    }
}
