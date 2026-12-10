package com.pisces312.piscesplayer.presentation.components.scoped

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatorMutex
import androidx.compose.runtime.BroadcastFrameClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SheetMotionControllerTest {
    @Test
    fun changingCollapsedAnchorDuringCollapseLetsThePlayerSettleAtTheNewAnchor() = runTest {
        val translationY = Animatable(0f)
        val fraction = Animatable(1f)
        val clock = BroadcastFrameClock()
        val controller = SheetMotionController(
            translationY,
            fraction,
            MutatorMutex(),
            tween(durationMillis = 320, easing = LinearEasing),
        )

        val collapse = launch(clock) {
            controller.animateTo(targetExpanded = false, canExpand = true, collapsedY = 600f)
        }
        runCurrent()
        clock.sendFrame(0L)
        runCurrent()
        clock.sendFrame(112_000_000L)
        runCurrent()
        assertThat(fraction.value).isGreaterThan(0f)
        assertThat(fraction.value).isLessThan(1f)

        val sync = launch { controller.syncToExpansion(800f) }
        runCurrent()
        clock.sendFrame(500_000_000L)
        collapse.join()
        sync.join()
        assertThat(fraction.value).isEqualTo(0f)
        assertThat(translationY.value).isEqualTo(800f)
    }
}
