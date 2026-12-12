package com.pisces312.piscesplayer.presentation.score

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import com.pisces312.piscesplayer.data.score.MelodyClef
import com.pisces312.piscesplayer.data.score.pianoGrid
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import com.pisces312.piscesplayer.data.game.VocalNoteProfile
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.score.MelodyMeasure
import com.pisces312.piscesplayer.data.score.MelodyNotation
import com.pisces312.piscesplayer.data.score.MelodyQuantization
import com.pisces312.piscesplayer.data.score.AccompanimentPattern
import com.pisces312.piscesplayer.data.score.ScoreAudition
import com.pisces312.piscesplayer.data.stems.StemStage
import com.pisces312.piscesplayer.presentation.components.AnalysisVersionNameDialog
import com.pisces312.piscesplayer.presentation.components.AnalysisVersionsDialog
import com.pisces312.piscesplayer.presentation.components.displayName
import com.pisces312.piscesplayer.presentation.components.StemModelSetupDialog
import com.pisces312.piscesplayer.presentation.components.StemProgress
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import java.util.Locale
import kotlinx.coroutines.delay

private const val BASIC_PITCH_URL = "https://github.com/spotify/basic-pitch/tree/v0.4.0/basic_pitch/saved_models/icassp_2022"
private const val GAME_RELEASE_URL = "https://github.com/openvpi/GAME/releases/tag/v1.0.3"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MelodyScoreScreen(
    songId: String,
    playerViewModel: PlayerViewModel,
    viewModel: MelodyScoreViewModel,
    onBack: () -> Unit,
    onOpenChords: ((String) -> Unit)? = null,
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
    val originalAudio = viewModel.originalAudio
    val piano by viewModel.piano.collectAsStateWithLifecycle()
    val pianoSong by viewModel.pianoSong.collectAsStateWithLifecycle()
    val stemState = supportedSong?.takeUnless { originalAudio }?.let { target ->
        key(target.contentUriString, target.dateModified) {
            remember(target) { separation.observe(target) }.collectAsStateWithLifecycle(initialValue = null).value
        }
    }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val exporting by viewModel.exporting.collectAsStateWithLifecycle()
    val catalog by viewModel.catalog.collectAsStateWithLifecycle()
    val latestSong by rememberUpdatedState(supportedSong)
    LifecycleStartEffect(songId) {
        latestSong?.let(viewModel::refreshHarmony)
        onStopOrDispose {}
    }
    val ready = state as? MelodyScoreState.Ready
    val available by viewModel.available.collectAsStateWithLifecycle()
    val titleRes = if (originalAudio) R.string.original_score_title else R.string.melody_score_title
    val auditions = remember(ready?.score) { ready?.score?.auditions().orEmpty() }
    val trackPlayback = current != null && ready != null
    LifecycleStartEffect(trackPlayback) {
        if (trackPlayback) playerViewModel.setChordTimelineMounted(true)
        onStopOrDispose {
            if (trackPlayback) playerViewModel.setChordTimelineMounted(false)
        }
    }
    LaunchedEffect(current) { if (current != null) openingSong = current }
    LaunchedEffect(songId) { playerViewModel.restoreChordOriginal(songId) }
    val stemPath = stemState?.result?.vocals?.absolutePath
    val checkingStems = stemState == null && !originalAudio
    val working = state is MelodyScoreState.Working || state == MelodyScoreState.Cancelling
    LaunchedEffect(supportedSong?.contentUriString, supportedSong?.dateModified, checkingStems, stemPath, working) {
        if (supportedSong != null && !checkingStems && !working) viewModel.loadIfNew(supportedSong, stemPath)
    }

    val context = LocalContext.current
    val midiScope = rememberCoroutineScope()
    val midiError by rememberUpdatedState(stringResource(R.string.score_midi_failed))
    val midi = remember(songId, playerViewModel, context) {
        ScoreMidiPlayer(
            context,
            midiScope,
            pauseOriginal = playerViewModel::pauseForScoreMidiPreview,
            onError = { playerViewModel.sendToast(midiError) },
        )
    }
    DisposableEffect(midi, ready?.score) { onDispose { midi.stop() } }
    LifecycleStartEffect(midi) { onStopOrDispose { midi.stop() } }
    LaunchedEffect(playback.isPlaying) { if (playback.isPlaying) midi.stop() }
    LaunchedEffect(midi.mode) {
        if (midi.mode != null) {
            while (true) {
                midi.refreshPosition()
                delay(80)
            }
        }
    }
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
    val originalModelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (supportedSong != null && uri != null) viewModel.installModel(supportedSong, uri)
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
    var profileOpen by rememberSaveable(songId) { mutableStateOf(false) }
    var versionsOpen by rememberSaveable(songId) { mutableStateOf(false) }
    var saveOpen by rememberSaveable(songId) { mutableStateOf(false) }
    var pattern by rememberSaveable(songId) { mutableStateOf(AccompanimentPattern.BLOCK) }
    var transpose by rememberSaveable(songId) { mutableIntStateOf(0) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(titleRes), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                val name = title.ifBlank { context.getString(titleRes) }
                                val suffix = if (ready.score.piano) "-piano" else if (originalAudio) "-original" else ""
                                xmlPicker.launch("$name$suffix.musicxml")
                            },
                        ) {
                            Icon(Icons.Rounded.Save, stringResource(R.string.melody_score_export))
                        }
                    }
                    val playing = current != null && playback.isPlaying
                    TextButton(
                        enabled = supportedSong != null,
                        onClick = {
                            val scorePosition = if (midi.mode != null) ready?.score?.measures?.getOrNull(midi.measureIndex)?.startMs else null
                            midi.stop()
                            if (current != null && scorePosition == null) playerViewModel.toggleChordPlayback(songId)
                            else supportedSong?.let {
                                playerViewModel.playSongAtPosition(it, scorePosition ?: 0L, expandPlayer = false)
                            }
                        },
                    ) {
                        Icon(
                            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            stringResource(R.string.score_original_playback),
                        )
                        Text(stringResource(R.string.score_original_track))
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
            if (originalAudio && supportedSong != null && !working && state != MelodyScoreState.Preparing) {
                FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (solo in listOf(false, true)) {
                        FilterChip(
                            selected = piano == solo,
                            enabled = !exporting && ready?.updating != true,
                            onClick = { if (piano != solo) viewModel.chooseOriginal(supportedSong, solo) },
                            label = { Text(stringResource(if (solo) R.string.piano_solo else R.string.piano_general)) },
                        )
                    }
                }
            }
            val runningStem = stemState?.runningTask
            when {
                supportedSong == null -> ScoreStatus {
                    Text(stringResource(if (originalAudio) R.string.original_score_unavailable else R.string.melody_score_unavailable))
                }
                ready != null -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (ready.score.compound) "6/8" else stringResource(R.string.melody_score_meter_value, ready.score.beatsPerBar),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                stringResource(if (ready.result.notation == MelodyNotation.estimated(ready.input))
                                    R.string.melody_score_estimated_grid else R.string.score_notation_adjusted),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            enabled = !ready.updating && !exporting,
                            onClick = { adjusting = true },
                        ) { Text(stringResource(R.string.melody_score_adjust_grid)) }
                    }
                    if (!originalAudio) {
                        val versions = catalog?.versions
                        val active = versions?.active
                        FlowRow(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TextButton(enabled = !ready.updating, onClick = { profileOpen = true }) {
                                Text(stringResource(R.string.score_profile_regenerate))
                            }
                            if (active != null) {
                                TextButton(
                                    enabled = !ready.updating && !ready.draft,
                                    onClick = { versionsOpen = true },
                                    modifier = Modifier.widthIn(max = 216.dp),
                                ) { Text(stringResource(R.string.score_version_active_name, active.displayName()), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                            if (onOpenChords != null) {
                                TextButton(enabled = !ready.updating, onClick = { onOpenChords(supportedSong.id) }) {
                                    Text(stringResource(R.string.chord_progression_title))
                                }
                            }
                        }
                        if (ready.draft) {
                            FlowRow(Modifier.padding(horizontal = 12.dp)) {
                                TextButton(enabled = !ready.updating && !exporting, onClick = { saveOpen = true }) {
                                    Text(stringResource(R.string.score_version_save_new))
                                }
                                TextButton(enabled = !ready.updating && !exporting, onClick = { viewModel.discardDraft(supportedSong) }) {
                                    Text(stringResource(R.string.score_version_discard_draft))
                                }
                            }
                        }
                        if (profileOpen) VocalProfileDialog(
                            initial = ready.result.profile,
                            onDismiss = { profileOpen = false },
                            onApply = {
                                profileOpen = false
                                viewModel.regenerate(supportedSong, it)
                            },
                        )
                        if (versionsOpen && versions != null) AnalysisVersionsDialog(
                            versions = versions,
                            details = { entry ->
                                stringResource(R.string.score_melody_version_summary,
                                    stringResource(entry.profile.label()), entry.notation.meter,
                                    stringResource(entry.notation.quantization.label()))
                            },
                            onDismiss = { versionsOpen = false },
                            onChange = { change -> viewModel.changeSavedVersions(supportedSong, change) },
                        )
                        if (saveOpen && ready.draft) AnalysisVersionNameDialog(
                            title = R.string.score_version_save_new,
                            onDismiss = { saveOpen = false },
                            onSave = {
                                saveOpen = false
                                viewModel.saveDraft(supportedSong, it)
                            },
                        )
                    }
                    if (ready.score.piano) {
                        val versions = pianoSong?.versions
                        val active = versions?.active
                        if (active != null) {
                            TextButton(
                                enabled = !ready.updating && !exporting,
                                onClick = { versionsOpen = true },
                                modifier = Modifier.padding(horizontal = 12.dp),
                            ) { Text(stringResource(R.string.score_version_active_name, active.displayName()), maxLines = 1) }
                            if (versionsOpen) AnalysisVersionsDialog(
                                versions = versions,
                                details = { notation ->
                                    val meter = if (notation.compound) "6/8" else "${notation.meter}/4"
                                    val bpm = notation.bpm?.toString() ?: stringResource(R.string.piano_auto)
                                    "$meter · $bpm BPM · ${notation.offsetMs} ms · ${stringResource(notation.quantization.label())}"
                                },
                                onDismiss = { versionsOpen = false },
                                onChange = { viewModel.changePianoVersions(supportedSong, it) },
                            )
                        }
                    }
                    if (ready.failed) {
                        Text(
                            stringResource(R.string.score_version_operation_failed),
                            modifier = Modifier.padding(horizontal = 20.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (ready.updating || exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (originalAudio) {
                        Text(
                            stringResource(if (ready.score.piano) R.string.piano_draft else R.string.original_score_draft),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (auditions.isEmpty()) {
                        val message = if (originalAudio) R.string.original_score_no_notes else R.string.melody_score_no_notes
                        Text(
                            stringResource(message),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        Text(
                            stringResource(if (midi.loading) R.string.score_midi_loading else R.string.score_midi_audition),
                            modifier = Modifier.padding(horizontal = 20.dp),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        FlowRow(
                            modifier = Modifier.padding(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (mode in auditions) {
                                val label = stringResource(if (ready.score.piano) R.string.piano_solo else mode.label())
                                val playingMode = midi.mode == mode && midi.playing
                                FilterChip(
                                    selected = midi.mode == mode,
                                    enabled = !ready.updating && !midi.loading,
                                    onClick = {
                                        val originalIndex = ready.score.measures.binarySearchBy(
                                            if (current == null) 0L else playbackPosition.value, selector = MelodyMeasure::startMs,
                                        )
                                        val index = if (midi.mode != null) midi.measureIndex
                                            else if (originalIndex >= 0) originalIndex else (-originalIndex - 2).coerceAtLeast(0)
                                        midi.toggle(ready.score, mode, index, pattern, transpose)
                                    },
                                    label = { Text(label) },
                                    leadingIcon = {
                                        Icon(
                                            if (playingMode) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            stringResource(if (playingMode) R.string.score_midi_pause else R.string.score_midi_play, label),
                                        )
                                    },
                                )
                            }
                        }
                    }
                    if (ScoreAudition.ACCOMPANIMENT in auditions) {
                        FlowRow(
                            modifier = Modifier.padding(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (option in AccompanimentPattern.entries) {
                                FilterChip(
                                    selected = option == pattern,
                                    enabled = !ready.updating,
                                    onClick = {
                                        if (pattern != option) {
                                            pattern = option
                                            midi.updateArrangement(ready.score, pattern, transpose)
                                        }
                                    },
                                    label = { Text(stringResource(option.label())) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(enabled = transpose > -12 && !ready.updating, onClick = {
                                transpose--
                                midi.updateArrangement(ready.score, pattern, transpose)
                            }) { Icon(Icons.Rounded.Remove, stringResource(R.string.chord_progression_transpose_down)) }
                            Text(stringResource(R.string.score_midi_transpose, transpose))
                            IconButton(enabled = transpose < 12 && !ready.updating, onClick = {
                                transpose++
                                midi.updateArrangement(ready.score, pattern, transpose)
                            }) { Icon(Icons.Rounded.Add, stringResource(R.string.chord_progression_transpose_up)) }
                        }
                    }
                    MelodyScorePreview(
                        score = ready.score,
                        playingSong = current != null || midi.mode != null,
                        jumpLabel = if (midi.mode != null) R.string.score_midi_play_bar else R.string.melody_score_play_measure,
                        positionMs = {
                            if (midi.mode != null) ready.score.measures.getOrNull(midi.measureIndex)?.startMs ?: 0L
                            else playbackPosition.value
                        },
                        onJump = { time ->
                            if (midi.mode != null) {
                                val index = ready.score.measures.binarySearchBy(time, selector = MelodyMeasure::startMs)
                                if (index >= 0) midi.seek(ready.score, index)
                            } else if (current != null) playerViewModel.jumpToChord(songId, time)
                            else playerViewModel.playSongAtPosition(supportedSong, time, expandPlayer = false)
                        },
                    )
                    if (adjusting) BeatGridDialog(
                        ready = ready,
                        onDismiss = { adjusting = false },
                        onApply = { notation ->
                            if (ready.score.piano && ready.result.notation != notation) {
                                viewModel.changePianoVersions(supportedSong) { it.add(notation) }
                            } else viewModel.changeNotation(notation)
                            adjusting = false
                        },
                    )
                }
                state == MelodyScoreState.Choose -> ScoreStatus {
                    if (originalAudio) Text(stringResource(R.string.piano_choose))
                    else Button(onClick = { viewModel.generate(supportedSong) }) {
                        Text(stringResource(R.string.score_generate_melody))
                    }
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
                !originalAudio && stemState == null -> ScoreStatus { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                runningStem != null && (stemPath == null || state == MelodyScoreState.NeedsStems) -> ScoreStatus {
                    StemProgress(runningStem) { separation.cancel(supportedSong) }
                }
                stemState != null && (stemPath == null || state == MelodyScoreState.NeedsStems) -> ScoreStatus {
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
                piano == true && (state == MelodyScoreState.NeedsModel || state == MelodyScoreState.ModelImportFailed) -> ScoreStatus {
                    if (state == MelodyScoreState.ModelImportFailed) {
                        Text(stringResource(R.string.piano_import_failed), color = MaterialTheme.colorScheme.error)
                    }
                    Text(stringResource(R.string.piano_import_hint))
                    Button(onClick = { originalModelPicker.launch(arrayOf("*/*")) }) {
                        Text(stringResource(R.string.piano_import))
                    }
                }
                state == MelodyScoreState.NeedsModel || state == MelodyScoreState.ModelImportFailed ||
                    state == MelodyScoreState.ModelDownloadFailed -> ScoreStatus {
                    val error = when (state) {
                        MelodyScoreState.ModelImportFailed ->
                            if (viewModel.usingPolyphonicModel) R.string.original_score_model_failed else R.string.melody_score_model_failed
                        MelodyScoreState.ModelDownloadFailed ->
                            if (viewModel.usingPolyphonicModel) R.string.original_score_model_download_failed else R.string.melody_score_model_download_failed
                        else -> null
                    }
                    if (error != null) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                    Text(stringResource(if (viewModel.usingPolyphonicModel) R.string.original_score_needs_model else R.string.melody_score_needs_model))
                    Button(onClick = { viewModel.downloadModel(supportedSong) }) {
                        val label = if (state == MelodyScoreState.ModelDownloadFailed) R.string.stem_retry
                            else R.string.melody_score_download_model
                        Text(stringResource(label))
                    }
                    TextButton(onClick = {
                        if (viewModel.usingPolyphonicModel) originalModelPicker.launch(arrayOf("*/*")) else modelPicker.launch(null)
                    }) {
                        Text(stringResource(if (viewModel.usingPolyphonicModel) R.string.original_score_select_model else R.string.stem_model_select))
                    }
                    val modelLinkFailure = if (viewModel.usingPolyphonicModel) R.string.original_score_model_link_failed else R.string.melody_score_model_link_failed
                    TextButton(onClick = {
                        try {
                            uriHandler.openUri(if (viewModel.usingPolyphonicModel) BASIC_PITCH_URL else GAME_RELEASE_URL)
                        } catch (_: IllegalArgumentException) {
                            playerViewModel.sendToast(context.getString(modelLinkFailure))
                        } catch (_: ActivityNotFoundException) {
                            playerViewModel.sendToast(context.getString(modelLinkFailure))
                        }
                    }) { Text(stringResource(if (viewModel.usingPolyphonicModel) R.string.original_score_model_link else R.string.melody_score_model_link)) }
                }
                state == MelodyScoreState.AudioTooLong -> ScoreStatus {
                    Text(stringResource(R.string.melody_score_audio_too_long))
                }
                state == MelodyScoreState.Failed || state == MelodyScoreState.Cancelled -> ScoreStatus {
                    val cancelled = state == MelodyScoreState.Cancelled
                    val message = when {
                        cancelled -> R.string.melody_score_cancelled
                        originalAudio -> R.string.original_score_failed
                        else -> R.string.melody_score_failed
                    }
                    Text(stringResource(message))
                    Button(onClick = { viewModel.load(supportedSong) }) {
                        Text(stringResource(if (cancelled) R.string.melody_score_generate else R.string.chord_progression_retry))
                    }
                }
                else -> ScoreStatus { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
            if (!originalAudio && ready == null && !working && state != MelodyScoreState.Preparing && supportedSong != null) {
                FlowRow(Modifier.padding(horizontal = 12.dp)) {
                    if (available != null) {
                        TextButton(onClick = viewModel::openAvailable) {
                            Text(stringResource(R.string.score_open_available))
                        }
                    }
                    if (onOpenChords != null) {
                        TextButton(onClick = { onOpenChords(supportedSong.id) }) {
                            Text(stringResource(R.string.chord_progression_title))
                        }
                    }
                }
            }
        }
    }
}

private fun AccompanimentPattern.label(): Int = when (this) {
    AccompanimentPattern.BLOCK -> R.string.score_pattern_block
    AccompanimentPattern.BASS_CHORD -> R.string.score_pattern_bass_chord
    AccompanimentPattern.ARPEGGIO -> R.string.score_pattern_arpeggio
}

private fun ScoreAudition.label(): Int = when (this) {
    ScoreAudition.MELODY -> R.string.score_part_melody
    ScoreAudition.ACCOMPANIMENT -> R.string.score_part_accompaniment
    ScoreAudition.ENSEMBLE -> R.string.score_part_ensemble
    ScoreAudition.ORIGINAL -> R.string.original_score_title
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
private fun VocalProfileDialog(
    initial: VocalNoteProfile,
    onDismiss: () -> Unit,
    onApply: (VocalNoteProfile) -> Unit,
) {
    var profile by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.score_profile_regenerate)) },
        text = {
            Column {
                Text(stringResource(R.string.score_profile_description))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (value in VocalNoteProfile.entries) {
                        FilterChip(
                            selected = profile == value,
                            onClick = { profile = value },
                            label = { Text(stringResource(value.label())) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(profile) }) { Text(stringResource(R.string.score_version_preview)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.stem_cancel)) } },
    )
}

private fun VocalNoteProfile.label(): Int = when (this) {
    VocalNoteProfile.CLEAN -> R.string.score_profile_clean
    VocalNoteProfile.STANDARD -> R.string.score_profile_standard
    VocalNoteProfile.DETAILED -> R.string.score_profile_detailed
}

private fun MelodyQuantization.label(): Int = when (this) {
    MelodyQuantization.SIXTEENTH -> R.string.score_notation_sixteenth
    MelodyQuantization.EIGHTH -> R.string.score_notation_eighth
}

@Composable
private fun BeatGridDialog(
    ready: MelodyScoreState.Ready,
    onDismiss: () -> Unit,
    onApply: (MelodyNotation) -> Unit,
) {
    val notation = ready.result.notation
    var meter by rememberSaveable { mutableIntStateOf(notation.meter) }
    var downbeat by rememberSaveable { mutableIntStateOf(notation.downbeat) }
    var beatOffset by rememberSaveable { mutableIntStateOf(notation.offsetMs) }
    var quantization by rememberSaveable { mutableStateOf(notation.quantization) }
    var triplets by rememberSaveable { mutableStateOf(notation.detectTriplets) }
    val solo = ready.score.piano
    var tempo by rememberSaveable { mutableStateOf(notation.bpm?.toString().orEmpty()) }
    var compound by rememberSaveable { mutableStateOf(notation.compound) }
    var pedal by rememberSaveable { mutableStateOf(notation.pedal) }
    var upper by rememberSaveable { mutableStateOf(notation.upper) }
    var lower by rememberSaveable { mutableStateOf(notation.lower) }
    val valid = tempo.isEmpty() || (tempo.toIntOrNull() ?: 0) in 30..300
    val settings = MelodyNotation(meter, downbeat, beatOffset, quantization, triplets,
        tempo.toIntOrNull()?.takeIf { valid }, pedal, compound, upper, lower)
    val firstBeat = if (solo) pianoGrid(ready.input, settings).getOrNull(downbeat) ?: 0L
        else (ready.input.beatsMs.getOrNull(downbeat) ?: 0L) + beatOffset
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.melody_score_adjust_grid)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(stringResource(R.string.melody_score_meter))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (value in 2..4) {
                        FilterChip(
                            selected = value == meter && !compound,
                            onClick = {
                                compound = false
                                meter = value
                                downbeat = downbeat.coerceAtMost(value - 1)
                            },
                            label = { Text(stringResource(R.string.melody_score_meter_value, value)) },
                        )
                    }
                    if (solo) FilterChip(
                        selected = compound,
                        onClick = {
                            meter = 3
                            downbeat = minOf(downbeat, 2)
                            compound = true
                        },
                        label = { Text("6/8") },
                    )
                }
                if (solo) OutlinedTextField(
                    value = tempo,
                    onValueChange = { if (it.length <= 3 && it.all(Char::isDigit)) tempo = it },
                    singleLine = true,
                    isError = !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(stringResource(R.string.piano_tempo)) },
                    placeholder = {
                        val beats = ready.input.beatsMs
                        val estimate = 60000L * (beats.size - 1) / (beats.last() - beats.first())
                        Text("${stringResource(R.string.piano_auto)} · $estimate BPM")
                    },
                )
                Text(stringResource(R.string.melody_score_downbeat))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = downbeat > 0, onClick = { downbeat-- }) {
                        Icon(Icons.Rounded.Remove, stringResource(R.string.melody_score_shift_earlier))
                    }
                    Text(formatMelodyTime(firstBeat.coerceAtLeast(0)), style = MaterialTheme.typography.titleSmall)
                    IconButton(
                        enabled = downbeat < meter - 1 && downbeat + 1 < ready.input.beatsMs.size,
                        onClick = { downbeat++ },
                    ) {
                        Icon(Icons.Rounded.Add, stringResource(R.string.melody_score_shift_later))
                    }
                }
                Text(stringResource(R.string.original_score_grid_offset))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = beatOffset > -500, onClick = { beatOffset -= 25 }) {
                        Icon(Icons.Rounded.Remove, stringResource(R.string.original_score_grid_earlier))
                    }
                    Text(stringResource(R.string.original_score_grid_offset_value, beatOffset))
                    IconButton(enabled = beatOffset < 500, onClick = { beatOffset += 25 }) {
                        Icon(Icons.Rounded.Add, stringResource(R.string.original_score_grid_later))
                    }
                }
                if (solo) {
                    FilterChip(selected = pedal, onClick = { pedal = !pedal },
                        label = { Text(stringResource(R.string.piano_pedals)) })
                    for (top in listOf(true, false)) {
                        Text(stringResource(if (top) R.string.piano_upper else R.string.piano_lower))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (clef in listOf(null, MelodyClef.TREBLE, MelodyClef.BASS)) {
                                FilterChip(
                                    selected = clef == (if (top) upper else lower),
                                    onClick = { if (top) upper = clef else lower = clef },
                                    label = {
                                        Text(stringResource(when (clef) {
                                            null -> R.string.piano_auto
                                            MelodyClef.TREBLE -> R.string.piano_treble
                                            MelodyClef.BASS -> R.string.piano_bass
                                        }))
                                    },
                                )
                            }
                        }
                    }
                }
                if (!ready.input.originalAudio || solo) {
                    Text(stringResource(R.string.score_notation_quantization))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (value in MelodyQuantization.entries) {
                            FilterChip(
                                selected = quantization == value,
                                onClick = { quantization = value },
                                label = { Text(stringResource(value.label())) },
                            )
                        }
                    }
                    FilterChip(
                        enabled = !compound,
                        selected = triplets && !compound,
                        onClick = { triplets = !triplets },
                        label = { Text(stringResource(R.string.score_notation_triplets)) },
                    )
                }
                TextButton(onClick = {
                    meter = ready.input.beatsPerBar
                    downbeat = ready.input.downbeatIndex
                    beatOffset = 0
                    quantization = MelodyQuantization.SIXTEENTH
                    triplets = true
                    tempo = ""
                    compound = false
                    pedal = true
                    upper = null
                    lower = null
                }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(stringResource(R.string.melody_score_reset_grid))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onApply(settings) }) {
                Text(stringResource(when {
                    solo -> R.string.score_version_save_new
                    ready.input.originalAudio -> R.string.chord_progression_save
                    else -> R.string.score_version_preview
                }))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.stem_cancel)) }
        },
    )
}

internal fun formatMelodyTime(positionMs: Long): String = String.format(
    Locale.getDefault(), "%d:%02d.%03d", positionMs / 60_000, positionMs / 1_000 % 60, positionMs % 1_000,
)
