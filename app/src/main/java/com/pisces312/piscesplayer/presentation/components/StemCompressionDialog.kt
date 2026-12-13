package com.pisces312.piscesplayer.presentation.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.stems.StemSeparation

@Composable
internal fun StemCompressionDialog(separation: StemSeparation, onDismiss: () -> Unit) {
    var started by rememberSaveable { mutableStateOf(false) }
    var failedToStart by rememberSaveable { mutableStateOf(false) }
    val status by separation.compressionState.collectAsStateWithLifecycle()
    val progress = status?.takeIf { started || it.running }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stem_compress_existing)) },
        text = {
            when {
                progress != null -> Text(stringResource(
                    R.string.stem_compress_result, progress.compressed, progress.total, progress.skipped, progress.failed,
                ))
                failedToStart -> Text(stringResource(R.string.stem_compress_unavailable))
                else -> Text(stringResource(R.string.stem_compress_existing_confirm))
            }
        },
        dismissButton = {
            if (progress?.running == true) {
                TextButton(onClick = separation::cancelCompression) { Text(stringResource(android.R.string.cancel)) }
            } else if (progress == null) {
                TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
            }
        },
        confirmButton = {
            if (progress == null) {
                TextButton(onClick = {
                    started = separation.compressSavedTracks()
                    failedToStart = !started
                }) { Text(stringResource(R.string.stem_compress_start)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
            }
        },
    )
}
