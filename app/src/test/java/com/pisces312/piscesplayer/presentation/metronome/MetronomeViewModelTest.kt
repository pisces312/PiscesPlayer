package com.pisces312.piscesplayer.presentation.metronome

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.pisces312.piscesplayer.MainCoroutineExtension
import com.pisces312.piscesplayer.data.metronome.MetronomeEngine
import com.pisces312.piscesplayer.data.metronome.MetronomePreferences
import com.pisces312.piscesplayer.data.service.MetronomeService
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(MainCoroutineExtension::class)
class MetronomeViewModelTest {
    private val context = mockk<Context>()
    private val phase = MutableStateFlow(MetronomeEngine.Phase.STOPPED)
    private val engine = mockk<MetronomeEngine>(relaxed = true) {
        every { phase } returns this@MetronomeViewModelTest.phase
    }
    private val preferences = mockk<MetronomePreferences>(relaxed = true) {
        every { lastBpm } returns flowOf(120)
    }

    @BeforeEach
    fun setUp() {
        mockkObject(MetronomeService.Companion)
        justRun { MetronomeService.start(context) }
    }

    @AfterEach
    fun tearDown() {
        unmockkObject(MetronomeService.Companion)
    }

    @Test
    fun `choosing a tempo while stopped sets the tempo and starts playback`() = runTest {
        val viewModel = MetronomeViewModel(context, engine, preferences)
        runCurrent()

        viewModel.playBpm(84)

        assertThat(viewModel.bpm.value).isEqualTo(84)
        verifyOrder {
            engine.setTempo(84, null)
            MetronomeService.start(context)
        }
    }

    @Test
    fun `choosing a tempo during playback changes the tempo in place`() = runTest {
        phase.value = MetronomeEngine.Phase.PLAYING
        val viewModel = MetronomeViewModel(context, engine, preferences)
        runCurrent()

        viewModel.playBpm(96)

        assertThat(viewModel.bpm.value).isEqualTo(96)
        verify { engine.setTempo(96, null) }
        verify(exactly = 0) {
            MetronomeService.start(context)
            engine.stop()
        }
    }
}
