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

    @Test fun invalidateSignalsOnlyOncePerActiveTurn() {
        val playback = VoicePlaybackTurn()
        assertFalse(playback.invalidate())
        val active = playback.begin(wasPlaying = true)
        assertTrue(playback.invalidate())
        assertFalse(playback.invalidate())
        assertNull(playback.consume(active))

        val consumed = playback.begin(wasPlaying = true)
        assertEquals(true, playback.consume(consumed))
        assertFalse(playback.invalidate())
    }

    @Test fun cueLeadInKeepsCommandGraphAwayFromCueAndPauseTails() {
        assertEquals(440L, voiceCueLeadInMs(soundEnabled = true))
        assertEquals(120L, voiceCueLeadInMs(soundEnabled = false))
    }

    @Test fun rmsLevelsTrackSpeechRangeAndStayBounded() {
        assertEquals(0f, voiceLevelFromRms(0.0, 0f), 1e-4f)
        assertEquals(0.5f, voiceLevelFromRms(0.2, 0f), 1e-3f)
        assertEquals(1f, voiceLevelFromRms(0.5, 1f), 1e-4f)
        assertEquals(0.25f, voiceLevelFromRms(0.001, 0.5f), 1e-4f)
    }
}
