package com.pisces312.piscesplayer.data.metronome

import com.google.common.truth.Truth.assertThat
import kotlin.math.abs
import org.junit.jupiter.api.Test

class MetronomeTimingTest {
    @Test
    fun `six common presets are fixed and shared boundaries select the faster marking`() {
        assertThat(TempoPreset.common.map { it.bpm })
            .containsExactly(50, 72, 92, 112, 144, 184).inOrder()
        assertThat(TempoPreset.forBpm(119)).isEqualTo(TempoPreset.MODERATO)
        assertThat(TempoPreset.forBpm(120)).isEqualTo(TempoPreset.ALLEGRO)
        assertThat(TempoPreset.forBpm(208)).isEqualTo(TempoPreset.PRESTISSIMO)
        assertThat(TempoPreset.forBpm(209)).isNull()
        assertThat(TempoPreset.forBpm(39)).isNull()
    }

    @Test
    fun `absolute beat frames stay within one frame after ten minutes`() {
        for (sampleRate in listOf(44_100, 48_000)) {
            val grid = BeatGrid(sampleRate, bpm = 123, anchorFrame = 0.0)
            for (index in 0L..1_230L) {
                val ideal = index * 60.0 * sampleRate / 123
                assertThat(abs(grid.frameAt(index) - ideal)).isAtMost(0.5)
            }
        }
    }

    @Test
    fun `phase lock jumps over missed beats and includes an exact write boundary`() {
        val grid = BeatGrid(48_000, bpm = 120, anchorFrame = -72_000.0)
        assertThat(grid.firstBeatAtOrAfter(96_000)).isEqualTo(7L)
        assertThat(grid.firstBeatAtOrAfter(96_001)).isEqualTo(8L)
        assertThat(grid.frameAt(8)).isEqualTo(120_000L)
    }

    @Test
    fun `tap reports the last accepted press and discards accidental taps`() {
        val taps = TapTempo()
        assertThat(taps.tap(1_000_000_000)).isNull()
        assertThat(taps.tap(1_500_000_000)).isEqualTo(TapTempo.Result(120, 1_500_000_000))
        assertThat(taps.tap(1_525_000_000)).isNull()
        assertThat(taps.tap(2_000_000_000)).isEqualTo(TapTempo.Result(120, 2_000_000_000))
    }

    @Test
    fun `tap restarts after rhythm change or explicit reset`() {
        val taps = TapTempo()
        taps.tap(0)
        taps.tap(500_000_000)
        assertThat(taps.tap(1_500_000_000)).isNull()
        assertThat(taps.tap(2_500_000_000)).isEqualTo(TapTempo.Result(60, 2_500_000_000))
        taps.reset()
        assertThat(taps.tap(3_500_000_000)).isNull()
    }

    @Test
    fun `clock upgrades from the playback head only after timestamps advance`() {
        val clock = MetronomeClock(48_000)
        clock.update(1, 48_000, 2_000_000_000, 24_000, 2_000_000_000)
        assertThat(clock.nanosAt(48_000)).isEqualTo(2_000_000_000)
        clock.update(1, 96_000, 3_000_000_000, 72_000, 3_000_000_000)
        assertThat(clock.nanosAt(96_000)).isEqualTo(3_500_000_000)
        clock.update(1, 96_000, 3_100_000_000, 72_000, 3_000_000_000)
        assertThat(clock.frameAt(3_500_000_000)).isEqualTo(96_000.0)
    }

    @Test
    fun `clock invalidates the old anchor when the output changes`() {
        val clock = MetronomeClock(48_000)
        clock.update(1, 48_000, 2_000_000_000, 24_000, 2_000_000_000)
        clock.update(1, 96_000, 3_000_000_000, 72_000, 3_000_000_000)
        assertThat(clock.update(2, 120_000, 3_900_000_000, 72_000, 3_000_000_000)).isTrue()
        assertThat(clock.nanosAt(120_000)).isEqualTo(3_900_000_000)
    }
}
