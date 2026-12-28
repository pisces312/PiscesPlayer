package com.pisces312.piscesplayer.presentation.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.lyrics.LyricDraftLine
import com.pisces312.piscesplayer.data.lyrics.LyricReviewDraft
import com.pisces312.piscesplayer.data.lyrics.LyricReviewRow
import com.pisces312.piscesplayer.data.lyrics.LyricReviewStage
import com.pisces312.piscesplayer.data.lyrics.compareLyricLines
import com.pisces312.piscesplayer.data.model.Lyrics
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LyricReviewDialog(
    playerViewModel: PlayerViewModel,
    song: Song,
    lyrics: Lyrics?,
    offsetMs: Int,
    onSeekTo: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val review = playerViewModel.lyricReview
    val work by review.work.collectAsStateWithLifecycle()
    val songWork = work?.takeIf { it.id == song.id }
    val running = songWork?.running == true
    val anotherSong = work?.let { it.running && it.id != song.id } == true
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<LyricReviewDraft?>(null) }
    var rows by remember { mutableStateOf<List<LyricReviewRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var language by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Int?>(null) }
    val currentDraft = draft
    val selected = remember(rows) { rows.mapNotNull(LyricReviewRow::selected) }
    val needsModel = review.needsModel()
    fun startRecognition(folder: Uri? = null) {
        error = if (review.start(song, lyrics, offsetMs, language, folder)) null else R.string.lyric_review_busy
    }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) startRecognition(folder)
    }

    LaunchedEffect(song.id, running, songWork?.stage == LyricReviewStage.READY) {
        if (running) return@LaunchedEffect
        loading = true
        try {
            val loaded = review.load(song)
            rows = if (loaded == null) emptyList() else withContext(Dispatchers.Default) {
                compareLyricLines(loaded.original, loaded.generated)
            }
            draft = loaded
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = R.string.lyric_review_failed
        } finally {
            loading = false
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.fillMaxHeight(0.9f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (lyrics == null && currentDraft?.original.isNullOrEmpty())
                    R.string.lyric_review_generate else R.string.lyric_review_compare), style = MaterialTheme.typography.titleLarge)
                Text(song.title, style = MaterialTheme.typography.bodyMedium)
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                if (songWork?.stage == LyricReviewStage.MODEL_IMPORT_FAILED) {
                    Text(stringResource(R.string.lyric_review_model_import_failed), color = MaterialTheme.colorScheme.error)
                }
                if (needsModel && !running && !loading && currentDraft?.applied == null) {
                    Text(stringResource(R.string.lyric_review_model_note))
                    LanguageChips(language) { language = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !anotherSong && !saving, onClick = { startRecognition() }) {
                            Text(stringResource(R.string.lyric_review_model_download))
                        }
                        TextButton(enabled = !anotherSong && !saving, onClick = { modelPicker.launch(null) }) {
                            Text(stringResource(R.string.lyric_review_model_import))
                        }
                    }
                }
                when {
                    running || loading -> {
                        val stage = when (songWork?.stage) {
                            LyricReviewStage.DOWNLOAD_STEMS -> R.string.lyric_review_download_stems
                            LyricReviewStage.SEPARATING -> R.string.lyric_review_separating
                            LyricReviewStage.DOWNLOAD_ASR -> R.string.lyric_review_download_asr
                            LyricReviewStage.IMPORT_ASR -> R.string.lyric_review_import_asr
                            LyricReviewStage.RECOGNIZING -> R.string.lyric_review_recognizing
                            else -> R.string.lyric_review_decoding
                        }
                        Text(stringResource(stage))
                        val progress = songWork?.progress
                        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        if (running) TextButton(onClick = { review.cancel(song) }) { Text(stringResource(R.string.lyric_review_cancel)) }
                        Spacer(Modifier.weight(1f))
                    }
                    currentDraft?.applied != null -> {
                        Text(stringResource(R.string.lyric_review_applied))
                        Spacer(Modifier.weight(1f))
                    }
                    currentDraft == null -> {
                        if (songWork?.stage == LyricReviewStage.NO_LYRICS) Text(stringResource(R.string.lyric_review_no_vocals))
                        if (songWork?.stage == LyricReviewStage.FAILED) Text(stringResource(R.string.lyric_review_failed))
                        if (anotherSong) Text(stringResource(R.string.lyric_review_busy))
                        if (!needsModel) {
                            LanguageChips(language) { language = it }
                            Button(enabled = !anotherSong, onClick = { startRecognition() }) {
                                Text(stringResource(R.string.lyric_review_start))
                            }
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    else -> {
                        if (songWork?.stage == LyricReviewStage.NO_LYRICS) Text(stringResource(R.string.lyric_review_no_vocals))
                        if (songWork?.stage == LyricReviewStage.FAILED) Text(stringResource(R.string.lyric_review_failed))
                        Text(stringResource(R.string.lyric_review_review_note), style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = { playerViewModel.playPause() }) {
                                Text(stringResource(R.string.lyric_review_play_pause))
                            }
                            TextButton(enabled = !saving, onClick = {
                                rows = rows + LyricReviewRow(null, null, LyricDraftLine("", null))
                                editing = rows.lastIndex
                            }) { Text(stringResource(R.string.lyric_review_add)) }
                            if (!needsModel) {
                                TextButton(enabled = !saving && !anotherSong, onClick = { startRecognition() }) {
                                    Text(stringResource(R.string.lyric_review_rerun))
                                }
                            }
                        }
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(rows) { index, row ->
                                ReviewLine(row, saving, onSeek = { position ->
                                    if (playerViewModel.stablePlayerState.value.currentSong?.id == song.id) onSeekTo(position)
                                }, onChange = { updated ->
                                    rows = rows.toMutableList().also {
                                        if (updated.selected == null && updated.original == null && updated.suggestion == null) {
                                            it.removeAt(index)
                                        } else it[index] = updated
                                    }
                                }, onEdit = { editing = index })
                                HorizontalDivider(Modifier.padding(top = 6.dp))
                            }
                        }
                        if (selected.any { it.timeMs == null } && selected.any { it.timeMs != null }) {
                            Text(stringResource(R.string.lyric_review_missing_time), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(enabled = !saving, onClick = onDismiss) { Text(stringResource(R.string.lyric_review_close)) }
                    if (currentDraft != null && !running && !loading) {
                        val canSave = selected.any { it.text.isNotBlank() } &&
                            (selected.all { it.timeMs != null } || selected.none { it.timeMs != null })
                        Button(
                            enabled = !saving && (currentDraft.applied != null || canSave),
                            onClick = {
                                saving = true
                                error = null
                                scope.launch {
                                    try {
                                        val ok = if (currentDraft.applied == null) review.apply(song, currentDraft, selected, offsetMs)
                                        else review.restore(song, currentDraft)
                                        if (ok) {
                                            playerViewModel.reloadReviewedLyrics(song.id)
                                            onDismiss()
                                        } else error = if (currentDraft.applied == null) R.string.lyric_review_apply_failed
                                        else R.string.lyric_review_restore_failed
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        error = R.string.lyric_review_failed
                                    } finally {
                                        saving = false
                                    }
                                }
                            },
                        ) {
                            Text(stringResource(if (currentDraft.applied == null) R.string.lyric_review_apply
                            else R.string.lyric_review_restore))
                        }
                    }
                }
            }
        }
    }

    editing?.let { index ->
        rows.getOrNull(index)?.selected?.let { line ->
            EditLyricLine(line, song.duration, onClose = {
                if (line.text.isBlank() && rows[index].original == null && rows[index].suggestion == null) {
                    rows = rows.toMutableList().also { it.removeAt(index) }
                }
                editing = null
            }, onSave = { changed ->
                rows = rows.toMutableList().also { it[index] = it[index].copy(selected = changed) }
                editing = null
            })
        }
    }
}

