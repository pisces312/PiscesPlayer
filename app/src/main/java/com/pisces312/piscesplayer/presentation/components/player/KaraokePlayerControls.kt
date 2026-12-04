package com.pisces312.piscesplayer.presentation.components.player

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.karaoke.KaraokeRecordStart
import com.pisces312.piscesplayer.data.karaoke.KaraokeSession
import com.pisces312.piscesplayer.data.karaoke.KaraokeTakeState
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.stems.StemSongState
import com.pisces312.piscesplayer.data.stems.StemStage
import com.pisces312.piscesplayer.presentation.components.StemModelSetupDialog
import com.pisces312.piscesplayer.presentation.components.StemProgress

internal class KaraokePlayerUi(
    val active: Boolean,
    val take: KaraokeTakeState,
    val open: () -> Unit,
    val record: () -> Unit,
    val chooseFolder: () -> Unit,
) {
    val locksSeeking get() = take == KaraokeTakeState.Starting || take == KaraokeTakeState.Recording
}

@Composable
internal fun rememberKaraokePlayerUi(
    session: KaraokeSession,
    separation: StemSeparation,
    song: Song?,
    stems: StemSongState?,
    expanded: Boolean,
    notify: (String) -> Unit,
): KaraokePlayerUi {
    val context = LocalContext.current
    val active by session.isActive.collectAsStateWithLifecycle()
    val take by session.takeState.collectAsStateWithLifecycle()
    var prepareSong by rememberSaveable { mutableStateOf<Song?>(null) }
    var setupSong by rememberSaveable { mutableStateOf<Song?>(null) }
    var waitingForStem by rememberSaveable { mutableStateOf(false) }
    var showDraft by rememberSaveable { mutableStateOf(false) }
    var wasActive by remember { mutableStateOf(false) }

    DisposableEffect(session) {
        onDispose { session.exit() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.stopRecording(interrupted = true) }

    LaunchedEffect(song?.contentUriString, expanded) {
        if (!expanded) session.exit()
        if (!expanded || prepareSong?.contentUriString != song?.contentUriString) prepareSong = null
        if (!expanded || setupSong?.contentUriString != song?.contentUriString) setupSong = null
    }
    LaunchedEffect(active) {
        if (wasActive && !active && expanded &&
            (take is KaraokeTakeState.Draft || take == KaraokeTakeState.Mixing || take == KaraokeTakeState.Saving)
        ) {
            showDraft = true
        }
        wasActive = active
    }

    LaunchedEffect(prepareSong, waitingForStem, song?.contentUriString, stems, expanded) {
        val target = prepareSong ?: return@LaunchedEffect
        if (!expanded || target.contentUriString != song?.contentUriString || stems == null) return@LaunchedEffect
        val result = stems.result
        when {
            result != null && (!waitingForStem || stems.runningTask == null) -> {
                prepareSong = null
                if (!session.enter(target, result)) notify(context.getString(R.string.stem_switch_failed))
            }
            stems.runningTask?.stage == StemStage.CANCELLING -> {
                prepareSong = null
                notify(context.getString(R.string.stem_cancelling))
            }
            waitingForStem -> Unit
            stems.runningTask != null -> waitingForStem = true
            stems.anotherSongRunning -> {
                prepareSong = null
                notify(context.getString(R.string.stem_busy))
            }
            !stems.modelInstalled -> {
                prepareSong = null
                setupSong = target
            }
            separation.start(target) -> waitingForStem = true
            else -> {
                prepareSong = null
                notify(context.getString(R.string.stem_busy))
            }
        }
    }

    StemModelSetupDialog(song = setupSong, onDismiss = { setupSong = null }) { target, folder ->
        if (expanded && target.contentUriString == song?.contentUriString) {
            if (separation.start(target, folder)) {
                waitingForStem = true
                prepareSong = target
            } else {
                notify(context.getString(R.string.stem_busy))
            }
        }
    }

    val preparing = prepareSong
    if (expanded && preparing != null && preparing.contentUriString == song?.contentUriString) {
        val task = stems?.runningTask
        val cancel = {
            prepareSong = null
            if (waitingForStem) separation.cancel(preparing)
        }
        val failed = stems?.task?.stage == StemStage.FAILED
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text(stringResource(R.string.karaoke_preparing)) },
            text = {
                when {
                    task != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { StemProgress(task, cancel) }
                    failed -> Text(stringResource(R.string.stem_failed))
                    else -> LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                if (failed) TextButton(onClick = { waitingForStem = false }) { Text(stringResource(R.string.stem_retry)) }
            },
            dismissButton = {
                if (task == null) TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    fun record() {
        val message = when (session.startRecording()) {
            KaraokeRecordStart.STARTED -> return
            KaraokeRecordStart.NEEDS_PLAYBACK -> R.string.karaoke_play_to_record
            KaraokeRecordStart.NEEDS_NORMAL_SPEED -> R.string.karaoke_normal_speed
            KaraokeRecordStart.UNAVAILABLE -> R.string.karaoke_capture_failed
        }
        notify(context.getString(message))
    }

    val permissionPicker = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && session.isActive.value && expanded) record()
        else if (!granted) notify(context.getString(R.string.karaoke_permission_denied))
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) session.save(folder)
    }
    val chooseFolder = { folderPicker.launch(null) }

    if (expanded && showDraft && !active) {
        AlertDialog(
            onDismissRequest = { showDraft = false },
            title = { Text(stringResource(R.string.karaoke_recording_title)) },
            text = { KaraokeTakeDetails(take) },
            confirmButton = {
                if (take is KaraokeTakeState.Draft) {
                    TextButton(onClick = chooseFolder) { Text(stringResource(R.string.karaoke_choose_folder)) }
                } else {
                    TextButton(onClick = { showDraft = false }) { Text(stringResource(R.string.cd_close)) }
                }
            },
            dismissButton = {
                if (take is KaraokeTakeState.Draft) {
                    TextButton(onClick = {
                        session.discard()
                        showDraft = false
                    }) { Text(stringResource(R.string.karaoke_discard)) }
                }
            },
        )
    }

    return KaraokePlayerUi(
        active = active,
        take = take,
        open = {
            when {
                take is KaraokeTakeState.Draft || take == KaraokeTakeState.Mixing || take == KaraokeTakeState.Saving ->
                    showDraft = true
                song == null -> notify(context.getString(R.string.karaoke_unsupported))
                else -> {
                    waitingForStem = false
                    prepareSong = song
                }
            }
        },
        record = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                record()
            } else {
                permissionPicker.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        chooseFolder = chooseFolder,
    )
}

