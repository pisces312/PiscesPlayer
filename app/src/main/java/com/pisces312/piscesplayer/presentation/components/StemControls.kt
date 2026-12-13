package com.pisces312.piscesplayer.presentation.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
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
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.stems.SPLEETER_MODEL_URL
import com.pisces312.piscesplayer.data.stems.StemModelInstall
import com.pisces312.piscesplayer.data.stems.StemModelInstallFailure
import com.pisces312.piscesplayer.data.stems.StemModelInstallStage
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.stems.StemSongState
import com.pisces312.piscesplayer.data.stems.StemStage
import com.pisces312.piscesplayer.data.stems.StemTask
import com.pisces312.piscesplayer.data.stems.StoredStemModel
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal enum class PlayerStemAction { START, SET_UP_MODEL, BUSY }
internal enum class StemTimelineAction { START, RETRY, SHOW_SHEET }

internal fun StemSongState.separationAction(): PlayerStemAction = when {
    runningTask != null || anotherSongRunning -> PlayerStemAction.BUSY
    modelInstalled -> PlayerStemAction.START
    else -> PlayerStemAction.SET_UP_MODEL
}

internal fun StemSongState.timelineAction(hasActiveStem: Boolean): StemTimelineAction = when {
    runningTask != null || result != null || hasActiveStem -> StemTimelineAction.SHOW_SHEET
    task?.stage == StemStage.FAILED -> StemTimelineAction.RETRY
    else -> StemTimelineAction.START
}

@get:StringRes
internal val StemTask.failureLabelRes: Int
    get() = if (engineConnectionFailed) R.string.stem_engine_connection_failed else R.string.stem_failed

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
private val StoredStemModel.labelRes: Int
    get() = when (this) {
        StoredStemModel.SPLEETER -> R.string.stem_model_spleeter
        StoredStemModel.LEGACY -> R.string.stem_model_legacy
    }

@get:StringRes
private val StemModelInstallStage.labelRes: Int
    get() = when (this) {
        StemModelInstallStage.DOWNLOADING -> R.string.stem_model_downloading
        StemModelInstallStage.EXTRACTING -> R.string.stem_model_extracting
        StemModelInstallStage.INSTALLING -> R.string.stem_model_verifying
        StemModelInstallStage.CANCELLING -> R.string.stem_model_cancelling_download
    }

@get:StringRes
private val StemModelInstallFailure.labelRes: Int
    get() = when (this) {
        StemModelInstallFailure.NETWORK -> R.string.stem_model_failed_network
        StemModelInstallFailure.SPACE -> R.string.stem_model_failed_space
        StemModelInstallFailure.MISMATCH -> R.string.stem_model_failed_mismatch
        StemModelInstallFailure.UNKNOWN -> R.string.stem_model_failed_unknown
    }

