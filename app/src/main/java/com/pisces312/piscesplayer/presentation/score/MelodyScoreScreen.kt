package com.pisces312.piscesplayer.presentation.score

import android.content.ActivityNotFoundException
import android.os.SystemClock
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.pisces312.piscesplayer.presentation.components.failureLabelRes
import com.pisces312.piscesplayer.presentation.components.AnalysisVersionNameDialog
import com.pisces312.piscesplayer.data.score.BASIC_PITCH_MODEL_DOWNLOAD_URL
import com.pisces312.piscesplayer.data.score.GAME_MODEL_ZIP_URL
import com.pisces312.piscesplayer.data.score.PIANO_ZIP_URL
import com.pisces312.piscesplayer.presentation.components.CopyDownloadLinkButton
import com.pisces312.piscesplayer.presentation.components.StemModelSetupDialog
import com.pisces312.piscesplayer.presentation.components.StemProgress
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import io.github.pisces312.music.score.AccompanimentPattern
import io.github.pisces312.music.score.MelodyScore
import io.github.pisces312.music.score.ScoreAudition
import io.github.pisces312.music.score.measureIndexAt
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
    val titleRes = when {
        piano == true || viewModel.entryPianoMode == true -> R.string.piano_solo
        originalAudio -> R.string.original_score_title
        else -> R.string.melody_score_title
    }
    val pianoThreads by viewModel.pianoThreads.collectAsStateWithLifecycle()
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
            pauseOriginal = playerViewModel::pauseForForegroundAudioTool,
            onError = { playerViewModel.sendToast(midiError) },
        )
    }
    var selection by rememberSaveable(songId) { mutableStateOf<ScoreAudition?>(null) }
    var anchorMs by rememberSaveable(songId) { mutableStateOf<Long?>(null) }
    var pattern by rememberSaveable(songId) { mutableStateOf(AccompanimentPattern.BLOCK) }
    var transpose by rememberSaveable(songId) { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    var viewportTime by rememberSaveable(songId) { mutableLongStateOf(-1L) }
    var viewportOffset by rememberSaveable(songId) { mutableIntStateOf(0) }
    var displayedScore by remember(songId) { mutableStateOf<MelodyScore?>(null) }

    fun position(): Long = when {
        midi.mode != null -> midi.currentPosition()
        anchorMs != null -> requireNotNull(anchorMs)
        current != null -> playbackPosition.value
        else -> 0L
    }

    fun captureViewport(score: MelodyScore) {
        viewportTime = score.measures.getOrNull(listState.firstVisibleItemIndex)?.startMs ?: -1L
        viewportOffset = listState.firstVisibleItemScrollOffset
    }

    LifecycleStartEffect(midi) {
        onStopOrDispose {
            if (midi.mode != null) anchorMs = midi.currentPosition()
            midi.stop()
        }
    }
    LaunchedEffect(playback.isPlaying, current != null) {
        if (playback.isPlaying && (current != null || midi.mode != null)) {
            midi.stop()
            selection = null
            anchorMs = null
        }
    }
    val score = ready?.score
    LaunchedEffect(score, ready?.updating) {
        val previous = displayedScore
        if (score == null) {
            if (midi.mode != null) anchorMs = midi.currentPosition()
            midi.stop()
            return@LaunchedEffect
        }
        val audition = selection
        if (audition != null && audition !in auditions) {
            if (midi.mode != null) anchorMs = midi.currentPosition()
            midi.stop()
            selection = null
        } else if (previous != null && midi.mode != null && audition != null && previous != score) {
            midi.prepare(score, audition, midi.currentPosition(), midi.wantsPlayback, pattern, transpose)
        }
        displayedScore = score
        if (viewportTime >= 0L && !ready.updating) {
            listState.scrollToItem(score.measureIndexAt(viewportTime), viewportOffset)
            viewportTime = -1L
        }
    }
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
    var exportWithAccompaniment by remember(songId) { mutableStateOf(false) }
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
    val midiPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/midi"),
    ) { uri ->
        if (song != null && uri != null) {
            viewModel.exportMidi(uri, song.title, exportWithAccompaniment, pattern, transpose) { saved ->
                val message = if (saved) R.string.melody_score_midi_exported else R.string.melody_score_midi_export_failed
                playerViewModel.sendToast(context.getString(message))
            }
        }
    }

    var settingsOpen by remember(songId) { mutableStateOf(false) }
    var exportMenuOpen by remember(songId) { mutableStateOf(false) }
    var retranscribeOpen by rememberSaveable(songId) { mutableStateOf(false) }
    var saveOpen by rememberSaveable(songId) { mutableStateOf(false) }
    LaunchedEffect(ready != null) {
        if (ready == null) {
            settingsOpen = false
            exportMenuOpen = false
            retranscribeOpen = false
            saveOpen = false
        }
    }
    val actionsEnabled = supportedSong != null && ready?.updating == false
    val exportTitle = stringResource(titleRes)
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val songTitle = song?.title?.takeIf { it.isNotBlank() }
                    Column {
                        Text(songTitle ?: exportTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (songTitle != null) {
                            Text(exportTitle, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.chord_progression_back))
                    }
                },
                actions = {
                    if (ready != null && supportedSong != null) {
                        IconButton(enabled = actionsEnabled && !exporting, onClick = { settingsOpen = true }) {
                            Icon(Icons.Rounded.Settings, stringResource(R.string.score_settings_title))
                        }
                        Box {
                            IconButton(enabled = actionsEnabled && !exporting, onClick = { exportMenuOpen = true }) {
                                Icon(Icons.Rounded.MoreVert, stringResource(R.string.score_more_actions))
                            }
                            DropdownMenu(expanded = exportMenuOpen, onDismissRequest = { exportMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.melody_score_export)) },
                                    onClick = {
                                        exportMenuOpen = false
                                        xmlPicker.launch(scoreExportFileName(
                                            supportedSong.title, exportTitle, ready, originalAudio, "musicxml",
                                        ))
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.melody_score_export_midi)) },
                                    onClick = {
                                        exportMenuOpen = false
                                        exportWithAccompaniment = false
                                        midiPicker.launch(scoreExportFileName(
                                            supportedSong.title, exportTitle, ready, originalAudio, "mid",
                                        ))
                                    },
                                )
                                if (ScoreAudition.ENSEMBLE in ready.score.auditions()) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.melody_score_export_midi_ensemble)) },
                                        onClick = {
                                            exportMenuOpen = false
                                            exportWithAccompaniment = true
                                            midiPicker.launch(scoreExportFileName(
                                                supportedSong.title, exportTitle, ready, originalAudio, "mid",
                                                withAccompaniment = true,
                                            ))
                                        },
                                    )
                                }
                                if (ready.score.piano) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.piano_retranscribe)) },
                                        onClick = {
                                            exportMenuOpen = false
                                            retranscribeOpen = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (supportedSong != null) {
                val selectedSource = selection?.takeIf(auditions::contains)
                ScorePlaybackBar(
                    auditions = auditions,
                    selection = selectedSource,
                    playing = if (selectedSource == null) current != null && playback.isPlaying else midi.playing,
                    loading = selectedSource != null && midi.loading,
                    enabled = ready?.updating != true,
                    onToggle = {
                        if (selectedSource != null && score != null) {
                            midi.toggle(score, selectedSource, position(), pattern, transpose)
                        } else {
                            val resume = anchorMs
                            anchorMs = null
                            if (current != null && resume == null) playerViewModel.toggleChordPlayback(songId)
                            else playerViewModel.playSongAtPosition(supportedSong, resume ?: 0L, expandPlayer = false)
                        }
                    },
                    onSelect = { source ->
                        if (source != selectedSource && score != null) {
                            val from = position()
                            val wasPlaying = if (selectedSource == null) current != null && playback.isPlaying else midi.wantsPlayback
                            selection = source
                            anchorMs = from
                            if (source == null) {
                                midi.stop()
                                if (wasPlaying) {
                                    anchorMs = null
                                    playerViewModel.playSongAtPosition(supportedSong, from, expandPlayer = false)
                                }
                            } else if (wasPlaying) {
                                midi.prepare(score, source, from, play = true, pattern, transpose)
                            } else {
                                midi.stop()
                            }
                        }
                    },
                )
            }
            if (originalAudio && viewModel.entryPianoMode == null && supportedSong != null && !working && state != MelodyScoreState.Preparing) {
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
                    val notation = ready.score
                    if (retranscribeOpen && ready.score.piano) {
                        var selectedThreads by rememberSaveable { mutableIntStateOf(pianoThreads) }
                        AlertDialog(
                            onDismissRequest = { retranscribeOpen = false },
                            title = { Text(stringResource(R.string.piano_retranscribe)) },
                            text = {
                                Column {
                                    PianoThreadPicker(selectedThreads, viewModel.pianoThreadOptions) { selectedThreads = it }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    retranscribeOpen = false
                                    captureViewport(notation)
                                    viewModel.setPianoThreads(selectedThreads)
                                    viewModel.generatePiano(supportedSong)
                                }) { Text(stringResource(R.string.melody_score_generate)) }
                            },
                            dismissButton = {
                                TextButton(onClick = { retranscribeOpen = false }) { Text(stringResource(R.string.stem_cancel)) }
                            },
                        )
                    }
                    val selectedSource = selection?.takeIf(auditions::contains)
                    val following = if (selectedSource == null) current != null && playback.isPlaying else midi.playing
                    if (ready.draft) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                            TextButton(enabled = actionsEnabled && !exporting, onClick = { saveOpen = true }) {
                                Text(stringResource(R.string.score_version_save_new))
                            }
                            TextButton(enabled = actionsEnabled && !exporting, onClick = {
                                captureViewport(notation)
                                viewModel.discardDraft(supportedSong)
                            }) { Text(stringResource(R.string.score_version_discard_draft)) }
                        }
                        if (saveOpen) AnalysisVersionNameDialog(
                            title = R.string.score_version_save_new,
                            onDismiss = { saveOpen = false },
                            onSave = {
                                saveOpen = false
                                viewModel.saveDraft(supportedSong, it)
                            },
                        )
                    }
                    if (ready.failed || auditions.isEmpty()) {
                        Text(
                            stringResource(when {
                                ready.failed -> R.string.score_version_operation_failed
                                originalAudio -> R.string.original_score_no_notes
                                else -> R.string.melody_score_no_notes
                            }),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ready.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (ready.updating || exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
                    MelodyScorePreview(
                        score = notation,
                        listState = listState,
                        playingSong = true,
                        followPlayback = following && !ready.updating,
                        modifier = Modifier.weight(1f),
                        jumpLabel = if (selectedSource != null) R.string.score_midi_play_bar else R.string.melody_score_play_measure,
                        positionMs = {
                            if (midi.mode != null) midi.positionMs else anchorMs ?: if (current != null) playbackPosition.value else 0L
                        },
                        onJump = { time ->
                            if (selectedSource != null) {
                                anchorMs = time
                                if (midi.mode != null) {
                                    midi.prepare(notation, selectedSource, time, midi.wantsPlayback, pattern, transpose)
                                }
                            } else {
                                anchorMs = null
                                if (current != null) playerViewModel.jumpToChord(songId, time)
                                else playerViewModel.playSongAtPosition(supportedSong, time, expandPlayer = false)
                            }
                        },
                    )
                    if (settingsOpen) ScoreSettingsSheet(
                        ready = ready,
                        versions = catalog?.versions,
                        pianoVersions = pianoSong?.versions,
                        hasMidi = auditions.isNotEmpty(),
                        hasAccompaniment = ScoreAudition.ACCOMPANIMENT in auditions,
                        pattern = pattern,
                        transpose = transpose,
                        onArrangementChange = { nextPattern, nextTranspose ->
                            pattern = nextPattern
                            transpose = nextTranspose
                            midi.updateArrangement(notation, pattern, transpose)
                        },
                        onNotation = {
                            settingsOpen = false
                            if (it != ready.result.notation) {
                                captureViewport(notation)
                                if (ready.score.piano) viewModel.changePianoVersions(supportedSong) { versions -> versions.add(it) }
                                else viewModel.changeNotation(it)
                            }
                        },
                        onRegenerate = {
                            settingsOpen = false
                            captureViewport(notation)
                            viewModel.regenerate(supportedSong, it)
                        },
                        onPianoStyle = { reading ->
                            settingsOpen = false
                            captureViewport(notation)
                            viewModel.changePianoVersions(supportedSong) { versions ->
                                val existing = versions.entries.firstOrNull { it.result.sightReading == reading }
                                if (existing != null) versions.select(existing.id)
                                else versions.add(ready.result.notation.copy(
                                    sightReading = reading, pedal = !reading, detectTriplets = !reading,
                                ))
                            }
                        },
                        onVersionsChange = {
                            captureViewport(notation)
                            viewModel.changeSavedVersions(supportedSong, it)
                        },
                        onPianoVersionsChange = {
                            captureViewport(notation)
                            viewModel.changePianoVersions(supportedSong, it)
                        },
                        onOpenChords = onOpenChords?.let { open ->
                            {
                                settingsOpen = false
                                captureViewport(notation)
                                open(songId)
                            }
                        },
                        onDismiss = { settingsOpen = false },
                    )
                }
                state == MelodyScoreState.Choose -> ScoreStatus {
                    when {
                        piano == true -> {
                            PianoThreadPicker(pianoThreads, viewModel.pianoThreadOptions, viewModel::setPianoThreads)
                            Button(onClick = { viewModel.generatePiano(supportedSong) }) {
                                Text(stringResource(R.string.melody_score_generate))
                            }
                        }
                        originalAudio -> Text(stringResource(R.string.piano_choose))
                        else -> Button(onClick = { viewModel.generate(supportedSong) }) {
                            Text(stringResource(R.string.score_generate_melody))
                        }
                    }
                }
                state is MelodyScoreState.Working -> {
                    val work = state as MelodyScoreState.Working
                    ScoreStatus {
                        Text(stringResource(work.label))
                        val progress = work.progress
                        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        if (work.label == R.string.piano_inference) PianoTimeEstimate(work.estimatedFinishMs)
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
                        failed -> stemState.task.failureLabelRes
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
                piano == true && (state == MelodyScoreState.NeedsModel || state == MelodyScoreState.ModelImportFailed ||
                    state == MelodyScoreState.ModelDownloadFailed) -> ScoreStatus {
                    val error = when (state) {
                        MelodyScoreState.ModelImportFailed -> R.string.piano_import_failed
                        MelodyScoreState.ModelDownloadFailed -> R.string.piano_download_failed
                        else -> null
                    }
                    if (error != null) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.piano_model_hint))
                    Button(onClick = { viewModel.downloadModel(supportedSong) }) {
                        Text(stringResource(if (state == MelodyScoreState.ModelDownloadFailed) R.string.stem_retry
                            else R.string.piano_download))
                    }
                    CopyDownloadLinkButton(PIANO_ZIP_URL)
                    TextButton(onClick = { originalModelPicker.launch(arrayOf("*/*")) }) {
                        Text(stringResource(R.string.piano_import))
                    }
                    if (available != null) {
                        TextButton(onClick = viewModel::openAvailable) {
                            Text(stringResource(R.string.score_open_available))
                        }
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
                    CopyDownloadLinkButton(if (viewModel.usingPolyphonicModel) BASIC_PITCH_MODEL_DOWNLOAD_URL else GAME_MODEL_ZIP_URL)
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
                    if (piano == true) {
                        PianoThreadPicker(pianoThreads, viewModel.pianoThreadOptions, viewModel::setPianoThreads)
                    }
                    Button(onClick = {
                        if (piano == true) viewModel.generatePiano(supportedSong) else viewModel.load(supportedSong)
                    }) {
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

@Composable
private fun PianoThreadPicker(selected: Int, options: IntRange, onSelect: (Int) -> Unit) {
    Text(stringResource(R.string.piano_cpu_threads), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (threads in options) {
            FilterChip(
                selected = selected == threads,
                onClick = { onSelect(threads) },
                label = { Text(stringResource(R.string.piano_cpu_threads_count, threads)) },
            )
        }
    }
}

@Composable
private fun PianoTimeEstimate(deadlineMs: Long?) {
    fun remainingSeconds(): Long? = deadlineMs?.let { (it - SystemClock.elapsedRealtime() + 999) / 1_000 }
    val remaining by produceState(remainingSeconds(), deadlineMs) {
        value = remainingSeconds()
        while ((value ?: 0) > 0) {
            delay(1_000)
            value = remainingSeconds()
        }
    }
    val seconds = remaining
    Text(
        if (seconds != null && seconds > 0) {
            stringResource(R.string.piano_remaining_time, DateUtils.formatElapsedTime(seconds))
        } else stringResource(R.string.piano_estimating_time),
        style = MaterialTheme.typography.bodyMedium,
    )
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


internal fun formatMelodyTime(positionMs: Long): String = String.format(
    Locale.getDefault(), "%d:%02d.%03d", positionMs / 60_000, positionMs / 1_000 % 60, positionMs % 1_000,
)

private val EXPORT_UNSAFE_CHARS = Regex("""[\p{Cntrl}/\\:*?"<>|]""")

internal fun scoreExportFileName(
    songTitle: String,
    fallbackTitle: String,
    ready: MelodyScoreState.Ready,
    originalAudio: Boolean,
    extension: String,
    withAccompaniment: Boolean = false,
): String {
    val base = songTitle.replace(EXPORT_UNSAFE_CHARS, "_").take(80).trim('.', ' ').ifBlank { fallbackTitle }
    val suffix = when {
        ready.result.notation.sightReading -> "-piano-sight-reading"
        ready.score.piano -> "-piano"
        originalAudio -> "-original"
        withAccompaniment -> "-ensemble"
        else -> ""
    }
    return "$base$suffix.$extension"
}
