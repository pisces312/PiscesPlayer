package com.pisces312.piscesplayer.presentation.viewmodel

import android.net.Uri
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.backup.creative.CreativeBackupManager
import com.pisces312.piscesplayer.data.backup.creative.CreativeExportPlan
import com.pisces312.piscesplayer.data.backup.creative.CreativeIssue
import com.pisces312.piscesplayer.data.backup.creative.CreativeIssueType
import com.pisces312.piscesplayer.data.backup.creative.CreativeKind
import com.pisces312.piscesplayer.data.backup.creative.CreativeManifest
import com.pisces312.piscesplayer.data.backup.creative.CreativeRestoreResult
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
    fun restoreShowsResultsAndOffersPreviewOnlyForUnresolvedItems() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val manager = mockk<CreativeBackupManager>()
            val uri = mockk<Uri>()
            val manifest = CreativeManifest(emptyList())
            val preview = CreativeBackupPage.Preview(uri, manifest, manifest.stagingBytes)
            coEvery { manager.inspect(uri) } returns manifest
            every { manager.availableBytes() } returns preview.available
            val complete = CreativeRestoreResult(restored = 3, present = 2)
            val partial = complete.copy(issues = listOf(CreativeIssue(CreativeIssueType.UNMATCHED, CreativeKind.STEMS, "Song")))
            coEvery { manager.restore(uri, manifest, any(), any(), any()) } returnsMany listOf(complete, partial)
            val viewModel = CreativeBackupViewModel(manager)

            viewModel.inspect(uri)
            advanceUntilIdle()
            assertEquals(preview, viewModel.page.value)
            viewModel.restore(preview)
            assertIs<CreativeBackupPage.Busy>(viewModel.page.value)
            advanceUntilIdle()
            assertEquals(CreativeBackupPage.Done(R.string.creative_backup_restored, complete, closeOnDismiss = true), viewModel.page.value)
            viewModel.close()
            assertEquals(CreativeBackupPage.Closed, viewModel.page.value)

            viewModel.inspect(uri)
            advanceUntilIdle()
            viewModel.restore(preview)
            advanceUntilIdle()
            assertEquals(CreativeBackupPage.Done(R.string.creative_backup_restored, partial, preview, closeOnDismiss = true), viewModel.page.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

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
