package com.pisces312.piscesplayer.presentation.chords

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.chords.ChordLibraryAnalysis
import com.pisces312.piscesplayer.data.chords.ChordLibraryPhase

@Composable
internal fun ChordLibraryAnalysisDialog(analysis: ChordLibraryAnalysis, onDismiss: () -> Unit) {
    val state by analysis.state.collectAsStateWithLifecycle()
    val phase = state.phase
    val progress = state.progress
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chord_library_analyze)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val status = when (phase) {
                    ChordLibraryPhase.IDLE -> R.string.chord_library_intro
                    ChordLibraryPhase.CHECKING -> R.string.chord_library_checking
                    ChordLibraryPhase.ANALYZING -> R.string.chord_library_running
                    ChordLibraryPhase.PAUSED -> R.string.chord_library_paused
                    ChordLibraryPhase.COMPLETE -> R.string.chord_library_finished
                    ChordLibraryPhase.FAILED -> R.string.chord_library_check_failed
                }
                Text(stringResource(status))
                if (phase == ChordLibraryPhase.CHECKING) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (progress != null && progress.total > 0) {
                    Text(stringResource(R.string.chord_library_counts, progress.checked, progress.total, progress.ready))
                    if (phase == ChordLibraryPhase.ANALYZING || phase == ChordLibraryPhase.PAUSED) {
                        LinearProgressIndicator(
                            progress = { progress.checked.toFloat() / progress.total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (progress.failed > 0) Text(stringResource(R.string.chord_library_failed_count, progress.failed))
                    if (progress.removed > 0) Text(stringResource(R.string.chord_library_removed_count, progress.removed))
                } else if (phase == ChordLibraryPhase.COMPLETE && progress?.total == 0) {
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
                val resumeAction = when (phase) {
                    ChordLibraryPhase.IDLE -> R.string.chord_library_start
                    ChordLibraryPhase.PAUSED -> R.string.chord_library_resume
                    ChordLibraryPhase.COMPLETE -> R.string.chord_library_check_updates
                    ChordLibraryPhase.FAILED -> R.string.chord_progression_retry
                    else -> null
                }
                if (phase == ChordLibraryPhase.CHECKING || phase == ChordLibraryPhase.ANALYZING ||
                    phase == ChordLibraryPhase.COMPLETE || phase == ChordLibraryPhase.FAILED
                ) {
                    TextButton(onClick = analysis::pause) { Text(stringResource(R.string.chord_progression_pause)) }
                }
                if (resumeAction != null) {
                    TextButton(onClick = analysis::startOrRefresh) { Text(stringResource(resumeAction)) }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cd_close)) }
        },
    )
}
