package com.pisces312.piscesplayer.presentation.components

import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.stems.StemQuality
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.stems.StemSongState
import com.pisces312.piscesplayer.data.stems.StemStage
import com.pisces312.piscesplayer.data.stems.StemTask
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import com.pisces312.piscesplayer.presentation.viewmodel.SongInfoBottomSheetViewModel
import kotlinx.coroutines.launch

private const val SPLEETER_DOWNLOAD =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/source-separation-models/sherpa-onnx-spleeter-2stems-fp16.tar.bz2"
private const val ROFORMER_DOWNLOAD =
    "https://huggingface.co/smank/mel-band-roformer-vocals-onnx/blob/60cb6b4b97e41b42f7ff16c2e386f47a8cc7e50a/melband_roformer_vocals.onnx"

internal enum class PlayerStemAction { START, SET_UP_MODEL, USE_CACHED, BUSY }
internal enum class StemTimelineAction { START, RETRY, SHOW_SHEET }

internal fun StemSongState.separationAction(quality: StemQuality, rerun: Boolean = false): PlayerStemAction = when {
    !rerun && quality in results -> PlayerStemAction.USE_CACHED
    runningTask != null || anotherSongRunning -> PlayerStemAction.BUSY
    quality in installedModels -> PlayerStemAction.START
    else -> PlayerStemAction.SET_UP_MODEL
}

internal fun StemSongState.timelineAction(hasActiveStem: Boolean): StemTimelineAction = when {
    runningTask != null || results.isNotEmpty() || hasActiveStem -> StemTimelineAction.SHOW_SHEET
    task?.stage == StemStage.FAILED -> StemTimelineAction.RETRY
    else -> StemTimelineAction.START
}

@get:StringRes
private val StemStage.labelRes: Int
    get() = when (this) {
        StemStage.IMPORTING -> R.string.stem_importing
        StemStage.DECODING -> R.string.stem_decoding
        StemStage.LOADING_MODEL -> R.string.stem_loading_model
        StemStage.SEPARATING -> R.string.stem_processing
        StemStage.SAVING -> R.string.stem_saving
        StemStage.CANCELLING -> R.string.stem_cancelling
        StemStage.FAILED -> R.string.stem_failed
    }

@get:StringRes
private val StemQuality.labelRes: Int
    get() = when (this) {
        StemQuality.FAST -> R.string.stem_quality_fast
        StemQuality.HIGH -> R.string.stem_quality_high
    }

@Composable
internal fun StemQualityDialog(
    song: Song,
    separation: StemSeparation,
    retryQuality: StemQuality?,
    onDismiss: () -> Unit,
    onChoose: (StemQuality, PlayerStemAction) -> Unit,
) = key(song.contentUriString) {
    val state by remember(song, separation) { separation.observe(song) }
        .collectAsStateWithLifecycle(initialValue = null)
    val lastQuality by separation.lastQuality.collectAsStateWithLifecycle(initialValue = null)
    var selection by rememberSaveable { mutableStateOf<StemQuality?>(null) }
    val preferred = selection ?: retryQuality ?: lastQuality
    val quality = preferred ?: StemQuality.FAST
    val hasResult = state?.results?.containsKey(quality) == true
    val action = preferred?.let { state?.separationAction(it, rerun = it == retryQuality) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stem_separate)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.stem_model_song, song.title), style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    for (option in StemQuality.entries) {
                        val selected = option == quality
                        Row(
                            modifier = Modifier.fillMaxWidth().selectable(
                                selected = selected,
                                role = androidx.compose.ui.semantics.Role.RadioButton,
                                onClick = { selection = option },
                            ).padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(end = 12.dp))
                            Column {
                                val model = when (option) {
                                    StemQuality.FAST -> "Spleeter FP16"
                                    StemQuality.HIGH -> "Mel-Band RoFormer"
                                }
                                Text(stringResource(R.string.stem_quality_option, stringResource(option.labelRes), model))
                                state?.let { snapshot ->
                                    val description = if (option in snapshot.installedModels) R.string.stem_model_installed
                                    else R.string.stem_model_not_installed
                                    val status = stringResource(description)
                                    Text(
                                        if (option in snapshot.results) {
                                            stringResource(R.string.stem_quality_option, status, stringResource(R.string.stem_result_ready))
                                        } else status,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                }
                if (hasResult) {
                    TextButton(onClick = {
                        state?.let { onChoose(quality, it.separationAction(quality, rerun = action == PlayerStemAction.USE_CACHED)) }
                    }) {
                        Text(stringResource(
                            if (action == PlayerStemAction.USE_CACHED) R.string.stem_rerun else R.string.stem_switch_track,
                        ))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = action != null, onClick = { action?.let { onChoose(quality, it) } }) {
                val label = when {
                    action == PlayerStemAction.USE_CACHED -> R.string.stem_switch_track
                    retryQuality == quality -> R.string.stem_retry
                    else -> R.string.stem_start
                }
                Text(stringResource(label))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.stem_cancel)) }
        },
    )
}

