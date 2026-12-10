package com.pisces312.piscesplayer.presentation.score

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.stems.StemStage
import com.pisces312.piscesplayer.presentation.components.StemModelSetupDialog
import com.pisces312.piscesplayer.presentation.components.StemProgress
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import java.util.Locale

private const val GAME_RELEASE_URL = "https://github.com/openvpi/GAME/releases/tag/v1.0.3"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MelodyScoreScreen(
    songId: String,
    playerViewModel: PlayerViewModel,
    viewModel: MelodyScoreViewModel,
    onBack: () -> Unit,
) {
    val playback by playerViewModel.stablePlayerState.collectAsStateWithLifecycle()
    val playbackPosition = playerViewModel.currentPlaybackPosition.collectAsStateWithLifecycle()
    val current = playback.currentSong?.takeIf { it.id == songId }
    var openingSong by remember(songId) { mutableStateOf(current) }
    val observed by remember(songId) { playerViewModel.observeSong(songId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val song = observed ?: current ?: openingSong
    val separation = playerViewModel.stemSeparation
    val supportedSong = song?.takeIf(separation::supports)
    val stemState = supportedSong?.let { target ->
        key(target.contentUriString, target.dateModified) {
            remember(target) { separation.observe(target) }.collectAsStateWithLifecycle(initialValue = null).value
        }
    }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val exporting by viewModel.exporting.collectAsStateWithLifecycle()
    val ready = state as? MelodyScoreState.Ready
    val trackPlayback = current != null && ready != null
    LifecycleStartEffect(trackPlayback) {
        if (trackPlayback) playerViewModel.setChordTimelineMounted(true)
        onStopOrDispose {
            if (trackPlayback) playerViewModel.setChordTimelineMounted(false)
        }
    }
    LaunchedEffect(current) { if (current != null) openingSong = current }
    LaunchedEffect(songId) { playerViewModel.restoreChordOriginal(songId) }
    val vocalsPath = stemState?.result?.vocals?.absolutePath
    LaunchedEffect(supportedSong?.contentUriString, supportedSong?.dateModified, vocalsPath) {
        if (supportedSong != null && vocalsPath != null) viewModel.loadIfNew(supportedSong, vocalsPath)
    }

    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val onStemBusy = { playerViewModel.sendToast(context.getString(R.string.stem_busy)) }
    val startSeparation: (Song, android.net.Uri?) -> Unit = { target, folder ->
        if (!separation.start(target, folder)) onStemBusy()
    }
    var setupSong by rememberSaveable { mutableStateOf<Song?>(null) }
    StemModelSetupDialog(
        song = setupSong,
        separation = separation,
        onDismiss = { setupSong = null },
        onFolderSelected = startSeparation,
        onModelReady = { target ->
            setupSong = null
            startSeparation(target, null)
        },
    )

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (supportedSong != null && folder != null) viewModel.installModel(supportedSong, folder)
    }
    val xmlPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.recordare.musicxml+xml"),
    ) { uri ->
        if (song != null && uri != null) {
            viewModel.export(uri, song.title) { saved ->
                val message = if (saved) R.string.melody_score_exported else R.string.melody_score_export_failed
                playerViewModel.sendToast(context.getString(message))
            }
        }
    }

    var adjusting by rememberSaveable(songId) { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.melody_score_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.chord_progression_back))
                    }
                },
                actions = {
                    if (ready != null && supportedSong != null) {
                        IconButton(
                            enabled = !ready.updating && !exporting,
                            onClick = {
                                val title = supportedSong.title
                                    .replace(Regex("""[\p{Cntrl}/\\:*?"<>|]"""), "_").take(80).trim('.', ' ')
                                val name = title.ifBlank { context.getString(R.string.melody_score_title) }
                                xmlPicker.launch("${name}.musicxml")
                            },
                        ) {
                            Icon(Icons.Rounded.Save, stringResource(R.string.melody_score_export))
                        }
                    }
                    val playing = current != null && playback.isPlaying
                    IconButton(
                        enabled = supportedSong != null,
                        onClick = {
                            if (current != null) playerViewModel.toggleChordPlayback(songId)
                            else supportedSong?.let { playerViewModel.playSongAtPosition(it, 0L, expandPlayer = false) }
                        },
                    ) {
                        Icon(
                            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            stringResource(if (playing) R.string.chord_progression_pause else R.string.chord_progression_play),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (song != null) {
                Text(
                    song.title,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val runningStem = stemState?.runningTask
            when {
                supportedSong == null -> ScoreStatus { Text(stringResource(R.string.melody_score_unavailable)) }
                ready != null -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.melody_score_meter_value, ready.score.beatsPerBar),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                stringResource(R.string.melody_score_estimated_grid),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            enabled = !ready.updating && !exporting,
                            onClick = { adjusting = true },
                        ) { Text(stringResource(R.string.melody_score_adjust_grid)) }
                    }
                    if (ready.updating || exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (current == null || ready.input.notes.isEmpty()) {
                        val message = if (ready.input.notes.isEmpty()) R.string.melody_score_no_notes
                            else R.string.melody_score_other_song
                        Text(
                            stringResource(message),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    MelodyScorePreview(
                        score = ready.score,
                        playingSong = current != null,
                        positionMs = { playbackPosition.value },
                        onJump = { playerViewModel.jumpToChord(songId, it) },
                    )
                    if (adjusting) BeatGridDialog(
                        ready = ready,
                        onDismiss = { adjusting = false },
                        onApply = { meter, first ->
                            viewModel.changeGrid(meter, first)
                            adjusting = false
                        },
                    )
                }
                state is MelodyScoreState.Working -> {
                    val work = state as MelodyScoreState.Working
                    ScoreStatus {
                        Text(stringResource(work.label))
                        val progress = work.progress
                        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = viewModel::cancel) { Text(stringResource(R.string.stem_cancel)) }
                    }
                }
                state == MelodyScoreState.Cancelling -> ScoreStatus {
                    Text(stringResource(R.string.melody_score_cancelling))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                stemState == null -> ScoreStatus { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                runningStem != null && vocalsPath == null -> ScoreStatus {
                    StemProgress(runningStem) { separation.cancel(supportedSong) }
                }
                vocalsPath == null || state == MelodyScoreState.NeedsStems -> ScoreStatus {
                    val failed = stemState.task?.stage == StemStage.FAILED
                    val busy = stemState.anotherSongRunning
                    val message = when {
                        busy -> R.string.stem_busy
                        failed -> R.string.stem_failed
                        else -> R.string.melody_score_needs_stems
                    }
                    Text(stringResource(message))
                    Button(
                        enabled = !busy,
                        onClick = {
                            if (stemState.modelInstalled) startSeparation(supportedSong, null)
                            else setupSong = supportedSong
                        },
                    ) { Text(stringResource(if (failed) R.string.stem_retry else R.string.stem_separate)) }
                }
                state == MelodyScoreState.NeedsModel || state == MelodyScoreState.ModelImportFailed ||
                    state == MelodyScoreState.ModelDownloadFailed -> ScoreStatus {
                    val error = when (state) {
                        MelodyScoreState.ModelImportFailed -> R.string.melody_score_model_failed
                        MelodyScoreState.ModelDownloadFailed -> R.string.melody_score_model_download_failed
                        else -> null
                    }
                    if (error != null) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.melody_score_needs_model))
                    Button(onClick = { viewModel.downloadModel(supportedSong) }) {
                        val label = if (state == MelodyScoreState.ModelDownloadFailed) R.string.stem_retry
                            else R.string.melody_score_download_model
                        Text(stringResource(label))
                    }
                    TextButton(onClick = { modelPicker.launch(null) }) {
                        Text(stringResource(R.string.stem_model_select))
                    }
                    TextButton(onClick = {
                        try {
                            uriHandler.openUri(GAME_RELEASE_URL)
                        } catch (_: IllegalArgumentException) {
                            playerViewModel.sendToast(context.getString(R.string.melody_score_model_link_failed))
                        } catch (_: ActivityNotFoundException) {
                            playerViewModel.sendToast(context.getString(R.string.melody_score_model_link_failed))
                        }
                    }) { Text(stringResource(R.string.melody_score_model_link)) }
                }
                state == MelodyScoreState.AudioTooLong -> ScoreStatus {
                    Text(stringResource(R.string.melody_score_audio_too_long))
                }
                state == MelodyScoreState.Failed || state == MelodyScoreState.Cancelled -> ScoreStatus {
                    val cancelled = state == MelodyScoreState.Cancelled
                    Text(stringResource(if (cancelled) R.string.melody_score_cancelled else R.string.melody_score_failed))
                    Button(onClick = { viewModel.load(supportedSong) }) {
                        Text(stringResource(if (cancelled) R.string.melody_score_generate else R.string.chord_progression_retry))
                    }
                }
                else -> ScoreStatus { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun ScoreStatus(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        content()
    }
}

@Composable
private fun BeatGridDialog(
    ready: MelodyScoreState.Ready,
    onDismiss: () -> Unit,
    onApply: (beatsPerBar: Int, downbeatIndex: Int) -> Unit,
) {
    var meter by rememberSaveable { mutableIntStateOf(ready.score.beatsPerBar) }
    var downbeat by rememberSaveable { mutableIntStateOf(ready.downbeatIndex) }
    val firstBeat = ready.input.beatsMs.getOrNull(downbeat)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.melody_score_adjust_grid)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.melody_score_meter))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (value in 2..4) {
                        FilterChip(
                            selected = value == meter,
                            onClick = {
                                meter = value
                                downbeat = downbeat.coerceAtMost(value - 1)
                            },
                            label = { Text(stringResource(R.string.melody_score_meter_value, value)) },
                        )
                    }
                }
                Text(stringResource(R.string.melody_score_downbeat))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = downbeat > 0, onClick = { downbeat-- }) {
                        Icon(Icons.Rounded.Remove, stringResource(R.string.melody_score_shift_earlier))
                    }
                    Text(formatMelodyTime(firstBeat ?: 0), style = MaterialTheme.typography.titleSmall)
                    IconButton(
                        enabled = downbeat < meter - 1 && downbeat + 1 < ready.input.beatsMs.size,
                        onClick = { downbeat++ },
                    ) {
                        Icon(Icons.Rounded.Add, stringResource(R.string.melody_score_shift_later))
                    }
                }
                TextButton(onClick = {
                    meter = ready.input.beatsPerBar
                    downbeat = ready.input.downbeatIndex
                }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(stringResource(R.string.melody_score_reset_grid))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(meter, downbeat) }) { Text(stringResource(R.string.chord_progression_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.stem_cancel)) }
        },
    )
}

internal fun formatMelodyTime(positionMs: Long): String = String.format(
    Locale.getDefault(), "%d:%02d.%03d", positionMs / 60_000, positionMs / 1_000 % 60, positionMs % 1_000,
)
