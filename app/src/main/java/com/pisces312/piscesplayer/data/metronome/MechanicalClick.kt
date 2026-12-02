package com.pisces312.piscesplayer.data.metronome

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

internal object MechanicalClick {
    private const val DURATION_SECONDS = 0.040
    private const val PEAK = 25_000

    // Render once per audio session. A short noise transient models the impact;
    // damped, inharmonic resonances supply the body of the wooden click.
    fun render(sampleRate: Int): ShortArray {
        val random = Random(312)
        val smoothing = 1 - exp(-2 * PI * 3_800 / sampleRate)
        val samples = DoubleArray((sampleRate * DURATION_SECONDS).roundToInt())
        var filteredNoise = 0.0
        for (i in samples.indices) {
            val time = i.toDouble() / sampleRate
            val attack = (time / 0.00035).coerceAtMost(1.0)
            val release = ((samples.lastIndex - i).toDouble() / sampleRate / 0.006).coerceAtMost(1.0)
            filteredNoise += smoothing * (random.nextDouble(-1.0, 1.0) - filteredNoise)
            val impact = 0.62 * filteredNoise * exp(-time / 0.002)
            val body = 0.62 * sin(2 * PI * 860 * time) * exp(-time / 0.008) +
                0.38 * sin(2 * PI * 1_570 * time) * exp(-time / 0.005) +
                0.22 * sin(2 * PI * 2_480 * time) * exp(-time / 0.003)
            samples[i] = attack * release * (impact + body)
        }
        val peak = samples.maxOf { abs(it) }
        return ShortArray(samples.size) { i -> (samples[i] * PEAK / peak).roundToInt().toShort() }
    }
}
