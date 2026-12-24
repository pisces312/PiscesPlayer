package com.pisces312.piscesplayer.presentation.chords

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.chords.ChordAnalysisMethod
import com.pisces312.piscesplayer.data.chords.ChordLibraryAnalysis
import com.pisces312.piscesplayer.data.chords.ChordLibraryPhase

@Composable
internal fun ChordLibraryAnalysisDialog(analysis: ChordLibraryAnalysis, onDismiss: () -> Unit) {
    val state by analysis.state.collectAsStateWithLifecycle()
    val phase = state.phase
    val progress = state.progress
    var method by rememberSaveable(state.method) { mutableStateOf(state.method) }
    val busy = phase == ChordLibraryPhase.CHECKING || phase == ChordLibraryPhase.DOWNLOADING ||
        phase == ChordLibraryPhase.ANALYZING
    val needsDownload = !busy && analysis.needsModelDownload(method)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chord_library_analyze)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val status = when (phase) {
                    ChordLibraryPhase.IDLE -> R.string.chord_library_intro
                    ChordLibraryPhase.CHECKING -> R.string.chord_library_checking
                    ChordLibraryPhase.DOWNLOADING -> R.string.chord_analysis_model_downloading
                    ChordLibraryPhase.ANALYZING -> R.string.chord_library_running
                    ChordLibraryPhase.PAUSED -> R.string.chord_library_paused
                    ChordLibraryPhase.COMPLETE -> R.string.chord_library_finished
                    ChordLibraryPhase.FAILED -> R.string.chord_library_check_failed
                    ChordLibraryPhase.MODEL_FAILED -> R.string.chord_library_model_failed
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (option in ChordAnalysisMethod.entries) {
                        FilterChip(
                            selected = method == option,
                            onClick = { method = option },
                            enabled = !busy,
                            label = { Text(stringResource(option.title())) },
                        )
                    }
                }
                if (method == state.method) Text(stringResource(status))
                if (needsDownload) Text(stringResource(R.string.chord_analysis_model_download))
                if (phase == ChordLibraryPhase.DOWNLOADING) {
                    LinearProgressIndicator(progress = { state.modelDownload ?: 0f }, modifier = Modifier.fillMaxWidth())
                } else if (phase == ChordLibraryPhase.CHECKING) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (method == state.method && progress != null && progress.total > 0) {
                    Text(stringResource(R.string.chord_library_counts, progress.checked, progress.total, progress.ready))
                    if (phase == ChordLibraryPhase.ANALYZING || phase == ChordLibraryPhase.PAUSED) {
                        LinearProgressIndicator(
                            progress = { progress.checked.toFloat() / progress.total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (progress.failed > 0) Text(stringResource(R.string.chord_library_failed_count, progress.failed))
                    if (progress.removed > 0) Text(stringResource(R.string.chord_library_removed_count, progress.removed))
                } else if (method == state.method && phase == ChordLibraryPhase.COMPLETE && progress?.total == 0) {
                    Text(stringResource(R.string.chord_library_empty))
                }
                state.currentTitle?.takeIf(String::isNotBlank)?.let { title ->
                    Text(
                        title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Row {
                val resumeAction = when {
                    busy -> null
                    needsDownload -> R.string.chord_analysis_model_and_start
                    method != state.method -> R.string.chord_library_start
                    else -> when (phase) {
                        ChordLibraryPhase.IDLE -> R.string.chord_library_start
                        ChordLibraryPhase.PAUSED -> R.string.chord_library_resume
                        ChordLibraryPhase.COMPLETE -> R.string.chord_library_check_updates
                        ChordLibraryPhase.FAILED, ChordLibraryPhase.MODEL_FAILED -> R.string.chord_progression_retry
                    }
                }
                if (busy || (method == state.method && !needsDownload &&
                    (phase == ChordLibraryPhase.COMPLETE || phase == ChordLibraryPhase.FAILED))
                ) {
                    TextButton(onClick = analysis::pause) { Text(stringResource(R.string.chord_progression_pause)) }
                }
                if (resumeAction != null) {
                    TextButton(onClick = { analysis.startOrRefresh(method) }) { Text(stringResource(resumeAction)) }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cd_close)) }
        },
    )
}
