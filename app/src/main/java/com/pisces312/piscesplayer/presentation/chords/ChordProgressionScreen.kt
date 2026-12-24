package com.pisces312.piscesplayer.presentation.chords

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.chords.ChordAnalysisMethod
import com.pisces312.piscesplayer.data.chords.ChordMiniSmoothing
import com.pisces312.piscesplayer.data.chords.ChordAnalysisSettings
import com.pisces312.piscesplayer.data.chords.ChordAnalysisSource
import com.pisces312.piscesplayer.data.chords.ChordChangeRate
import com.pisces312.piscesplayer.data.chords.ChordClip
import com.pisces312.piscesplayer.data.chords.ChordLibraryPhase
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.data.chords.chordClipStartingAt
import com.pisces312.piscesplayer.presentation.components.AnalysisVersionNameDialog
import com.pisces312.piscesplayer.presentation.components.AnalysisVersionsDialog
import com.pisces312.piscesplayer.presentation.components.displayName
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import io.github.pisces312.music.score.ChordSymbol
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChordProgressionScreen(
    songId: String,
    playerViewModel: PlayerViewModel,
    viewModel: ChordProgressionViewModel,
    onBack: () -> Unit,
) {
    val playback by playerViewModel.stablePlayerState.collectAsStateWithLifecycle()
    val position = playerViewModel.currentPlaybackPosition.collectAsStateWithLifecycle()
    val observedSong by remember(songId) { playerViewModel.observeSong(songId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val current = playback.currentSong?.takeIf { it.id == songId }
    var openingSong by remember(songId) { mutableStateOf(current) }
    val song = observedSong ?: current ?: openingSong
    LaunchedEffect(current) { if (current != null) openingSong = current }
    LaunchedEffect(songId) { playerViewModel.restoreChordOriginal(songId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val modelDownload by viewModel.modelDownload.collectAsStateWithLifecycle()
    val library by viewModel.libraryAnalysis.state.collectAsStateWithLifecycle()
    val trackPlayhead = current != null && state is ChordProgressionState.Ready
    LifecycleStartEffect(trackPlayhead) {
        if (trackPlayhead) playerViewModel.setChordTimelineMounted(true)
        onStopOrDispose {
            if (trackPlayhead) playerViewModel.setChordTimelineMounted(false)
        }
    }
    val canAnalyze = song?.let(playerViewModel.stemSeparation::supports) == true
    var transpose by rememberSaveable(songId) { mutableIntStateOf(0) }
    var settingsOpen by rememberSaveable(songId) { mutableStateOf(false) }
    var offeredFirstAnalysis by rememberSaveable(songId) { mutableStateOf(false) }
    var versionsOpen by rememberSaveable(songId) { mutableStateOf(false) }
    var saveOpen by rememberSaveable(songId) { mutableStateOf(false) }
    var libraryOpen by rememberSaveable(songId) { mutableStateOf(false) }

    LaunchedEffect(song?.contentUriString, song?.dateModified) {
        if (song != null && canAnalyze) viewModel.load(song)
    }
    LaunchedEffect(library.phase) {
        if (library.phase == ChordLibraryPhase.COMPLETE) viewModel.refreshVersions()
    }

    LaunchedEffect(song?.contentUriString, state) {
        val ready = state as? ChordProgressionState.Ready
        if (canAnalyze && ready != null && ready.result == null && !ready.analyzing && !offeredFirstAnalysis) {
            offeredFirstAnalysis = true
            settingsOpen = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.chord_progression_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.chord_progression_back))
                    }
                },
                actions = {
                    IconButton(onClick = { libraryOpen = true }) {
                        Icon(Icons.Rounded.LibraryMusic, stringResource(R.string.chord_library_analyze))
                    }
                    val playing = current != null && playback.isPlaying
                    IconButton(
                        enabled = canAnalyze,
                        onClick = {
                            if (current != null) playerViewModel.toggleChordPlayback(songId)
                            else if (song != null) playerViewModel.playSongAtPosition(song, 0L, expandPlayer = false)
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
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (song != null) {
                Text(
                    song.title,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!canAnalyze) {
                PanelMessage(stringResource(R.string.chord_progression_unavailable))
            } else {
                when (val result = state) {
                    ChordProgressionState.Loading -> {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(stringResource(R.string.chord_progression_analyzing))
                        }
                    }
                    ChordProgressionState.AudioTooLong -> PanelMessage(stringResource(R.string.chord_progression_audio_too_long))
                    ChordProgressionState.Failed -> PanelMessage(stringResource(R.string.chord_progression_failed)) {
                        TextButton(onClick = { viewModel.load(song) }) {
                            Text(stringResource(R.string.chord_progression_retry))
                        }
                    }
                    is ChordProgressionState.Ready -> {
                        val busy = result.saving || result.analyzing
                        val versions = result.chords.versions
                        val active = versions.active
                        val chordData = result.result
                        FlowRow(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TextButton(enabled = !busy && result.draft == null, onClick = { settingsOpen = true }) {
                                Text(stringResource(if (chordData == null) R.string.chord_analysis_start
                                    else R.string.chord_analysis_again))
                            }
                            if (active != null) {
                                TextButton(
                                    enabled = !busy && result.draft == null,
                                    onClick = {
                                        viewModel.refreshVersions()
                                        versionsOpen = true
                                    },
                                    modifier = Modifier.widthIn(max = 216.dp),
                                ) {
                                    Text(stringResource(R.string.score_version_active_name, active.displayName()), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        if (busy) {
                            val download = modelDownload
                            if (download != null && result.analyzing) {
                                LinearProgressIndicator(progress = { download }, modifier = Modifier.fillMaxWidth())
                                Text(
                                    stringResource(R.string.chord_analysis_model_downloading),
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            } else LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        result.analysisFailure?.let { failure ->
                            Text(
                                stringResource(if (failure == ChordAnalysisFailure.AUDIO_TOO_LONG)
                                    R.string.chord_progression_audio_too_long else R.string.chord_progression_failed),
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (result.analyzing) {
                            TextButton(onClick = viewModel::cancelAnalysis, modifier = Modifier.padding(horizontal = 12.dp)) {
                                Text(stringResource(R.string.stem_cancel))
                            }
                        }
                        if (result.draft != null) {
                            Text(
                                stringResource(R.string.chord_analysis_draft, stringResource(result.draft.settings.method.title())),
                                modifier = Modifier.padding(horizontal = 20.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            FlowRow(Modifier.padding(horizontal = 12.dp)) {
                                TextButton(enabled = !busy, onClick = { saveOpen = true }) {
                                    Text(stringResource(R.string.score_version_save_new))
                                }
                                TextButton(enabled = !busy, onClick = viewModel::discardDraft) {
                                    Text(stringResource(R.string.score_version_discard_draft))
                                }
                            }
                        }
                        if (chordData == null) {
                            PanelMessage(stringResource(if (result.saveFailed) R.string.chord_progression_failed else R.string.chord_analysis_empty))
                        } else {
                            ChordProgressionContent(
                                timeline = chordData.timeline,
                                playingSong = current != null,
                                positionMs = { position.value },
                                transpose = transpose,
                                onTranspose = { transpose = it },
                                saving = busy,
                                saveFailed = result.saveFailed,
                                onJump = { playerViewModel.jumpToChord(songId, it) },
                                onCorrect = viewModel::correct,
                                onFindMatches = viewModel::findMatches,
                            )
                        }
                        if (settingsOpen) ChordAnalysisDialog(
                            initial = chordData?.settings ?: ChordAnalysisSettings(method = ChordAnalysisMethod.CHORD_MINI),
                            hasChordMiniModel = viewModel.hasChordMiniModel(),
                            onDismiss = { settingsOpen = false },
                            onApply = { settings, name ->
                                settingsOpen = false
                                viewModel.regenerate(settings, name)
                            },
                        )
                        if (versionsOpen && active != null) AnalysisVersionsDialog(
                            versions = versions,
                            details = { entry ->
                                val source = stringResource(if (entry.timeline.fromAccompaniment)
                                    R.string.chord_progression_stems else R.string.chord_progression_mix)
                                val method = stringResource(entry.settings.method.title())
                                if (entry.settings.method == ChordAnalysisMethod.CHORD_MINI) {
                                    stringResource(R.string.chord_version_summary_model, method, source,
                                        stringResource(entry.settings.miniSmoothing.label()))
                                } else stringResource(
                                    R.string.chord_version_summary, method, source,
                                    stringResource(entry.settings.changeRate.label()),
                                )
                            },
                            onDismiss = { versionsOpen = false },
                            onChange = viewModel::changeVersions,
                        )
                        if (saveOpen && result.draft != null) AnalysisVersionNameDialog(
                            title = R.string.score_version_save_new,
                            initialName = stringResource(result.draft.settings.method.title()),
                            onDismiss = { saveOpen = false },
                            onSave = {
                                saveOpen = false
                                viewModel.saveDraft(it)
                            },
                        )
                    }
                }
            }
        }
    }

    search?.let { result ->
        val savedMessage = stringResource(R.string.toast_playlist_created)
        LaunchedEffect(result.saved) {
            if (result.saved) {
                viewModel.closeMatches()
                playerViewModel.sendToast(savedMessage)
            }
        }
        ChordMatchSheet(
            state = result,
            transpose = transpose,
            viewModel = viewModel,
            pauseOriginal = playerViewModel::pauseForForegroundAudioTool,
            onOpenLibrary = { libraryOpen = true },
        )
    }
    if (libraryOpen) {
        ChordLibraryAnalysisDialog(viewModel.libraryAnalysis, onDismiss = {
            libraryOpen = false
            viewModel.refreshVersions()
            if (search != null) viewModel.refreshMatches()
        })
    }
}

@Composable
private fun ChordAnalysisDialog(
    initial: ChordAnalysisSettings,
    hasChordMiniModel: Boolean,
    onDismiss: () -> Unit,
    onApply: (ChordAnalysisSettings, String) -> Unit,
) {
    var source by rememberSaveable { mutableStateOf(initial.source) }
    var rate by rememberSaveable { mutableStateOf(initial.changeRate) }
    var method by rememberSaveable { mutableStateOf(initial.method) }
    var smoothing by rememberSaveable { mutableStateOf(initial.miniSmoothing) }
    val usingModel = method == ChordAnalysisMethod.CHORD_MINI
    val needsDownload = usingModel && !hasChordMiniModel
    val names = ChordAnalysisMethod.entries.associateWith { stringResource(it.title()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chord_analysis_settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.chord_analysis_benchmark), style = MaterialTheme.typography.bodySmall)
                Column(Modifier.selectableGroup()) {
                    for (option in ChordAnalysisMethod.entries) {
                        ListItem(
                            modifier = Modifier.selectable(
                                selected = method == option,
                                role = Role.RadioButton,
                                onClick = { method = option },
                            ),
                            leadingContent = { RadioButton(selected = method == option, onClick = null) },
                            supportingContent = {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(stringResource(option.metrics()))
                                    Text(stringResource(option.description()))
                                }
                            },
                        ) { Text(names.getValue(option)) }
                    }
                }
                if (usingModel) {
                    Text(stringResource(R.string.chord_mini_smoothing))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (option in ChordMiniSmoothing.entries) {
                            FilterChip(
                                selected = smoothing == option,
                                onClick = { smoothing = option },
                                label = { Text(stringResource(option.label())) },
                            )
                        }
                    }
                    if (needsDownload) Text(stringResource(R.string.chord_analysis_model_download))
                } else {
                    Text(stringResource(R.string.chord_analysis_source))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (option in ChordAnalysisSource.entries) {
                            FilterChip(
                                selected = source == option,
                                onClick = { source = option },
                                label = { Text(stringResource(if (option == ChordAnalysisSource.AUTO)
                                    R.string.chord_analysis_auto else R.string.chord_analysis_mix)) },
                            )
                        }
                    }
                    Text(stringResource(R.string.chord_analysis_changes))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (option in ChordChangeRate.entries) {
                            FilterChip(
                                selected = option == rate,
                                onClick = { rate = option },
                                label = { Text(stringResource(option.label())) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val settings = if (usingModel) ChordAnalysisSettings(
                    ChordAnalysisSource.MIX, method = method, miniSmoothing = smoothing,
                )
                    else ChordAnalysisSettings(source, rate, method)
                onApply(settings, names.getValue(method))
            }) {
                Text(stringResource(if (needsDownload) R.string.chord_analysis_model_and_start else R.string.chord_analysis_start))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.stem_cancel)) } },
    )
}

private fun ChordMiniSmoothing.label(): Int = when (this) {
    ChordMiniSmoothing.RAW -> R.string.chord_mini_smoothing_raw
    ChordMiniSmoothing.LIGHT -> R.string.chord_mini_smoothing_light
    ChordMiniSmoothing.STANDARD -> R.string.chord_mini_smoothing_standard
}

internal fun ChordAnalysisMethod.title(): Int = when (this) {
    ChordAnalysisMethod.CHORD_MINI -> R.string.chord_analysis_method_mini
    ChordAnalysisMethod.STANDARD -> R.string.chord_analysis_method_standard
    ChordAnalysisMethod.HPCP -> R.string.chord_analysis_method_hpcp
}

private fun ChordAnalysisMethod.metrics(): Int = when (this) {
    ChordAnalysisMethod.CHORD_MINI -> R.string.chord_analysis_mini_metrics
    ChordAnalysisMethod.STANDARD -> R.string.chord_analysis_standard_metrics
    ChordAnalysisMethod.HPCP -> R.string.chord_analysis_hpcp_metrics
}

private fun ChordAnalysisMethod.description(): Int = when (this) {
    ChordAnalysisMethod.CHORD_MINI -> R.string.chord_analysis_mini_description
    ChordAnalysisMethod.STANDARD -> R.string.chord_analysis_standard_description
    ChordAnalysisMethod.HPCP -> R.string.chord_analysis_hpcp_description
}

private fun ChordChangeRate.label(): Int = when (this) {
    ChordChangeRate.STABLE -> R.string.chord_analysis_stable
    ChordChangeRate.STANDARD -> R.string.score_profile_standard
    ChordChangeRate.SENSITIVE -> R.string.chord_analysis_sensitive
}

@Composable
private fun PanelMessage(message: String, action: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(message, style = MaterialTheme.typography.bodyMedium)
        action()
    }
}

@Composable
internal fun ChordProgressionContent(
    timeline: ChordTimeline,
    playingSong: Boolean,
    positionMs: () -> Long,
    transpose: Int,
    onTranspose: (Int) -> Unit,
    saving: Boolean,
    saveFailed: Boolean,
    onJump: (Long) -> Unit,
    onCorrect: (Int, Long, ChordSymbol) -> Unit,
    onFindMatches: ((ChordClip) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val currentPosition by rememberUpdatedState(positionMs)
    val active by remember(timeline, playingSong) {
        derivedStateOf { if (playingSong) timeline.indexAt(currentPosition()) else -1 }
    }
    var editingIndex by rememberSaveable(timeline) { mutableIntStateOf(-1) }
    var selecting by rememberSaveable(timeline) { mutableStateOf(false) }
    var startRow by rememberSaveable(timeline) { mutableIntStateOf(-1) }
    val selection = remember(timeline, startRow) {
        if (startRow >= 0) timeline.chordClipStartingAt(startRow) else null
    }
    val uniqueChords = remember(timeline.segments, transpose) {
        timeline.segments.map { it.symbol }.filter { it != ChordSymbol.NoChord }.distinct()
            .joinToString("   ") { it.transposed(transpose).displayName }
    }

    LaunchedEffect(active, selecting) {
        if (selecting || active < 0 || list.isScrollInProgress) return@LaunchedEffect
        val visible = list.layoutInfo.visibleItemsInfo
        if (visible.none { it.index == active }) list.scrollToItem(active)
    }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(if (timeline.fromAccompaniment) R.string.chord_progression_stems else R.string.chord_progression_mix),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (timeline.key != null) {
                Text(
                    stringResource(
                        if (timeline.key.minor) R.string.chord_progression_minor_key else R.string.chord_progression_major_key,
                        timeline.key.displayName(transpose),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(enabled = transpose > -11, onClick = { onTranspose(transpose - 1) }) {
                Icon(Icons.Rounded.Remove, stringResource(R.string.chord_progression_transpose_down))
            }
            val step = if (transpose > 0) "+$transpose" else transpose.toString()
            Text(
                stringResource(R.string.chord_progression_transpose, step),
                style = MaterialTheme.typography.labelLarge,
            )
            IconButton(enabled = transpose < 11, onClick = { onTranspose(transpose + 1) }) {
                Icon(Icons.Rounded.Add, stringResource(R.string.chord_progression_transpose_up))
            }
            if (transpose != 0) {
                TextButton(onClick = { onTranspose(0) }) {
                    Text(stringResource(R.string.chord_progression_original_key))
                }
            }
        }
        if (uniqueChords.isNotEmpty()) {
            Text(
                text = uniqueChords,
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
                style = MaterialTheme.typography.titleMedium,
                color = colors.primary,
                maxLines = 1,
            )
        }
        if (!playingSong || saveFailed) {
            Text(
                stringResource(if (saveFailed) R.string.chord_progression_save_failed else R.string.chord_progression_other_song),
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = if (saveFailed) colors.error else colors.onSurfaceVariant,
            )
        }
        if (onFindMatches != null) {
            if (selecting) {
                Text(
                    text = selection?.symbols?.joinToString(" → ") { it.transposed(transpose).displayName }
                        ?: stringResource(if (startRow < 0) R.string.chord_match_pick_start else R.string.chord_match_invalid_start),
                    modifier = Modifier.padding(horizontal = 20.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(Modifier.padding(horizontal = 12.dp)) {
                    TextButton(enabled = selection != null && !saving, onClick = {
                        if (selection != null) onFindMatches(selection)
                    }) { Text(stringResource(R.string.chord_match_find)) }
                    TextButton(onClick = {
                        selecting = false
                        startRow = -1
                    }) { Text(stringResource(R.string.cancel)) }
                }
            } else {
                TextButton(
                    onClick = { selecting = true },
                    enabled = !saving,
                    modifier = Modifier.padding(horizontal = 12.dp),
                ) { Text(stringResource(R.string.chord_match_find)) }
            }
        }
        HorizontalDivider()
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
            itemsIndexed(timeline.segments, key = { _, segment -> segment.startMs }) { index, segment ->
                val selected = if (selecting) selection?.rows?.contains(index) == true else active == index
                val symbol = segment.symbol.transposed(transpose)
                val showConfidence = segment.uncertain && !segment.edited
                val label = if (symbol == ChordSymbol.NoChord) stringResource(R.string.chord_progression_no_chord) else symbol.displayName
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .background(if (selected) colors.secondaryContainer else Color.Transparent)
                        .semantics { this.selected = selected },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).clickable(enabled = if (selecting) !saving else playingSong) {
                            if (selecting) startRow = index else onJump(segment.startMs)
                        }
                            .padding(start = 20.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            formatChordTime(segment.startMs),
                            modifier = Modifier.width(76.dp),
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = FontFamily.Monospace,
                            color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                label,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                            )
                            if (showConfidence) {
                                Text(stringResource(R.string.chord_progression_uncertain), style = MaterialTheme.typography.bodySmall)
                            } else {
                                timeline.key?.degree(segment.symbol)?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        if (selected && !selecting) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = colors.onSecondaryContainer)
                        }
                    }
                    if (!selecting) {
                        IconButton(enabled = !saving, onClick = { editingIndex = index }) {
                            Icon(Icons.Rounded.Edit, stringResource(R.string.chord_progression_edit_at, formatChordTime(segment.startMs)))
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.55f))
            }
        }
    }

    val selectedSegment = timeline.segments.getOrNull(editingIndex)
    if (selectedSegment != null) {
        ChordCorrectionDialog(
            previous = selectedSegment.symbol.transposed(transpose),
            startMs = selectedSegment.startMs,
            allowed = timeline.startRange(editingIndex),
            onDismiss = { editingIndex = -1 },
            onApply = { start, symbol ->
                onCorrect(editingIndex, start, symbol.transposed(-transpose))
                editingIndex = -1
            },
        )
    }
}

@Composable
private fun ChordCorrectionDialog(
    previous: ChordSymbol,
    startMs: Long,
    allowed: LongRange,
    onDismiss: () -> Unit,
    onApply: (Long, ChordSymbol) -> Unit,
) {
    var chord by rememberSaveable { mutableStateOf(previous.displayName) }
    var seconds by rememberSaveable { mutableStateOf(formatChordSeconds(startMs)) }
    val parsed = ChordSymbol.parse(chord)
    val time = runCatching { seconds.trim().replace(',', '.').toBigDecimal().movePointRight(3).longValueExact() }.getOrNull()
    val validTime = time != null && time in allowed
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chord_progression_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    chord,
                    onValueChange = { chord = it },
                    label = { Text(stringResource(R.string.chord_progression_chord_name)) },
                    supportingText = { Text(stringResource(R.string.chord_progression_chord_example)) },
                    isError = chord.isNotBlank() && parsed == null,
                    singleLine = true,
                )
                if (allowed.first != allowed.last) {
                    OutlinedTextField(
                        seconds,
                        onValueChange = { seconds = it },
                        label = { Text(stringResource(R.string.chord_progression_start)) },
                        supportingText = {
                            Text(stringResource(
                                R.string.chord_progression_start_range,
                                formatChordSeconds(allowed.first),
                                formatChordSeconds(allowed.last),
                            ))
                        },
                        isError = !validTime,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null && validTime, onClick = {
                if (parsed != null && time != null && validTime) onApply(time, parsed)
            }) { Text(stringResource(R.string.chord_progression_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.chord_progression_cancel)) }
        },
    )
}

internal fun formatChordTime(ms: Long): String = String.format(
    Locale.ROOT, "%d:%02d.%02d", ms / 60_000, ms / 1_000 % 60, ms / 10 % 100,
)

private fun formatChordSeconds(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1000.0)
