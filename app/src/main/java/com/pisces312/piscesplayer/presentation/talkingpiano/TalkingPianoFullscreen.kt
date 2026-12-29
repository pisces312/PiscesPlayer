package com.pisces312.piscesplayer.presentation.talkingpiano

import android.content.pm.ActivityInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal class TalkingPianoFullscreen(
    private val readOrientation: () -> Int,
    private val requestOrientation: (Int) -> Unit,
) {
    private var previousOrientation by mutableStateOf<Int?>(null)
    val isActive: Boolean get() = previousOrientation != null

    fun enter() {
        if (isActive) return
        previousOrientation = readOrientation()
        requestOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
    }

    fun exit() {
        val previous = previousOrientation ?: return
        previousOrientation = null
        if (readOrientation() == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            requestOrientation(previous)
        }
    }
}
