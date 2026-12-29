package com.pisces312.piscesplayer.presentation.talkingpiano

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PianoViewportTest {
    @Test
    fun pinchKeepsTheSameKeyUnderTheCentroidAndPanningClampsToTheKeyboard() {
        val viewport = PianoViewport()
        viewport.transform(centroid = 0.6f, pan = 0f, scale = 2f, whiteCount = 35)
        assertEquals(21f, viewport.firstWhiteKey + 0.6f * 35f / viewport.zoom, 0.001f)

        viewport.transform(centroid = 0.5f, pan = -1f, scale = 1f, whiteCount = 35)
        assertEquals(17.5f, viewport.firstWhiteKey, 0.001f)
        viewport.reset()
        assertEquals(0f, viewport.firstWhiteKey)
        assertEquals(1f, viewport.zoom)
    }
}
