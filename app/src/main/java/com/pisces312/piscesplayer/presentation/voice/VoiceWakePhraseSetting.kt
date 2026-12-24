package com.pisces312.piscesplayer.presentation.voice

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.voice.VoiceWakePhrase
import com.pisces312.piscesplayer.presentation.screens.SettingsItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun VoiceWakePhraseSetting(phrase: String, onSave: (String) -> Unit, modifier: Modifier = Modifier) {
    var editing by rememberSaveable { mutableStateOf(false) }
    SettingsItem(
        title = stringResource(R.string.voice_wake_phrase_title),
        subtitle = phrase,
        leadingIcon = { Icon(Icons.Rounded.Mic, null, tint = MaterialTheme.colorScheme.secondary) },
        modifier = modifier,
        onClick = { editing = true },
    )
    if (!editing) return

    var draft by rememberSaveable { mutableStateOf(phrase) }
    val assets = LocalContext.current.assets
    val vocabulary by produceState<Set<String>?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            assets.open(VoiceWakePhrase.VOCABULARY_ASSET).bufferedReader().useLines(VoiceWakePhrase::vocabulary)
        }
    }
    val reading = remember(draft, vocabulary) { vocabulary?.let { VoiceWakePhrase.pronounce(draft, it) } }
    val invalid = vocabulary != null && draft.isNotBlank() && reading == null
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text(stringResource(R.string.voice_wake_phrase_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = invalid,
                    supportingText = {
                        Text(when {
                            invalid -> stringResource(R.string.voice_wake_phrase_invalid)
                            reading != null -> stringResource(R.string.voice_wake_phrase_pinyin, reading.pinyin)
                            else -> stringResource(R.string.voice_wake_phrase_help)
                        })
                    },
                )
                TextButton(onClick = { draft = VoiceWakePhrase.DEFAULT }, enabled = draft != VoiceWakePhrase.DEFAULT) {
                    Text(stringResource(R.string.voice_wake_phrase_reset))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(draft.trim())
                    editing = false
                },
                enabled = reading != null,
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = { editing = false }) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}
