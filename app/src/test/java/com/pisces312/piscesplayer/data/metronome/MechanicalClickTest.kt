package com.pisces312.piscesplayer.data.metronome

import com.google.common.truth.Truth.assertThat
import kotlin.math.abs
import org.junit.jupiter.api.Test

class MechanicalClickTest {
    @Test
    fun `click has headroom and decays well before the next beat at maximum tempo`() {
        for (sampleRate in listOf(44_100, 48_000, 96_000)) {
            val click = MechanicalClick.render(sampleRate)
            assertThat(click.size).isEqualTo(sampleRate / 25)
            assertThat(click.size.toLong()).isLessThan(BeatGrid(sampleRate, TempoPreset.MAX_BPM, 0.0).frameAt(1))
            assertThat(click.first().toInt()).isEqualTo(0)
            assertThat(click.last().toInt()).isEqualTo(0)
            assertThat(click.maxOf { abs(it.toInt()) }).isIn(24_000..26_000)
            val firstEightMilliseconds = click.take(sampleRate * 8 / 1_000)
            val meanSquare = firstEightMilliseconds.map { it.toDouble() * it }.average()
            assertThat(meanSquare).isGreaterThan(64_000_000.0)
            assertThat(click.takeLast(sampleRate / 100).maxOf { abs(it.toInt()) }).isLessThan(1_000)
        }
    }
}
