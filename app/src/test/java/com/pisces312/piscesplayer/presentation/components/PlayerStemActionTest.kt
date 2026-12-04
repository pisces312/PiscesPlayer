package com.pisces312.piscesplayer.presentation.components

import com.pisces312.piscesplayer.data.stems.StemResult
import com.pisces312.piscesplayer.data.stems.StemSongState
import com.pisces312.piscesplayer.data.stems.StemStage
import com.pisces312.piscesplayer.data.stems.StemTask
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerStemActionTest {
    private val uri = "content://media/1"

    @Test
    fun startsImmediatelyIfSpleeterIsInstalledAndOtherwiseOpensSetup() {
        val state = StemSongState(modelInstalled = true)
        assertEquals(PlayerStemAction.START, state.separationAction())
        assertEquals(PlayerStemAction.SET_UP_MODEL, state.copy(modelInstalled = false).separationAction())
    }

    @Test
    fun failedTaskCanBeRetriedImmediately() {
        val state = StemSongState(
            task = StemTask(uri, StemStage.FAILED),
            modelInstalled = true,
        )
        assertEquals(PlayerStemAction.START, state.separationAction())
    }

    @Test
    fun activeTaskCannotBeReplacedByASecondTask() {
        for (stage in listOf(StemStage.IMPORTING, StemStage.SEPARATING, StemStage.CANCELLING)) {
            val state = StemSongState(task = StemTask(uri, stage))
            assertEquals(PlayerStemAction.BUSY, state.separationAction())
        }
    }

    @Test
    fun separationStillStartsDirectlyWhenAnExistingTrackIsCached() {
        val result = StemResult(File("vocals.wav"), File("accompaniment.wav"), 1)
        val state = StemSongState(
            result = result,
            modelInstalled = true,
        )
        assertEquals(PlayerStemAction.START, state.separationAction())
        assertEquals(StemTimelineAction.SHOW_SHEET, state.timelineAction(hasActiveStem = false))
        assertEquals(PlayerStemAction.BUSY, state.copy(anotherSongRunning = true).separationAction())
    }

    @Test
    fun timelineCanStartBeforeSeparationAndKeepsOlderTracksAccessibleAfterFailure() {
        val empty = StemSongState()
        val failure = StemTask(uri, StemStage.FAILED)
        val failed = empty.copy(task = failure)
        val result = StemResult(File("vocals.wav"), File("accompaniment.wav"), 1)

        assertEquals(StemTimelineAction.START, empty.timelineAction(hasActiveStem = false))
        assertEquals(StemTimelineAction.RETRY, failed.timelineAction(hasActiveStem = false))
        assertEquals(StemTimelineAction.SHOW_SHEET, failed.timelineAction(hasActiveStem = true))
        assertEquals(StemTimelineAction.SHOW_SHEET,
            failed.copy(result = result).timelineAction(hasActiveStem = false))
        assertEquals(StemTimelineAction.SHOW_SHEET,
            empty.copy(task = failure.copy(stage = StemStage.SEPARATING)).timelineAction(hasActiveStem = false))
    }
}
