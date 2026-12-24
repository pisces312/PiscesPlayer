package com.pisces312.piscesplayer.presentation.chords

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.chords.ChordAnalysisMethod
import com.pisces312.piscesplayer.data.chords.MedleyRange
import com.pisces312.piscesplayer.data.chords.SavedMedley
import com.pisces312.piscesplayer.data.model.Song
import kotlinx.coroutines.CancellationException
import timber.log.Timber

@Composable
internal fun MedleyMethodDialog(
    preferred: ChordAnalysisMethod?,
    onSelect: (ChordAnalysisMethod?) -> Unit,
    onDismiss: () -> Unit,
) {
    var method by rememberSaveable(preferred) { mutableStateOf(preferred) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.medley_chord_method)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.medley_chord_method_description))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (option in listOf(null) + ChordAnalysisMethod.entries) {
                        FilterChip(
                            selected = method == option,
                            onClick = { method = option },
                            label = { Text(stringResource(option?.title() ?: R.string.medley_chord_method_active)) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(method) }) { Text(stringResource(R.string.medley_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.stem_cancel)) } },
    )
}

@Composable
internal fun MedleySavedDialog(
    saved: List<SavedMedley>,
    onOpen: (SavedMedley) -> Unit,
    onNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.medley_saved_list)) },
        text = {
            if (saved.isEmpty()) Text(stringResource(R.string.medley_no_saved))
            else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(saved, key = SavedMedley::id) { project ->
                    Column(Modifier.fillMaxWidth().clickable { onOpen(project) }.padding(vertical = 12.dp)) {
                        Text(project.name, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.medley_clip_count, project.clips.size))
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = onNew) { Text(stringResource(R.string.medley_new)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun MedleyPreparingDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.medley_analyzing)) },
        text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun MedleySongPicker(load: suspend () -> List<Song>, onPick: (Song) -> Unit, onDismiss: () -> Unit) {
    var songs by remember { mutableStateOf<List<Song>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) {
        try {
            songs = load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "Could not load songs for medley")
            failed = true
        }
    }
    val filtered = remember(songs, query) {
        songs?.filter { it.title.contains(query.trim(), ignoreCase = true) || it.artist.contains(query.trim(), ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.medley_add_song)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text(stringResource(R.string.medley_search_songs)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    failed -> Text(stringResource(R.string.medley_load_songs_failed))
                    filtered == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    filtered.isEmpty() -> Text(stringResource(R.string.medley_no_songs))
                    else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(filtered, key = Song::contentUriString) { song ->
                            Column(Modifier.fillMaxWidth().clickable { onPick(song) }.padding(vertical = 10.dp)) {
                                Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun MedleyClipEditorDialog(
    editor: MedleyEditor,
    playing: Boolean,
    onPreview: (MedleyRange) -> Unit,
    onSelectionChanged: () -> Unit,
    onApply: (MedleyRange) -> Unit,
    onDismiss: () -> Unit,
) {
    var start by rememberSaveable(editor.song.contentUriString, editor.selection) {
        mutableStateOf(medleySeconds(editor.selection.startMs))
    }
    var end by rememberSaveable(editor.song.contentUriString, editor.selection) {
        mutableStateOf(medleySeconds(editor.selection.endMs))
    }
    val startMs = medleyTimeInput(start, editor.durationMs)
    val endMs = medleyTimeInput(end, editor.durationMs)
    val range = if (startMs != null && endMs != null && endMs - startMs >= minOf(250L, editor.durationMs)) {
        MedleyRange(startMs, endMs)
    } else null
    val sliderRange = range ?: editor.selection
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(editor.song.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (editor.loops.isEmpty()) Text(stringResource(R.string.medley_no_loop))
                else {
                    Text(stringResource(R.string.medley_choose_loop), style = MaterialTheme.typography.titleSmall)
                    editor.loops.forEach { loop ->
                        val selected = range == loop.range
                        TextButton(onClick = {
                            onSelectionChanged()
                            start = medleySeconds(loop.range.startMs)
                            end = medleySeconds(loop.range.endMs)
                        }) {
                            val label = if (selected) R.string.medley_loop_selected else R.string.medley_loop_option
                            Text(stringResource(label, medleyRangeLabel(loop.range), loop.occurrences))
                        }
                    }
                }
                HorizontalDivider()
                RangeSlider(
                    value = sliderRange.startMs.toFloat()..sliderRange.endMs.toFloat(),
                    onValueChange = { value ->
                        onSelectionChanged()
                        val minimum = minOf(250L, editor.durationMs)
                        val finish = value.endInclusive.toLong().coerceIn(minimum, editor.durationMs)
                        start = medleySeconds(value.start.toLong().coerceIn(0, finish - minimum))
                        end = medleySeconds(finish)
                    },
                    valueRange = 0f..editor.durationMs.toFloat(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = start, onValueChange = { start = it.take(14); onSelectionChanged() },
                        label = { Text(stringResource(R.string.medley_start_seconds)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true, modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = end, onValueChange = { end = it.take(14); onSelectionChanged() },
                        label = { Text(stringResource(R.string.medley_end_seconds)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true, modifier = Modifier.weight(1f),
                    )
                }
                if (range == null) Text(stringResource(R.string.medley_invalid_range), color = MaterialTheme.colorScheme.error)
                TextButton(enabled = range != null, onClick = { range?.let(onPreview) }) {
                    Text(stringResource(if (playing) R.string.medley_stop else R.string.medley_preview_clip))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = range != null, onClick = { range?.let(onApply) }) {
                Text(stringResource(R.string.medley_use_clip))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun medleyTimeInput(text: String, maximum: Long): Long? {
    val seconds = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
    val milliseconds = seconds * 1_000
    if (!milliseconds.isFinite() || milliseconds !in 0.0..(maximum + 0.001)) return null
    return kotlin.math.round(milliseconds).toLong()
}

@Composable
internal fun MedleyNameDialog(
    initial: String,
    saving: Boolean,
    failed: Boolean,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable(initial) { mutableStateOf(initial.take(100)) }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.medley_save_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(100) }, singleLine = true,
                    enabled = !saving, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.medley_name)) },
                )
                if (failed) Text(stringResource(R.string.medley_save_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && name.isNotBlank(), onClick = { onSave(name) }) {
                Text(stringResource(R.string.chord_progression_save))
            }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
