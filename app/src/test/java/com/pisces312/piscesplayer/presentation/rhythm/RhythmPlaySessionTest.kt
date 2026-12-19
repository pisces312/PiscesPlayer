package com.pisces312.piscesplayer.presentation.rhythm

import com.pisces312.piscesplayer.data.rhythm.RhythmEndTiming
import com.pisces312.piscesplayer.data.rhythm.RhythmManualSongClock
import io.github.pisces312.rhythm.RhythmChart
import io.github.pisces312.rhythm.RhythmJudgement
import io.github.pisces312.rhythm.RhythmNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RhythmPlaySessionTest {

    private fun chart() = RhythmChart(
        source = RhythmChart.SOURCE_OSU,
        difficultyName = "Test",
        notes = listOf(
            RhythmNote(0, 1000, 0),
            RhythmNote(1, 2000, 1),
        ),
        durationMs = 5000,
    )

    private fun session() = RhythmPlaySession(
        chart(),
        RhythmManualSongClock(durationMs = 5000.0),
        leadInMs = 0.0,
    )

    @Test
    fun settleAggregatesJudgementsFromTheClock() {
        val session = session()
        session.clock.start()

        assertEquals(RhythmJudgement.PERFECT, session.keyDown(lane = 0, songTimeMs = 1000.0).judgement)
        session.tick(songTimeMs = 3000.0)

        val result = session.settle()
        assertEquals("Test", result.difficultyName)
        assertEquals(2, result.noteCount)
        assertEquals(500_000, result.score)
        assertEquals(0.5, result.accuracy, 1e-9)
        assertEquals(1, result.maxCombo)
        assertEquals(1, result.counts[RhythmJudgement.PERFECT])
        assertEquals(1, result.counts[RhythmJudgement.MISS])
    }

    @Test
    fun restartResetsEngineForTheSameChart() {
        val session = session()
        session.clock.start()
        session.keyDown(lane = 0, songTimeMs = 1000.0)
        assertEquals(500_000, session.engine.score)

        session.restart()

        assertEquals(0, session.engine.score)
        assertEquals(0, session.engine.combo)
        assertTrue(session.engine.isNotePending(0))
        assertTrue(session.engine.isNotePending(1))
    }

    @Test
    fun seekStartsANewPracticeSegmentAtTheCalibratedPosition() {
        val clock = RhythmManualSongClock(durationMs = 5000.0, offsetMs = 100.0)
        val session = RhythmPlaySession(chart(), clock)
        session.restart()
        session.keyDown(lane = 0, songTimeMs = 1000.0)

        session.seekTo(950.0)

        assertEquals(1050.0, clock.nowMs(), 1e-9)
        assertTrue(clock.isPlaying)
        assertTrue(session.isPractice)
        assertEquals(0, session.engine.score)
        assertEquals(0, session.engine.combo)
        assertEquals(listOf(1), session.activeNotes.map { it.id })
        assertTrue(session.tick(clock.nowMs()).isEmpty())
        assertEquals(RhythmJudgement.PERFECT, session.keyDown(lane = 1, songTimeMs = 2000.0).judgement)
        assertEquals(500_000, session.score)
        assertEquals(0.5, session.accuracy, 1e-9)

        val result = session.settle()
        assertEquals(2, result.noteCount)
        assertEquals(500_000, result.score)
        assertEquals(0.5, result.accuracy, 1e-9)
        assertEquals(1, result.skippedNoteCount)
        assertEquals(0, result.counts[RhythmJudgement.MISS])

        session.seekTo(0.0)

        assertTrue(session.isPractice)
        assertTrue(session.engine.isNotePending(0))
        assertTrue(session.engine.isNotePending(1))
        assertEquals(0, session.engine.score)

        session.restart()

        assertFalse(session.isPractice)
        assertEquals(2, session.engine.totalNotes)
    }

    @Test
    fun seekingPastAllNotesAwardsNoPointsEvenWithNoMisses() {
        val session = session()
        session.restart()
        session.seekTo(4000.0)

        val result = session.settle()
        assertEquals(2, result.noteCount)
        assertEquals(2, result.skippedNoteCount)
        assertEquals(0, result.score)
        assertEquals(0.0, result.accuracy, 1e-9)
        assertEquals(0, result.counts[RhythmJudgement.MISS])
    }

    @Test
    fun defaultWaitsForAudioOutputAndInputGraceAfterNotesEnd() {
        val clock = RhythmManualSongClock(durationMs = 5000.0)
        val session = RhythmPlaySession(chart(), clock)
        clock.start()

        clock.setTime(3000.0)
        assertTrue(session.lastNoteFinished(clock.nowMs()))
        assertFalse(session.isFinished(clock.nowMs()))
        assertFalse(session.isFinished(clock.durationMs))

        clock.setTime(5000.0)
        assertFalse(session.isFinished(clock.nowMs(), allowAudioEnd = false))
        assertTrue(session.isFinished(clock.nowMs()))
    }

    @Test
    fun negativeOffsetRunSettlesWhenTheAudioDrains() {
        val clock = RhythmManualSongClock(durationMs = 5000.0, offsetMs = -100.0)
        val lateNote = RhythmChart(
            source = RhythmChart.SOURCE_OSU,
            difficultyName = "Test",
            notes = listOf(RhythmNote(0, 4800, 0)),
            durationMs = 5000,
        )
        val session = RhythmPlaySession(lateNote, clock, endTiming = RhythmEndTiming.LAST_NOTE)
        clock.start()
        clock.setTime(5000.0)

        assertFalse(session.lastNoteFinished(clock.nowMs()))
        assertTrue(session.isFinished(clock.nowMs()))
    }

    @Test
    fun positiveOffsetDoesNotEndTheRunBeforeTheAudioDrains() {
        val clock = RhythmManualSongClock(durationMs = 5000.0, offsetMs = 100.0)
        val session = RhythmPlaySession(chart(), clock)
        clock.start()
        clock.setTime(4950.0)

        assertFalse(session.isFinished(clock.nowMs()))
        clock.setTime(5000.0)
        assertTrue(session.isFinished(clock.nowMs()))
    }

    @Test
    fun lastNoteModeSettlesAfterTheInclusiveJudgementWindow() {
        val clock = RhythmManualSongClock(durationMs = 30_000.0)
        val session = RhythmPlaySession(chart(), clock, endTiming = RhythmEndTiming.LAST_NOTE)
        clock.start()

        assertFalse(session.isFinished(2140.0))
        assertTrue(session.isFinished(2140.1))
    }

    @Test
    fun dropsNotesBeforeTheLeadIn() {
        val early = RhythmChart(
            source = RhythmChart.SOURCE_OSU,
            difficultyName = "Test",
            notes = listOf(
                RhythmNote(0, 500, 0),
                RhythmNote(1, 2000, 1),
            ),
            durationMs = 5000,
        )
        val session = RhythmPlaySession(
            early,
            RhythmManualSongClock(durationMs = 5000.0),
            leadInMs = RhythmChart.LEAD_IN_MS,
        )

        assertEquals(listOf(1), session.chart.notes.map { it.id })
        assertEquals(1, session.engine.totalNotes)
        assertFalse(session.engine.isNotePending(0))
        assertTrue(session.engine.isNotePending(1))
        session.keyDown(lane = 1, songTimeMs = 2000.0)

        val result = session.settle()
        assertEquals(1, result.noteCount)
        assertEquals(0, result.skippedNoteCount)
        assertEquals(1_000_000, result.score)
    }
}