@Composable
internal fun StemModelStorageDialog(separation: StemSeparation, onDismiss: () -> Unit) {
    val storage by separation.modelStorage.collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<StemQuality?>(null) }
    var removing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val target = selected
    val state = storage
    val dismiss = {
        if (!removing) {
            failed = false
            if (selected == null) onDismiss() else selected = null
        }
    }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.stem_model_manage)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (target != null) {
                    Text(stringResource(R.string.stem_model_delete_description, stringResource(target.labelRes)))
                } else if (state != null) {
                    if (state.bytes.isEmpty()) Text(stringResource(R.string.stem_model_storage_empty))
                    for ((quality, bytes) in state.bytes) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(quality.labelRes))
                                Text(
                                    Formatter.formatShortFileSize(context, bytes),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(enabled = !state.busy && !removing, onClick = {
                                failed = false
                                selected = quality
                            }) {
                                Text(stringResource(R.string.stem_model_delete_action))
                            }
                        }
                    }
                }
                if (state?.busy == true) Text(stringResource(R.string.stem_model_delete_busy))
                if (failed) Text(stringResource(R.string.stem_model_delete_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            if (target == null) {
                TextButton(onClick = dismiss) { Text(stringResource(R.string.stem_model_manage_close)) }
            } else {
                TextButton(enabled = state?.busy == false && !removing, onClick = {
                    removing = true
                    failed = false
                    scope.launch {
                        try {
                            if (separation.removeModel(target)) selected = null else failed = true
                        } finally {
                            removing = false
                        }
                    }
                }) { Text(stringResource(R.string.stem_model_delete_action)) }
            }
        },
        dismissButton = {
            if (target != null) {
                TextButton(enabled = !removing, onClick = dismiss) { Text(stringResource(R.string.stem_cancel)) }
            }
        },
    )
}

@Composable
internal fun StemModelSetupDialog(
    song: Song?,
    quality: StemQuality?,
    onDismiss: () -> Unit,
    onFolderSelected: (Song, StemQuality, Uri) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var pickingFolder by rememberSaveable { mutableStateOf(false) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        pickingFolder = false
        onDismiss()
        if (song != null && quality != null && folder != null) onFolderSelected(song, quality, folder)
    }

    if (song != null && quality != null && !pickingFolder) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.stem_model_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.stem_model_song, song.title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    val description = if (quality == StemQuality.FAST) R.string.stem_model_description
                    else R.string.stem_roformer_description
                    val download = if (quality == StemQuality.FAST) SPLEETER_DOWNLOAD else ROFORMER_DOWNLOAD
                    Text(stringResource(description))
                    TextButton(onClick = { uriHandler.openUri(download) }) {
                        Text(stringResource(R.string.stem_model_download))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pickingFolder = true
                    folderPicker.launch(null)
                }) { Text(stringResource(R.string.stem_model_select)) }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.stem_cancel)) }
            },
        )
    }
}