@Composable
private fun LanguageChips(selected: String, onChange: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("" to R.string.lyric_review_auto, "zh" to R.string.lyric_review_chinese, "en" to R.string.lyric_review_english)
            .forEach { (code, label) ->
                FilterChip(selected = code == selected, onClick = { onChange(code) }, label = { Text(stringResource(label)) })
            }
    }
}

@Composable
private fun ReviewLine(
    row: LyricReviewRow,
    saving: Boolean,
    onSeek: (Long) -> Unit,
    onChange: (LyricReviewRow) -> Unit,
    onEdit: () -> Unit,
) {
    val current = row.selected
    val candidate = row.suggestion
    val initial = row.original
    if (initial != null) {
        Text(stringResource(R.string.lyric_review_original_line, formatLyricTime(initial.timeMs), initial.text),
            style = MaterialTheme.typography.bodySmall)
    }
    if (candidate != null && candidate != current) {
        Text(stringResource(R.string.lyric_review_candidate_line, formatLyricTime(candidate.timeMs), candidate.text),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        val oldTime = initial?.timeMs
        val newTime = candidate.timeMs
        if (oldTime != null && newTime != null && oldTime != newTime) {
            Text(stringResource(R.string.lyric_review_delta, newTime - oldTime), style = MaterialTheme.typography.bodySmall)
        }
    }
    if (current != null) {
        Text(stringResource(R.string.lyric_review_selected_line, formatLyricTime(current.timeMs), current.text))
    }
    val preview = candidate?.timeMs ?: current?.timeMs
    Row {
        if (preview != null) TextButton(onClick = { onSeek(preview.toLong()) }) {
            Text(stringResource(R.string.lyric_review_listen))
        }
        if (current != null) {
            TextButton(enabled = !saving, onClick = onEdit) { Text(stringResource(R.string.lyric_review_edit)) }
            TextButton(enabled = !saving, onClick = { onChange(row.copy(selected = null)) }) {
                Text(stringResource(R.string.lyric_review_remove))
            }
        } else {
            TextButton(enabled = !saving, onClick = { onChange(row.copy(selected = initial ?: candidate)) }) {
                Text(stringResource(R.string.lyric_review_use_line))
            }
        }
    }
    if (candidate != null && current != null && initial != null) {
        Row {
            TextButton(enabled = !saving && candidate.text != current.text, onClick = { onChange(row.acceptText()) }) {
                Text(stringResource(R.string.lyric_review_use_text))
            }
            TextButton(enabled = !saving && candidate.timeMs != current.timeMs, onClick = { onChange(row.acceptTime()) }) {
                Text(stringResource(R.string.lyric_review_use_time))
            }
        }
    }
}

@Composable
private fun EditLyricLine(line: LyricDraftLine, durationMs: Long, onClose: () -> Unit, onSave: (LyricDraftLine) -> Unit) {
    var text by remember { mutableStateOf(line.text) }
    var time by remember { mutableStateOf(line.timeMs?.toString().orEmpty()) }
    val ms = time.toIntOrNull()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.lyric_review_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it.filterNot { c -> c == '\r' || c == '\n' } },
                    label = { Text(stringResource(R.string.lyric_review_text)) }, singleLine = true)
                OutlinedTextField(value = time, onValueChange = { time = it.filter(Char::isDigit).take(8) },
                    label = { Text(stringResource(R.string.lyric_review_start_ms)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank() && (time.isBlank() || (ms != null && ms in 0L..durationMs)),
                onClick = { onSave(LyricDraftLine(text.trim(), ms)) }) { Text(stringResource(R.string.lyric_review_done)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lyric_review_cancel)) } },
    )
}

private fun formatLyricTime(ms: Int?): String = ms?.let {
    String.format(Locale.ROOT, "%02d:%02d.%03d", it / 60_000, it / 1000 % 60, it % 1000)
} ?: "—"
