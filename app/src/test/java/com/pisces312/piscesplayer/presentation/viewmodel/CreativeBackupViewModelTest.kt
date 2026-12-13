package com.pisces312.piscesplayer.presentation.viewmodel

import android.net.Uri
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.backup.creative.CreativeBackupManager
import com.pisces312.piscesplayer.data.backup.creative.CreativeExportPlan
import com.pisces312.piscesplayer.data.backup.creative.CreativeKind
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CreativeBackupViewModelTest {
    @Test
    fun exportSelectionClosesDuringPickerAndOnlyReturnsIfPickerCancelled() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val manager = mockk<CreativeBackupManager>()
            val plan = CreativeExportPlan(emptyList(), emptyList(), canCompressStems = true)
            coEvery { manager.catalog() } returns plan
            every { manager.hasClassicalFavorites() } returns false
            val uri = mockk<Uri>()
            val selected = setOf(CreativeKind.STEMS)
            coEvery { manager.export(uri, plan, selected, true, any(), any()) } returns 1234L
            val viewModel = CreativeBackupViewModel(manager)

            viewModel.catalog()
            advanceUntilIdle()
            val export = assertIs<CreativeBackupPage.Export>(viewModel.page.value)
            assertTrue(export.compressStems)
            viewModel.awaitingSave(export, selected, compressStems = false)
            assertIs<CreativeBackupPage.AwaitingSave>(viewModel.page.value)
            viewModel.onSaveLocation(null)
            assertEquals(export.copy(selected = selected, compressStems = false), viewModel.page.value)

            viewModel.awaitingSave(export, selected, compressStems = true)
            viewModel.onSaveLocation(uri)
            assertIs<CreativeBackupPage.Busy>(viewModel.page.value)
            advanceUntilIdle()
            val done = assertIs<CreativeBackupPage.Done>(viewModel.page.value)
            assertEquals(R.string.creative_backup_exported, done.message)
            assertEquals(1234L, done.exportBytes)
            assertTrue(done.closeOnDismiss)
            viewModel.close()
            assertEquals(CreativeBackupPage.Closed, viewModel.page.value)
            viewModel.onSaveLocation(uri)
            coVerify(exactly = 1) { manager.export(uri, plan, selected, true, any(), any()) }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