@Composable
internal fun RemoveSeparatedTracks(song: Song, viewModel: SongInfoBottomSheetViewModel) {
    val separation = viewModel.stemSeparation
    val state by remember(song, separation) { separation.observe(song) }
        .collectAsStateWithLifecycle(initialValue = StemSongState())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmRemoval by remember(song.contentUriString) { mutableStateOf(false) }
    if (state.results.isEmpty()) return

    TextButton(enabled = state.runningTask == null, onClick = { confirmRemoval = true }) {
        Text(stringResource(R.string.stem_remove))
    }
    if (confirmRemoval) {
        AlertDialog(
            onDismissRequest = { confirmRemoval = false },
            title = { Text(stringResource(R.string.stem_remove)) },
            text = { Text(stringResource(R.string.stem_remove_description)) },
            confirmButton = {
                TextButton(enabled = state.runningTask == null, onClick = {
                    confirmRemoval = false
                    scope.launch {
                        if (!viewModel.removeStems(song)) {
                            Toast.makeText(context, R.string.stem_remove_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text(stringResource(R.string.stem_remove_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoval = false }) { Text(stringResource(R.string.stem_cancel)) }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerStemControls(
    song: Song,
    player: PlayerViewModel,
    state: StemSongState,
    showSheet: Boolean,
    onShowSheetChange: (Boolean) -> Unit,
    onRequestSeparation: (StemQuality?) -> Unit,
    color: Color,
    modifier: Modifier,
) {
    val active by player.activeStemUri.collectAsStateWithLifecycle()
    val activeForSong = active?.takeIf { player.isStemActiveFor(song.id) }
    val task = state.task
    val failedTask = task?.takeIf { it.stage == StemStage.FAILED }
    val results = state.results
    val action = state.timelineAction(hasActiveStem = activeForSong != null)
    val trackRes = when {
        activeForSong?.lastPathSegment?.endsWith(".vocals.wav") == true -> R.string.stem_vocals
        activeForSong?.lastPathSegment?.endsWith(".accompaniment.wav") == true -> R.string.stem_accompaniment
        else -> R.string.stem_original
    }
    val trackQuality = activeForSong?.pathSegments?.let { segments ->
        if (segments.getOrNull(segments.lastIndex - 1)?.startsWith(StemQuality.HIGH.generationPrefix) == true) StemQuality.HIGH
        else StemQuality.FAST
    }
    val trackName = if (trackQuality == null) stringResource(trackRes)
    else stringResource(R.string.stem_quality_option, stringResource(trackQuality.labelRes), stringResource(trackRes))
    val runningTask = state.runningTask
    val label = when {
        runningTask?.stage == StemStage.SEPARATING && runningTask.progress != null ->
            stringResource(R.string.stem_progress_label, (runningTask.progress * 100).toInt())
        runningTask != null -> stringResource(runningTask.stage.labelRes)
        action == StemTimelineAction.START -> stringResource(R.string.stem_separate)
        action == StemTimelineAction.RETRY -> stringResource(R.string.stem_retry)
        failedTask != null -> stringResource(R.string.stem_failed_label)
        else -> stringResource(R.string.stem_track_label, stringResource(trackRes))
    }
    val shape = RoundedCornerShape(999.dp)
    Surface(
        modifier = modifier,
        shape = shape,
        color = color.copy(alpha = 0.14f),
        contentColor = color,
    ) {
        Row(
            modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
                when (action) {
                    StemTimelineAction.START -> onRequestSeparation(null)
                    StemTimelineAction.RETRY -> onRequestSeparation(failedTask?.quality)
                    StemTimelineAction.SHOW_SHEET -> onShowSheetChange(true)
                }
            }
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(painterResource(R.drawable.rounded_keyboard_arrow_down_24), null, Modifier.size(14.dp))
        }
    }
    if (showSheet) {
        val context = LocalContext.current
        ModalBottomSheet(onDismissRequest = { onShowSheetChange(false) }) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(if (task != null) R.string.stem_separate else R.string.stem_select_track),
                    style = MaterialTheme.typography.titleLarge,
                )
                if (runningTask != null) {
                    StemProgress(runningTask) {
                        player.stemSeparation.cancel(song)
                        onShowSheetChange(false)
                    }
                } else if (failedTask != null) {
                    Text(stringResource(R.string.stem_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        onShowSheetChange(false)
                        onRequestSeparation(failedTask.quality)
                    }) { Text(stringResource(R.string.stem_retry)) }
                }
                if (results.isNotEmpty() || activeForSong != null) {
                    val choose = { uri: Uri? ->
                        if (player.selectStem(song.id, uri)) onShowSheetChange(false)
                        else player.sendToast(context.getString(R.string.stem_switch_failed))
                    }
                    Column(Modifier.selectableGroup()) {
                        StemTrackOption(stringResource(R.string.stem_original), activeForSong == null) { choose(null) }
                        val knownActive = results.values.any {
                            activeForSong == Uri.fromFile(it.vocals) || activeForSong == Uri.fromFile(it.accompaniment)
                        }
                        if (activeForSong != null && !knownActive) {
                            StemTrackOption(stringResource(R.string.stem_previous_track, trackName), true) { choose(activeForSong) }
                        }
                        for (quality in StemQuality.entries) {
                            val result = results[quality] ?: continue
                            Text(
                                stringResource(quality.labelRes),
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            val vocals = Uri.fromFile(result.vocals)
                            val accompaniment = Uri.fromFile(result.accompaniment)
                            StemTrackOption(stringResource(R.string.stem_vocals), activeForSong == vocals) { choose(vocals) }
                            StemTrackOption(stringResource(R.string.stem_accompaniment), activeForSong == accompaniment) {
                                choose(accompaniment)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StemTrackOption(label: String, selected: Boolean, onChoose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(
            selected = selected,
            role = androidx.compose.ui.semantics.Role.RadioButton,
            onClick = onChoose,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
        Text(label, modifier = Modifier.padding(vertical = 14.dp))
    }
}

@Composable
private fun StemProgress(task: StemTask, cancel: () -> Unit) {
    Text(stringResource(task.quality.labelRes), style = MaterialTheme.typography.titleSmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(task.stage.labelRes))
        task.progress?.let { Text(stringResource(R.string.stem_percent, (it * 100).toInt())) }
    }
    val fraction = task.progress
    if (fraction != null) {
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    TextButton(onClick = cancel, enabled = task.stage != StemStage.CANCELLING) {
        Text(stringResource(R.string.stem_cancel_separation))
    }
}
