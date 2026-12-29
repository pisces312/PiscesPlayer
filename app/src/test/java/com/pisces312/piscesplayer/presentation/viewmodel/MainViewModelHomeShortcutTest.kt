package com.pisces312.piscesplayer.presentation.viewmodel

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.pisces312.piscesplayer.MainCoroutineExtension
import com.pisces312.piscesplayer.data.home.HomeCardType
import com.pisces312.piscesplayer.data.preferences.UserPreferencesRepository
import com.pisces312.piscesplayer.data.repository.MusicRepository
import com.pisces312.piscesplayer.data.worker.SyncManager
import com.pisces312.piscesplayer.data.worker.SyncProgress
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(MainCoroutineExtension::class)
class MainViewModelHomeShortcutTest {
    @Test
    fun restoredRequestSurvivesUntilTheLatestRequestIsConfirmed() {
        val state = SavedStateHandle()
        val original = viewModel(state)
        original.openHomeCardShortcut("SETTINGS", null)
        val old = checkNotNull(original.pendingHomeCardShortcut.value)
        val restored = viewModel(SavedStateHandle(state.keys().associateWith { state.get<Any?>(it) }))
        assertThat(restored.pendingHomeCardShortcut.value).isEqualTo(old)

        restored.openHomeCardShortcut("STREAMING", null)
        restored.openHomeCardShortcut("PLAYLIST", "")
        restored.confirmHomeCardShortcut(old.requestId)
        val latest = checkNotNull(restored.pendingHomeCardShortcut.value)
        assertThat(latest.requestId).isNotEqualTo(old.requestId)
        assertThat(latest.type).isEqualTo(HomeCardType.STREAMING)

        restored.confirmHomeCardShortcut(latest.requestId)
        assertThat(restored.pendingHomeCardShortcut.value).isNull()
    }

    private fun viewModel(state: SavedStateHandle): MainViewModel = MainViewModel(
        syncManager = mockk<SyncManager> {
            every { isSyncing } returns flowOf(false)
            every { syncProgress } returns flowOf(SyncProgress())
            every { syncFailed } returns emptyFlow()
        },
        musicRepository = mockk<MusicRepository> {
            every { getAudioFiles() } returns flowOf(emptyList())
        },
        userPreferencesRepository = mockk<UserPreferencesRepository> {
            every { initialSetupDoneFlow } returns flowOf(false)
            every { lastSyncTimestampFlow } returns flowOf(0L)
        },
        savedStateHandle = state,
    )
}