private fun copyModelLink(context: Context) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Spleeter model", SPLEETER_MODEL_URL))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.stem_model_link_copied, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun StemModelInstallProgress(state: StemModelInstall.Running) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(state.stage.labelRes))
        state.progress?.let { Text(stringResource(R.string.stem_percent, (it * 100).toInt())) }
    }
    val fraction = state.progress
    if (fraction != null) {
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun StemModelStorageDialog(separation: StemSeparation, onDismiss: () -> Unit) {
    val storage by separation.modelStorage.collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<StoredStemModel?>(null) }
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
                    for ((model, bytes) in state.bytes) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(model.labelRes))
                                Text(
                                    Formatter.formatShortFileSize(context, bytes),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(enabled = !state.busy && !removing, onClick = {
                                failed = false
                                selected = model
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
    separation: StemSeparation,
    onDismiss: () -> Unit,
    onFolderSelected: (Song, Uri) -> Unit,
    onModelReady: (Song) -> Unit,
) {
    val context = LocalContext.current
    val install by separation.modelInstall.collectAsStateWithLifecycle()
    var pickingFolder by rememberSaveable { mutableStateOf(false) }
    var downloadRequested by remember(song?.contentUriString) { mutableStateOf(false) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        pickingFolder = false
        onDismiss()
        if (song != null && folder != null) onFolderSelected(song, folder)
    }
    val running = install as? StemModelInstall.Running
    val cancelling = running?.stage == StemModelInstallStage.CANCELLING
    val failure = (install as? StemModelInstall.Failed)?.failure
    val close = {
        separation.resetModelInstall()
        onDismiss()
    }

    LaunchedEffect(install, song?.contentUriString) {
        val target = song ?: return@LaunchedEffect
        if (downloadRequested && install is StemModelInstall.Idle && separation.isModelInstalled()) {
            downloadRequested = false
            onModelReady(target)
        }
    }

    if (song != null && !pickingFolder) {
        AlertDialog(
            onDismissRequest = { if (running == null) close() },
            title = { Text(stringResource(R.string.stem_model_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.stem_model_song, song.title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(stringResource(R.string.stem_model_description))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            enabled = running == null,
                            onClick = { if (separation.downloadModel()) downloadRequested = true },
                        ) { Text(stringResource(R.string.stem_model_download)) }
                        TextButton(onClick = { copyModelLink(context) }) {
                            Text(stringResource(R.string.stem_model_copy_link))
                        }
                    }
                    Text(
                        stringResource(R.string.stem_model_copy_hint),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (running != null) {
                        StemModelInstallProgress(running)
                        Text(
                            stringResource(R.string.stem_model_busy_hint),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (failure != null) {
                        Text(
                            stringResource(failure.labelRes),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = running == null,
                    onClick = {
                        pickingFolder = true
                        folderPicker.launch(null)
                    },
                ) { Text(stringResource(R.string.stem_model_select)) }
            },
            dismissButton = {
                if (running != null) {
                    TextButton(
                        enabled = !cancelling,
                        onClick = { separation.cancelModelDownload() },
                    ) {
                        Text(
                            stringResource(
                                if (cancelling) R.string.stem_model_cancelling_download
                                else R.string.stem_model_cancel_download,
                            ),
                        )
                    }
                } else {
                    TextButton(onClick = close) { Text(stringResource(R.string.stem_cancel)) }
                }
            },
        )
    }
}

internal enum class StemRemovalAvailability { HIDDEN, BUSY, AVAILABLE }

internal fun StemSongState.removalAvailability(): StemRemovalAvailability = when {
    !hasSavedTracks -> StemRemovalAvailability.HIDDEN
    runningTask != null -> StemRemovalAvailability.BUSY
    else -> StemRemovalAvailability.AVAILABLE
}

@Composable
internal fun stemRemovalAvailability(song: Song, separation: StemSeparation): StemRemovalAvailability? =
    key(song.contentUriString) {
        remember(song, separation) {
            separation.observe(song).map(StemSongState::removalAvailability).distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = null).value
    }

@Composable
internal fun RemoveSeparatedTracksDialog(
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stem_remove)) },
        text = { Text(stringResource(R.string.stem_remove_description)) },
        confirmButton = {
            TextButton(
                enabled = enabled,
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.stem_remove_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.stem_cancel)) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerStemControls(
    song: Song,
    player: PlayerViewModel,
    state: StemSongState,
    showSheet: Boolean,
    onShowSheetChange: (Boolean) -> Unit,
    onRequestSeparation: () -> Unit,
    color: Color,
    modifier: Modifier,
) {
    val active by player.activeStemUri.collectAsStateWithLifecycle()
    val activeForSong = active?.takeIf { player.isStemActiveFor(song.id) }
    val task = state.task
    val failedTask = task?.takeIf { it.stage == StemStage.FAILED }
    val action = state.timelineAction(hasActiveStem = activeForSong != null)
    val trackRes = stemTrackLabel(activeForSong)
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
                    StemTimelineAction.START, StemTimelineAction.RETRY -> onRequestSeparation()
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
        StemTrackSheet(song, player, state, canSwitchTrack = true, onDismiss = { onShowSheetChange(false) },
            onRequestSeparation = {
                onShowSheetChange(false)
                onRequestSeparation()
            })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StemTrackSheet(
    song: Song,
    player: PlayerViewModel,
    state: StemSongState?,
    canSwitchTrack: Boolean,
    onDismiss: () -> Unit,
    onRequestSeparation: () -> Unit,
) {
    val context = LocalContext.current
    val active by player.activeStemUri.collectAsStateWithLifecycle()
    val activeForSong = active?.takeIf { player.isStemActiveFor(song.id) }
    val result = state?.result
    val runningTask = state?.runningTask
    val failed = state?.task?.stage == StemStage.FAILED
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val title = if (runningTask != null || failed || !canSwitchTrack ||
                (result == null && activeForSong == null)) R.string.stem_separate else R.string.stem_select_track
            Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
            Text(song.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            when {
                state == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                runningTask != null -> StemProgress(runningTask) {
                    player.stemSeparation.cancel(song)
                    onDismiss()
                }
                failed -> {
                    Text(stringResource(state.task?.failureLabelRes ?: R.string.stem_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRequestSeparation) { Text(stringResource(R.string.stem_retry)) }
                }
                result == null && activeForSong == null -> TextButton(onClick = onRequestSeparation) {
                    Text(stringResource(R.string.stem_separate))
                }
            }
            if (canSwitchTrack && (result != null || activeForSong != null)) {
                val choose = { uri: Uri? ->
                    if (player.selectStem(song.id, uri)) onDismiss()
                    else player.sendToast(context.getString(R.string.stem_switch_failed))
                }
                Column(Modifier.selectableGroup()) {
                    StemTrackOption(stringResource(R.string.stem_original), activeForSong == null) { choose(null) }
                    val vocals = result?.let { Uri.fromFile(it.vocals) }
                    val accompaniment = result?.let { Uri.fromFile(it.accompaniment) }
                    if (activeForSong != null && activeForSong != vocals && activeForSong != accompaniment) {
                        val track = stringResource(stemTrackLabel(activeForSong))
                        StemTrackOption(stringResource(R.string.stem_previous_track, track), true) { choose(activeForSong) }
                    }
                    if (vocals != null && accompaniment != null) {
                        StemTrackOption(stringResource(R.string.stem_vocals), activeForSong == vocals) { choose(vocals) }
                        StemTrackOption(stringResource(R.string.stem_accompaniment), activeForSong == accompaniment) {
                            choose(accompaniment)
                        }
                    }
                }
            } else if (result != null) {
                Text(stringResource(R.string.stem_tracks_ready))
                TextButton(onClick = { player.playSongAtPosition(song, 0L, expandPlayer = false) }) {
                    Text(stringResource(R.string.cd_play_song_action))
                }
            }
        }
    }
}

private fun stemTrackLabel(uri: Uri?): Int = when {
    uri?.lastPathSegment?.endsWith(".vocals.wav") == true -> R.string.stem_vocals
    uri?.lastPathSegment?.endsWith(".accompaniment.wav") == true -> R.string.stem_accompaniment
    else -> R.string.stem_original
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
internal fun StemProgress(task: StemTask, cancel: () -> Unit) {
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
