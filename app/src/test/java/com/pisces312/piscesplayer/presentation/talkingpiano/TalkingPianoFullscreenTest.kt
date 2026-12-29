package com.pisces312.piscesplayer.presentation.talkingpiano

import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TalkingPianoFullscreenTest {
    @Test
    fun exitRestoresTheEntryPolicyAndIsSafeToCallAgainOnDisposal() {
        var orientation = SCREEN_ORIENTATION_UNSPECIFIED
        val fullscreen = TalkingPianoFullscreen({ orientation }, { orientation = it })

        fullscreen.enter()
        fullscreen.enter()
        assertTrue(fullscreen.isActive)
        assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, orientation)

        fullscreen.exit()
        fullscreen.exit()
        assertFalse(fullscreen.isActive)
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, orientation)
    }

    @Test
    fun cleanupPreservesARequestAlreadyMadeByTheNextScreen() {
        var orientation = SCREEN_ORIENTATION_UNSPECIFIED
        val fullscreen = TalkingPianoFullscreen({ orientation }, { orientation = it })
        fullscreen.enter()

        orientation = SCREEN_ORIENTATION_PORTRAIT
        fullscreen.exit()

        assertFalse(fullscreen.isActive)
        assertEquals(SCREEN_ORIENTATION_PORTRAIT, orientation)
    }
}