@Composable
internal fun KaraokeControls(ui: KaraokePlayerUi, session: KaraokeSession) {
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(stringResource(R.string.karaoke_title), style = MaterialTheme.typography.titleSmall)
        KaraokeTakeDetails(ui.take)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (ui.take) {
                KaraokeTakeState.Idle, KaraokeTakeState.Saved, KaraokeTakeState.CaptureFailed, KaraokeTakeState.MixFailed ->
                    FilledTonalButton(onClick = ui.record) { Text(stringResource(R.string.karaoke_start_recording)) }

                KaraokeTakeState.Starting, KaraokeTakeState.Recording ->
                    FilledTonalButton(onClick = { session.stopRecording() }) { Text(stringResource(R.string.karaoke_stop_recording)) }

                is KaraokeTakeState.Draft ->
                    FilledTonalButton(onClick = ui.chooseFolder) { Text(stringResource(R.string.karaoke_choose_folder)) }

                KaraokeTakeState.Mixing, KaraokeTakeState.Saving -> Unit
            }
            if (ui.take is KaraokeTakeState.Draft) {
                TextButton(onClick = session::discard) { Text(stringResource(R.string.karaoke_discard)) }
            } else {
                TextButton(enabled = !ui.locksSeeking, onClick = session::restart) {
                    Text(stringResource(R.string.karaoke_restart))
                }
            }
        }
    }
}

@Composable
private fun KaraokeTakeDetails(take: KaraokeTakeState) {
    val label = when (take) {
        KaraokeTakeState.Idle -> stringResource(R.string.karaoke_recording_hint)
        KaraokeTakeState.Starting -> stringResource(R.string.karaoke_starting)
        KaraokeTakeState.Recording -> stringResource(R.string.karaoke_recording)
        KaraokeTakeState.Mixing -> stringResource(R.string.karaoke_mixing)
        KaraokeTakeState.Saving -> stringResource(R.string.karaoke_saving)
        KaraokeTakeState.Saved -> stringResource(R.string.karaoke_saved)
        KaraokeTakeState.CaptureFailed -> stringResource(R.string.karaoke_capture_failed)
        KaraokeTakeState.MixFailed -> stringResource(R.string.karaoke_mix_failed)
        is KaraokeTakeState.Draft -> when {
            take.saveFailed -> stringResource(R.string.karaoke_save_failed)
            take.interrupted -> stringResource(R.string.karaoke_interrupted)
            else -> stringResource(R.string.karaoke_ready)
        }
    }
    Text(
        text = label,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (take == KaraokeTakeState.Recording) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
