package com.pisces312.piscesplayer.presentation.components

import com.pisces312.piscesplayer.data.stems.StemResult
import com.pisces312.piscesplayer.data.stems.StemQuality
import com.pisces312.piscesplayer.data.stems.StemSongState
import com.pisces312.piscesplayer.data.stems.StemStage
import com.pisces312.piscesplayer.data.stems.StemTask
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerStemActionTest {
    private val uri = "content://media/1"

    @Test
    fun usesInstallationStatusOfTheChosenModel() {
        val state = StemSongState(installedModels = setOf(StemQuality.FAST))
        assertEquals(PlayerStemAction.START, state.separationAction(StemQuality.FAST))
        assertEquals(PlayerStemAction.SET_UP_MODEL, state.separationAction(StemQuality.HIGH))
    }

    @Test
    fun retriesOnlyUseTheChosenQuality() {
        val state = StemSongState(
            task = StemTask(uri, StemQuality.HIGH, StemStage.FAILED),
            installedModels = setOf(StemQuality.FAST),
        )
        assertEquals(PlayerStemAction.START, state.separationAction(StemQuality.FAST))
        assertEquals(PlayerStemAction.SET_UP_MODEL, state.separationAction(StemQuality.HIGH))
    }

    @Test
    fun activeTaskCannotBeReplacedByASecondTask() {
        for (stage in listOf(StemStage.IMPORTING, StemStage.SEPARATING, StemStage.CANCELLING)) {
            val state = StemSongState(task = StemTask(uri, StemQuality.HIGH, stage))
            assertEquals(PlayerStemAction.BUSY, state.separationAction(StemQuality.FAST))
        }
    }

    @Test
    fun cachedQualityIsReusableAndRerunIsExplicit() {
        val result = StemResult(File("vocals.wav"), File("accompaniment.wav"), 1)
        val state = StemSongState(
            results = mapOf(StemQuality.HIGH to result),
            installedModels = setOf(StemQuality.HIGH),
        )
        assertEquals(PlayerStemAction.USE_CACHED, state.separationAction(StemQuality.HIGH))
        assertEquals(PlayerStemAction.START, state.separationAction(StemQuality.HIGH, rerun = true))
        assertEquals(PlayerStemAction.SET_UP_MODEL, state.separationAction(StemQuality.FAST))
        val busy = state.copy(anotherSongRunning = true)
        assertEquals(PlayerStemAction.USE_CACHED, busy.separationAction(StemQuality.HIGH))
        assertEquals(PlayerStemAction.BUSY, busy.separationAction(StemQuality.HIGH, rerun = true))
    }

    @Test
    fun timelineCanStartBeforeSeparationAndKeepsOlderTracksAccessibleAfterFailure() {
        val empty = StemSongState()
        val failure = StemTask(uri, StemQuality.HIGH, StemStage.FAILED)
        val failed = empty.copy(task = failure)
        val result = StemResult(File("vocals.wav"), File("accompaniment.wav"), 1)

        assertEquals(StemTimelineAction.START, empty.timelineAction(hasActiveStem = false))
        assertEquals(StemTimelineAction.RETRY, failed.timelineAction(hasActiveStem = false))
        assertEquals(StemTimelineAction.SHOW_SHEET, failed.timelineAction(hasActiveStem = true))
        assertEquals(StemTimelineAction.SHOW_SHEET,
            failed.copy(results = mapOf(StemQuality.FAST to result)).timelineAction(hasActiveStem = false))
        assertEquals(StemTimelineAction.SHOW_SHEET,
            empty.copy(task = failure.copy(stage = StemStage.SEPARATING)).timelineAction(hasActiveStem = false))
    }
}
