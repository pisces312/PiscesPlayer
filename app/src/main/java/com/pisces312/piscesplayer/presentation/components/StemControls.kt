package com.pisces312.piscesplayer.presentation.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.stems.StemSongState
import com.pisces312.piscesplayer.data.stems.StemStage
import com.pisces312.piscesplayer.data.stems.StemTask
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import com.pisces312.piscesplayer.presentation.viewmodel.SongInfoBottomSheetViewModel
import kotlinx.coroutines.launch

private const val SPLEETER_DOWNLOAD =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/source-separation-models/sherpa-onnx-spleeter-2stems-fp16.tar.bz2"

internal enum class PlayerStemAction { START, SET_UP_MODEL, PROGRESS, SWITCH_TRACK, BUSY }

internal fun StemSongState.playerAction(): PlayerStemAction = when {
    task != null && task.stage != StemStage.FAILED -> PlayerStemAction.PROGRESS
    result != null -> PlayerStemAction.SWITCH_TRACK
    anotherSongRunning -> PlayerStemAction.BUSY
    modelsReady -> PlayerStemAction.START
    else -> PlayerStemAction.SET_UP_MODEL
}

@Composable
internal fun StemModelSetupDialog(
    song: Song?,
    onDismiss: () -> Unit,
    onFolderSelected: (Song, Uri) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var pickingFolder by rememberSaveable { mutableStateOf(false) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        pickingFolder = false
        onDismiss()
        if (song != null && folder != null) onFolderSelected(song, folder)
    }

    if (song != null && !pickingFolder) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.stem_model_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.stem_model_song, song.title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(stringResource(R.string.stem_model_description))
                    TextButton(onClick = { uriHandler.openUri(SPLEETER_DOWNLOAD) }) {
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
    if (state.result == null) return

    TextButton(onClick = { confirmRemoval = true }) { Text(stringResource(R.string.stem_remove)) }
    if (confirmRemoval) {
        AlertDialog(
            onDismissRequest = { confirmRemoval = false },
            title = { Text(stringResource(R.string.stem_remove)) },
            text = { Text(stringResource(R.string.stem_remove_description)) },
            confirmButton = {
                TextButton(onClick = {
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
    onRetry: () -> Unit,
    color: Color,
    modifier: Modifier,
) {
    val active by player.activeStemUri.collectAsStateWithLifecycle()
    val activeForSong = active?.takeIf { player.isStemActiveFor(song.id) }
    val task = state.task
    val failed = task?.stage == StemStage.FAILED && state.result == null
    val result = state.result
    if (result == null && task == null && activeForSong == null) return
    val vocals = result?.let { Uri.fromFile(it.vocals) }
    val accompaniment = result?.let { Uri.fromFile(it.accompaniment) }
    val trackRes = when {
        activeForSong?.lastPathSegment?.endsWith(".vocals.wav") == true -> R.string.stem_vocals
        activeForSong?.lastPathSegment?.endsWith(".accompaniment.wav") == true -> R.string.stem_accompaniment
        else -> R.string.stem_original
    }
    val runningTask = task?.takeUnless { it.stage == StemStage.FAILED }
    val label = when {
        failed -> stringResource(R.string.stem_failed_label)
        runningTask != null -> runningTask.progress?.let { stringResource(R.string.stem_progress_label, (it * 100).toInt()) }
            ?: stringResource(R.string.stem_processing)
        else -> stringResource(R.string.stem_track_label, stringResource(trackRes))
    }
    val shape = RoundedCornerShape(999.dp)
    Surface(
        modifier = modifier,
        shape = shape,
        color = color.copy(alpha = 0.14f),
        contentColor = color,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { onShowSheetChange(true) }
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
    if (showSheet) {
        val context = LocalContext.current
        ModalBottomSheet(onDismissRequest = { onShowSheetChange(false) }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(if (runningTask != null || failed) R.string.stem_separate else R.string.stem_select_track),
                    style = MaterialTheme.typography.titleLarge,
                )
                if (runningTask != null) {
                    StemProgress(runningTask) {
                        player.stemSeparation.cancel(song)
                        onShowSheetChange(false)
                    }
                } else if (failed) {
                    Text(stringResource(R.string.stem_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        onShowSheetChange(false)
                        onRetry()
                    }) { Text(stringResource(R.string.stem_retry)) }
                } else {
                    val options = buildList {
                        add(R.string.stem_original to null)
                        if (vocals != null && accompaniment != null) {
                            add(R.string.stem_vocals to vocals)
                            add(R.string.stem_accompaniment to accompaniment)
                        }
                    }
                    val choose = { uri: Uri? ->
                        if (player.selectStem(song.id, uri)) onShowSheetChange(false)
                        else player.sendToast(context.getString(R.string.stem_switch_failed))
                    }
                    for ((name, uri) in options) {
                        Row(
                            Modifier.fillMaxWidth().selectable(
                                selected = trackRes == name,
                                role = androidx.compose.ui.semantics.Role.RadioButton,
                                onClick = { choose(uri) },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = trackRes == name, onClick = null, modifier = Modifier.padding(12.dp))
                            Text(stringResource(name), modifier = Modifier.padding(vertical = 14.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StemProgress(task: StemTask, cancel: () -> Unit) {
    val stage = when (task.stage) {
        StemStage.IMPORTING -> R.string.stem_importing
        StemStage.DECODING -> R.string.stem_decoding
        StemStage.SEPARATING -> R.string.stem_processing
        StemStage.SAVING -> R.string.stem_saving
        StemStage.CANCELLING -> R.string.stem_cancelling
        StemStage.FAILED -> R.string.stem_failed
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(stage))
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
