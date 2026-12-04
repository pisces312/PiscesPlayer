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
    fun startsImmediatelyWithModelsAndRequestsSetupWithoutThem() {
        val state = StemSongState()
        assertEquals(PlayerStemAction.SET_UP_MODEL, state.playerAction())
        assertEquals(PlayerStemAction.START, state.copy(modelsReady = true).playerAction())
    }

    @Test
    fun failedTaskCanBeRetriedOrSetUpAgain() {
        val state = StemSongState(task = StemTask(uri, StemStage.FAILED), modelsReady = true)
        assertEquals(PlayerStemAction.START, state.playerAction())
        assertEquals(PlayerStemAction.SET_UP_MODEL, state.copy(modelsReady = false).playerAction())
    }

    @Test
    fun activeTaskOffersProgressEvenWhileModelsAreImportingOrCancellationIsPending() {
        for (stage in listOf(StemStage.IMPORTING, StemStage.SEPARATING, StemStage.CANCELLING)) {
            val state = StemSongState(task = StemTask(uri, stage))
            assertEquals(PlayerStemAction.PROGRESS, state.playerAction())
        }
    }

    @Test
    fun existingTracksAreSelectableEvenWhileAnotherSongIsSeparating() {
        val state = StemSongState(anotherSongRunning = true)
        val result = StemResult(File("vocals.wav"), File("accompaniment.wav"), 1)
        assertEquals(PlayerStemAction.BUSY, state.playerAction())
        assertEquals(PlayerStemAction.SWITCH_TRACK, state.copy(result = result).playerAction())
    }
}
