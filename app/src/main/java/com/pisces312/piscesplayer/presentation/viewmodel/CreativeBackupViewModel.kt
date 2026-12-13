package com.pisces312.piscesplayer.presentation.viewmodel

import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.backup.creative.CreativeArchive
import com.pisces312.piscesplayer.data.backup.creative.CreativeBackupManager
import com.pisces312.piscesplayer.data.backup.creative.CreativeExportPlan
import com.pisces312.piscesplayer.data.backup.creative.CreativeKind
import com.pisces312.piscesplayer.data.backup.creative.CreativeManifest
import com.pisces312.piscesplayer.data.backup.creative.CreativeRestoreResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

internal sealed interface CreativeBackupPage {
    data object Closed : CreativeBackupPage
    data object Menu : CreativeBackupPage
    data class Export(val plan: CreativeExportPlan, val classical: Boolean) : CreativeBackupPage
    data class Preview(val uri: Uri, val manifest: CreativeManifest, val available: Long, val verified: Boolean = false) :
        CreativeBackupPage
    data class Busy(@StringRes val title: Int, val progress: Int? = null) : CreativeBackupPage
    data class Done(
        @StringRes val message: Int,
        val result: CreativeRestoreResult? = null,
        val retryPreview: Preview? = null,
        val exportIssues: Int = 0,
    ) : CreativeBackupPage
}

@HiltViewModel
internal class CreativeBackupViewModel @Inject constructor(private val manager: CreativeBackupManager) : ViewModel() {
    private val mutablePage = MutableStateFlow<CreativeBackupPage>(CreativeBackupPage.Closed)
    val page = mutablePage.asStateFlow()
    private var worker: Job? = null
    private var partial: CreativeRestoreResult? = null
    private var progress = -1

    fun open() {
        if (worker?.isActive != true) mutablePage.value = CreativeBackupPage.Menu
    }

    fun menu() {
        if (worker?.isActive != true) mutablePage.value = CreativeBackupPage.Menu
    }

    fun close() {
        if (worker?.isActive != true) mutablePage.value = CreativeBackupPage.Closed
    }

    fun cancel() {
        worker?.cancel()
    }

    fun catalog() = run(R.string.creative_backup_counting) {
        CreativeBackupPage.Export(manager.catalog(), manager.hasClassicalFavorites())
    }

    fun export(uri: Uri, plan: CreativeExportPlan, selected: Set<CreativeKind>) =
        run(R.string.backup_exporting, exporting = true) {
            manager.export(uri, plan, selected, ::updateProgress)
            CreativeBackupPage.Done(R.string.creative_backup_exported, exportIssues = plan.exportIssues(selected).size)
        }

    fun inspect(uri: Uri) = run(R.string.creative_backup_inspecting) {
        CreativeBackupPage.Preview(uri, manager.inspect(uri), manager.availableBytes())
    }

    fun verify(preview: CreativeBackupPage.Preview) = run(R.string.creative_backup_verifying, retry = preview) {
        manager.verify(preview.uri, preview.manifest, ::updateProgress)
        preview.copy(verified = true)
    }

    fun restore(preview: CreativeBackupPage.Preview) = run(R.string.backup_importing, retry = preview) {
        val result = manager.restore(preview.uri, preview.manifest, ::updateProgress, onApplying = {
            mutablePage.value = CreativeBackupPage.Busy(R.string.creative_backup_applying)
        }) { partial = it }
        CreativeBackupPage.Done(R.string.creative_backup_restored, result, preview)
    }

    fun reopen(preview: CreativeBackupPage.Preview) {
        mutablePage.value = preview.copy(available = manager.availableBytes(), verified = false)
    }

    private fun updateProgress(bytes: Long, total: Long) {
        val value = if (total > 0) (bytes * 100 / total).toInt() else 100
        if (value == progress) return
        progress = value
        val current = mutablePage.value as? CreativeBackupPage.Busy ?: return
        mutablePage.value = current.copy(progress = value)
    }

    private fun run(
        @StringRes title: Int,
        retry: CreativeBackupPage.Preview? = null,
        exporting: Boolean = false,
        transfer: suspend () -> CreativeBackupPage,
    ) {
        if (worker?.isActive == true) return
        progress = -1
        partial = null
        mutablePage.value = CreativeBackupPage.Busy(title)
        worker = viewModelScope.launch {
            try {
                mutablePage.value = transfer()
            } catch (cancelled: CancellationException) {
                mutablePage.value = CreativeBackupPage.Done(
                    if (exporting) R.string.creative_backup_export_cancelled else R.string.creative_backup_cancelled,
                    partial, retry,
                )
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Creative backup transfer failed")
                val message = when (error) {
                    is CreativeArchive.Invalid -> if (exporting) {
                        R.string.creative_backup_export_invalid
                    } else {
                        R.string.creative_backup_bad_file
                    }
                    is CreativeArchive.Changed -> R.string.creative_backup_changed
                    is CreativeArchive.Space -> R.string.creative_backup_low_space
                    else -> if (exporting) R.string.creative_backup_export_failed else R.string.creative_backup_read_failed
                }
                mutablePage.value = CreativeBackupPage.Done(message, partial, retry)
            }
        }
    }
}
