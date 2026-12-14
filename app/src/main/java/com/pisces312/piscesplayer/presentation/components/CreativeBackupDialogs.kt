package com.pisces312.piscesplayer.presentation.components

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.backup.creative.CreativeIssue
import com.pisces312.piscesplayer.data.backup.creative.CreativeIssueType
import com.pisces312.piscesplayer.data.backup.creative.CreativeKind
import com.pisces312.piscesplayer.data.backup.creative.CreativeManifest
import com.pisces312.piscesplayer.presentation.viewmodel.CreativeBackupPage
import com.pisces312.piscesplayer.presentation.viewmodel.CreativeBackupViewModel

@Composable
internal fun CreativeBackupDialogs(viewModel: CreativeBackupViewModel) {
    val page by viewModel.page.collectAsStateWithLifecycle()
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.inspect(uri)
    }
    val create = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
        viewModel::onSaveLocation,
    )

    val current = page
    when (current) {
        CreativeBackupPage.Closed, is CreativeBackupPage.AwaitingSave -> Unit
        CreativeBackupPage.Menu -> AlertDialog(
            onDismissRequest = viewModel::close,
            title = { Text(stringResource(R.string.creative_backup_title)) },
            text = { Text(stringResource(R.string.creative_backup_description)) },
            dismissButton = { TextButton(onClick = { open.launch(arrayOf("*/*")) }) {
                Text(stringResource(R.string.creative_backup_open))
            } },
            confirmButton = { TextButton(onClick = viewModel::catalog) {
                Text(stringResource(R.string.creative_backup_create))
            } },
        )
        is CreativeBackupPage.Export -> CreativeExportDialog(current, viewModel::menu) { selected, compressStems ->
            viewModel.awaitingSave(current, selected, compressStems)
            create.launch("piscesplayer-creations-${System.currentTimeMillis()}.pxpc")
        }
        is CreativeBackupPage.Preview -> CreativePreviewDialog(
            current.manifest,
            current.available,
            current.verified,
            onClose = viewModel::menu,
            onVerify = { viewModel.verify(current) },
            onRestore = { viewModel.restore(current) },
        )
        is CreativeBackupPage.Busy -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(current.title)) },
            text = {
                if (current.progress == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { current.progress / 100f }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = viewModel::cancel) { Text(stringResource(android.R.string.cancel)) } },
        )
        is CreativeBackupPage.Done -> AlertDialog(
            onDismissRequest = { if (current.closeOnDismiss) viewModel.close() else viewModel.menu() },
            title = {
                Text(stringResource(if (current.result != null) R.string.creative_backup_import_result else R.string.creative_backup_title))
            },
            text = {
                CreativeDialogContent {
                    Text(stringResource(current.message))
                    current.exportBytes?.let {
                        Text(stringResource(R.string.creative_backup_saved_size, Formatter.formatFileSize(LocalContext.current, it)))
                    }
                    if (current.exportIssues > 0) {
                        Text(stringResource(R.string.creative_backup_export_issues, current.exportIssues))
                    }
                    current.result?.let { result ->
                        Text(stringResource(R.string.creative_backup_result, result.restored, result.present, result.issues.size))
                        if (result.issues.isNotEmpty()) Text(stringResource(R.string.creative_backup_retry_hint))
                        CreativeIssues(result.issues)
                    }
                }
            },
            dismissButton = {
                current.retryPreview?.let { preview ->
                    TextButton(onClick = { viewModel.reopen(preview) }) {
                        Text(stringResource(R.string.creative_backup_preview_title))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { if (current.closeOnDismiss) viewModel.close() else viewModel.menu() }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        )
    }
}

@Composable
private fun CreativeExportDialog(
    page: CreativeBackupPage.Export,
    onClose: () -> Unit,
    onSave: (Set<CreativeKind>, Boolean) -> Unit,
) {
    val plan = page.plan
    val manifest = plan.manifest()
    val counts = manifest.counts()
    val kinds = CreativeKind.entries.filter { it in counts || it == CreativeKind.CLASSICAL && page.classical }
    var choices by rememberSaveable { mutableStateOf((page.selected ?: kinds).map { it.name }.toTypedArray()) }
    var compressStems by rememberSaveable { mutableStateOf(page.compressStems) }
    val selection = choices.map(CreativeKind::valueOf).toSet()
    val hasWavStems = plan.wavStemCount(selection) > 0
    val compressSelected = hasWavStems && compressStems
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.creative_backup_create_title)) },
        text = {
            CreativeDialogContent {
                if (kinds.isEmpty()) Text(stringResource(R.string.creative_backup_empty))
                for (kind in kinds) {
                    val checked = kind in selection
                    Row(
                        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                            choices = (if (it) selection + kind else selection - kind).map { item -> item.name }.toTypedArray()
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(checked, onCheckedChange = null)
                        Text(stringResource(R.string.creative_backup_kind_count, stringResource(kind.label), counts[kind] ?: 1))
                    }
                }
                if (hasWavStems && plan.canCompressStems) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(compressStems, role = Role.Checkbox) {
                            compressStems = it
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(compressStems, onCheckedChange = null)
                        Column {
                            Text(stringResource(R.string.creative_backup_compress_stems))
                            Text(stringResource(R.string.creative_backup_compress_stems_hint),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (kinds.isNotEmpty()) Text(stringResource(R.string.creative_backup_export_size,
                    Formatter.formatFileSize(context, plan.estimatedBytes(selection, compressSelected))))
                CreativeIssues(manifest.exportIssues)
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(android.R.string.cancel)) } },
        confirmButton = {
            TextButton(enabled = selection.isNotEmpty(), onClick = { onSave(selection, compressStems) }) {
                Text(stringResource(R.string.creative_backup_save))
            }
        },
    )
}

