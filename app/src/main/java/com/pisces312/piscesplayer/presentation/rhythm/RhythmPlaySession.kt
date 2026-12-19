/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work, adapted in 2026 from the author's local RhythmChartLab prototype
 * (UI-independent play session with an injected clock).
 */
package com.pisces312.piscesplayer.presentation.rhythm

import com.pisces312.piscesplayer.data.rhythm.RhythmEndTiming
import com.pisces312.piscesplayer.data.rhythm.RhythmSongClock
import io.github.pisces312.rhythm.RhythmChart
import io.github.pisces312.rhythm.RhythmJudgement
import io.github.pisces312.rhythm.RhythmJudgementConfig
import io.github.pisces312.rhythm.RhythmJudgementEngine
import io.github.pisces312.rhythm.RhythmJudgementEvent
import io.github.pisces312.rhythm.RhythmSessionResult
import kotlin.math.roundToInt

/**
 * One gameplay run: one chart + injected clock + judgement engine.
 *
 * Notes charted before [leadInMs] are dropped from the run (the per-chart skip-prefix setting,
 * default 0 = show everything); the dropped notes are also excluded from the score denominator.
 * Purely a play-time filter: the chart keeps every note, so the value is free to change between
 * runs.
 */
class RhythmPlaySession(
    chart: RhythmChart,
    val clock: RhythmSongClock,
    val approachMs: Double = 1500.0,
    val config: RhythmJudgementConfig = RhythmJudgementConfig(),
    leadInMs: Double = 0.0,
    private val endTiming: RhythmEndTiming = RhythmEndTiming.AUDIO_END,
) {
    val chart: RhythmChart = chart.withoutLeadIn(leadInMs)

    /**
     * When even the chronologically last note has left the widest judgement window.
     * [RhythmJudgementEngine] sorts its queues internally, so the stored chart order
     * cannot be trusted here — take the max once at construction instead.
     */
    private val lastNoteEndMs: Double = this.chart.notes.maxOf { it.timeMs } + config.goodMs

    var activeNotes = this.chart.notes
        private set
    var isPractice = false
        private set
    var engine: RhythmJudgementEngine = buildEngine()
        private set

    val score: Int
        get() = (engine.score.toDouble() * engine.totalNotes / chart.notes.size).roundToInt()

    val accuracy: Double
        get() {
            val skipped = chart.notes.size - engine.totalNotes
            if (skipped == 0) return engine.accuracy
            val judged = RhythmJudgement.SCORING.sumOf { engine.counts[it] ?: 0 }
            return engine.accuracy * judged / (judged + skipped)
        }

    fun keyDown(lane: Int, songTimeMs: Double): RhythmJudgementEvent = engine.hit(lane, songTimeMs)

    fun tick(songTimeMs: Double): List<RhythmJudgementEvent> = engine.advance(songTimeMs)

    fun lastNoteFinished(songTimeMs: Double): Boolean = songTimeMs > lastNoteEndMs

    /** [allowAudioEnd] lets the UI finish processing queued input after the output drains. */
    fun isFinished(songTimeMs: Double, allowAudioEnd: Boolean = true): Boolean {
        return (allowAudioEnd && clock.finished) ||
            (endTiming == RhythmEndTiming.LAST_NOTE && lastNoteFinished(songTimeMs))
    }

    fun pause() = clock.pause()

    fun resume() = clock.resume()

    fun seekTo(positionMs: Double) {
        val chartTimeMs = clock.seekTo(positionMs) + clock.offsetMs
        isPractice = true
        activeNotes = chart.notes.filter { it.timeMs >= chartTimeMs }
        engine = buildEngine()
    }

    fun restart() {
        clock.restart()
        isPractice = false
        activeNotes = chart.notes
        engine = buildEngine()
    }

    fun settle(): RhythmSessionResult {
        engine.finish()
        return RhythmSessionResult(
            difficultyName = chart.difficultyName,
            noteCount = chart.notes.size,
            score = score,
            accuracy = accuracy,
            maxCombo = engine.maxCombo,
            counts = engine.counts.toMap(),
            errorsMs = engine.errorsMs(),
            offsetMs = clock.offsetMs,
        )
    }

    private fun buildEngine(): RhythmJudgementEngine = RhythmJudgementEngine(activeNotes, config)
}

internal val RhythmSessionResult.skippedNoteCount: Int
    get() = noteCount - RhythmJudgement.SCORING.sumOf { counts[it] ?: 0 }
