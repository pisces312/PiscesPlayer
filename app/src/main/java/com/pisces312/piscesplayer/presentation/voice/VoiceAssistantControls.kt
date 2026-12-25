package com.pisces312.piscesplayer.presentation.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R

@Composable
internal fun VoiceAssistantButton(assistant: VoiceAssistantController) {
    val state by assistant.state.collectAsStateWithLifecycle()
    val active = state.status == VoiceStatus.STANDBY || state.status == VoiceStatus.COMMAND
    val description = when (state.status) {
        VoiceStatus.OFF -> stringResource(R.string.voice_enable)
        VoiceStatus.PREPARING -> stringResource(R.string.voice_preparing)
        VoiceStatus.STANDBY -> stringResource(R.string.voice_standby, state.wakePhrase)
        VoiceStatus.COMMAND -> stringResource(R.string.voice_say_command)
        VoiceStatus.UNAVAILABLE -> stringResource(R.string.voice_unavailable)
    }
    FilledIconButton(
        onClick = assistant::toggle,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Icon(if (active) Icons.Rounded.Mic else Icons.Rounded.MicOff, contentDescription = description)
    }
}

@Composable
internal fun VoiceDownloadDialog(assistant: VoiceAssistantController) {
    val state by assistant.state.collectAsStateWithLifecycle()
    val download = state.download ?: return
    AlertDialog(
        onDismissRequest = assistant::cancelDownload,
        title = { Text(stringResource(R.string.voice_assistant_title)) },
        text = {
            when (download) {
                VoiceDownloadStatus.OFFER -> Text(stringResource(R.string.voice_download_explanation))
                VoiceDownloadStatus.FAILED -> Text(stringResource(R.string.voice_download_failed))
                VoiceDownloadStatus.DOWNLOADING -> if (state.progress < 1f) {
                    LinearProgressIndicator(progress = { state.progress })
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
        },
        confirmButton = {
            if (download != VoiceDownloadStatus.DOWNLOADING) {
                TextButton(onClick = assistant::download) {
                    Text(stringResource(if (download == VoiceDownloadStatus.OFFER) R.string.voice_download_action else R.string.voice_download_retry))
                }
            }
        },
        dismissButton = { TextButton(onClick = assistant::cancelDownload) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** Shown after enabling from the home button once the mic is actually in standby; confirm dismisses. */
@Composable
internal fun VoiceCommandsGuideDialog(assistant: VoiceAssistantController) {
    val state by assistant.state.collectAsStateWithLifecycle()
    if (!state.showCommandsGuide) return
    val windowSeconds = (state.commandWindowMs / 1000L).coerceAtLeast(1L).toInt()
    AlertDialog(
        onDismissRequest = assistant::dismissCommandsGuide,
        title = { Text(stringResource(R.string.voice_guide_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.voice_guide_intro, state.wakePhrase, windowSeconds),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                VoiceCommandGroupsContent(
                    windowSeconds = windowSeconds,
                    showUsageNote = false,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = assistant::dismissCommandsGuide) {
                Text(stringResource(R.string.voice_guide_confirm))
            }
        },
    )
}

@Composable
internal fun VoiceModelDeleteButton(assistant: VoiceAssistantController) {
    val state by assistant.state.collectAsStateWithLifecycle()
    if (state.installed) {
        TextButton(onClick = assistant::deleteModel) { Text(stringResource(R.string.voice_delete_model)) }
    }
}