@Composable
private fun CreativePreviewDialog(
    manifest: CreativeManifest,
    available: Long,
    verified: Boolean,
    onClose: () -> Unit,
    onVerify: () -> Unit,
    onRestore: () -> Unit,
) {
    val context = LocalContext.current
    val fits = manifest.stagingBytes <= available
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.creative_backup_preview_title)) },
        text = {
            CreativeDialogContent {
                for ((kind, count) in manifest.counts()) {
                    Text(stringResource(R.string.creative_backup_kind_count, stringResource(kind.label), count))
                }
                Text(stringResource(R.string.creative_backup_preview_size, Formatter.formatFileSize(context, manifest.stagingBytes),
                    Formatter.formatFileSize(context, available)))
                Text(stringResource(R.string.creative_backup_restore_hint))
                if (!fits) Text(stringResource(R.string.creative_backup_low_space), color = MaterialTheme.colorScheme.error)
                if (verified) Text(stringResource(R.string.creative_backup_verified), color = MaterialTheme.colorScheme.primary)
                CreativeIssues(manifest.exportIssues)
                val lackingIdentity = manifest.items.count {
                    it.kind != CreativeKind.CLASSICAL && it.kind != CreativeKind.KARAOKE && it.song?.fingerprint.isNullOrBlank()
                }
                if (lackingIdentity > 0) Text(stringResource(R.string.creative_backup_without_identity, lackingIdentity))
            }
        },
        dismissButton = { TextButton(onClick = onVerify) { Text(stringResource(R.string.creative_backup_verify)) } },
        confirmButton = {
            TextButton(enabled = fits && manifest.items.isNotEmpty(), onClick = onRestore) {
                Text(stringResource(R.string.creative_backup_apply))
            }
        },
    )
}

@Composable
private fun CreativeDialogContent(content: @Composable () -> Unit) {
    Column(
        Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun CreativeIssues(issues: List<CreativeIssue>) {
    for (issue in issues) {
        val message = when (issue.type) {
            CreativeIssueType.INCOMPLETE -> R.string.creative_backup_issue_incomplete
            CreativeIssueType.UNMATCHED -> R.string.creative_backup_issue_unmatched
            CreativeIssueType.CONFLICT -> R.string.creative_backup_issue_conflict
            CreativeIssueType.INVALID -> R.string.creative_backup_issue_invalid
            CreativeIssueType.FAILED -> R.string.creative_backup_issue_failed
        }
        val label = stringResource(issue.kind.label).let { if (issue.label.isBlank()) it else "$it · ${issue.label}" }
        Text(stringResource(message, label), style = MaterialTheme.typography.bodySmall)
    }
}

private fun CreativeManifest.counts(): Map<CreativeKind, Int> =
    items.groupingBy { it.kind }.fold(0) { count, item -> count + item.count }

private val CreativeKind.label: Int
    get() = when (this) {
        CreativeKind.STEMS -> R.string.creative_backup_stems
        CreativeKind.LEGACY_STEMS -> R.string.creative_backup_legacy_stems
        CreativeKind.MELODY -> R.string.creative_backup_melody
        CreativeKind.ORIGINAL_SCORE -> R.string.creative_backup_original
        CreativeKind.CHORDS -> R.string.creative_backup_chords
        CreativeKind.RHYTHM -> R.string.creative_backup_rhythm
        CreativeKind.KARAOKE -> R.string.creative_backup_karaoke
        CreativeKind.CLASSICAL -> R.string.creative_backup_classical
    }
