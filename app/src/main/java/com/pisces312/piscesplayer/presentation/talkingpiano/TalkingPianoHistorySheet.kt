package com.pisces312.piscesplayer.presentation.talkingpiano

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoResult
import com.pisces312.piscesplayer.presentation.components.rememberModalSheetState
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TalkingPianoHistorySheet(session: TalkingPianoSession, onDismiss: () -> Unit) {
    val history = session.history
    var deleting by remember { mutableStateOf<TalkingPianoResult?>(null) }
    val enabled = session.phase == TalkingPianoPhase.READY
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxHeight(0.75f)) {
            Text(
                stringResource(R.string.talking_piano_history),
                Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                style = MaterialTheme.typography.titleLarge,
            )
            when {
                history == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                history.isEmpty() -> Text(
                    stringResource(R.string.talking_piano_history_empty),
                    Modifier.padding(horizontal = 20.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyColumn(Modifier.weight(1f)) {
                    items(history, key = TalkingPianoResult::id) { result ->
                        ListItem(
                            supportingContent = {
                                Text(stringResource(
                                    R.string.talking_piano_history_details,
                                    dateFormat.format(Date(result.createdAt)),
                                    result.durationMs / 1_000f,
                                ))
                            },
                            trailingContent = {
                                IconButton(onClick = { deleting = result }, enabled = enabled) {
                                    Icon(Icons.Rounded.DeleteOutline, stringResource(R.string.talking_piano_history_delete))
                                }
                            },
                            modifier = Modifier.clickable(enabled = enabled) {
                                session.openResult(result)
                                onDismiss()
                            },
                        ) {
                            Text(
                                result.source.name ?: stringResource(R.string.talking_piano_history_recording),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
    deleting?.let { result ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.talking_piano_history_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    session.deleteResult(result)
                    deleting = null
                }) { Text(stringResource(R.string.talking_piano_history_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.talking_piano_cancel)) }
            },
        )
    }
}
