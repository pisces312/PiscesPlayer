package com.pisces312.piscesplayer.data.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePlaybackTurnTest {
    @Test fun timeoutCanRestoreOnlyAnOriginallyPlayingTurn() {
        val playback = VoicePlaybackTurn()
        assertEquals(true, playback.consume(playback.begin(wasPlaying = true)))
        assertEquals(false, playback.consume(playback.begin(wasPlaying = false)))
    }

    @Test fun explicitPauseAndStopReplaceTheOriginalPlaybackIntent() {
        assertFalse(VoiceCommand.PAUSE.returnsToPriorPlayback())
        assertFalse(VoiceCommand.STOP.returnsToPriorPlayback())
        assertTrue(null.returnsToPriorPlayback())
        assertTrue(VoiceCommand.NEXT.returnsToPriorPlayback())
        assertTrue(VoiceCommand.PREVIOUS.returnsToPriorPlayback())
    }

    @Test fun oldTimeoutCannotConsumeAnotherTurn() {
        val playback = VoicePlaybackTurn()
        val old = playback.begin(wasPlaying = true)
        val current = playback.begin(wasPlaying = false)
        assertNull(playback.consume(old))
        assertEquals(false, playback.consume(current))
        assertNull(playback.consume(current))
    }

    @Test fun manualTransportOrFocusLossInvalidatesThePendingResume() {
        val playback = VoicePlaybackTurn()
        val active = playback.begin(wasPlaying = true)
        playback.invalidate()
        assertNull(playback.consume(active))
    }

    @Test fun onlyRecognizedCommandIdsCanReachPlayback() {
        assertEquals(VoiceCommand.STOP, VoiceCommand.fromKeyword("STOP"))
        assertNull(VoiceCommand.fromKeyword("REJECT"))
        assertNull(VoiceCommand.fromKeyword("WAKE"))
    }
}
