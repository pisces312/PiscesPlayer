package com.pisces312.piscesplayer.presentation.voice

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.presentation.screens.SettingsItem

private val commandGroups = listOf(
    R.string.voice_cmd_group_next_phrases to R.string.voice_cmd_group_next_desc,
    R.string.voice_cmd_group_previous_phrases to R.string.voice_cmd_group_previous_desc,
    R.string.voice_cmd_group_pause_phrases to R.string.voice_cmd_group_pause_desc,
    R.string.voice_cmd_group_stop_phrases to R.string.voice_cmd_group_stop_desc,
    R.string.voice_cmd_group_restart_phrases to R.string.voice_cmd_group_restart_desc,
    R.string.voice_cmd_group_shuffle_phrases to R.string.voice_cmd_group_shuffle_desc,
    R.string.voice_cmd_group_play_phrases to R.string.voice_cmd_group_play_desc,
)

@Composable
internal fun VoiceCommandsSetting(modifier: Modifier = Modifier) {
    var showDetails by rememberSaveable { mutableStateOf(false) }
    SettingsItem(
        title = stringResource(R.string.voice_commands_title),
        subtitle = stringResource(R.string.voice_commands_summary),
        leadingIcon = {
            Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null, tint = MaterialTheme.colorScheme.secondary)
        },
        modifier = modifier,
        onClick = { showDetails = true },
    )
    if (!showDetails) return

    AlertDialog(
        onDismissRequest = { showDetails = false },
        title = { Text(stringResource(R.string.voice_commands_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                commandGroups.forEach { (phrasesRes, descRes) ->
                    CommandGroupRow(phrasesRes, descRes)
                }
                Text(
                    text = stringResource(R.string.voice_commands_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { showDetails = false }) {
                Text(stringResource(android.R.string.ok))
            }
        },
    )
}

@Composable
private fun CommandGroupRow(@StringRes phrasesRes: Int, @StringRes descRes: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(phrasesRes),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = stringResource(descRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
