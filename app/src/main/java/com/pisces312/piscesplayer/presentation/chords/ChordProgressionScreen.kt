package com.pisces312.piscesplayer.presentation.chords

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import com.pisces312.piscesplayer.data.chords.ChordSymbol
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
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
    val trackPlayhead = current != null && state is ChordProgressionState.Ready
    LifecycleStartEffect(trackPlayhead) {
        if (trackPlayhead) playerViewModel.setChordTimelineMounted(true)
        onStopOrDispose {
            if (trackPlayhead) playerViewModel.setChordTimelineMounted(false)
        }
    }
    val canAnalyze = song?.let(playerViewModel.stemSeparation::supports) == true
    var transpose by rememberSaveable(songId) { mutableIntStateOf(0) }

    LaunchedEffect(song?.contentUriString, song?.dateModified) {
        if (song != null && canAnalyze) viewModel.load(song)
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
                        TextButton(onClick = { song?.let(viewModel::load) }) {
                            Text(stringResource(R.string.chord_progression_retry))
                        }
                    }
                    is ChordProgressionState.Ready -> ChordProgressionContent(
                        timeline = result.chords.timeline,
                        playingSong = current != null,
                        positionMs = { position.value },
                        transpose = transpose,
                        onTranspose = { transpose = it },
                        saving = result.saving,
                        saveFailed = result.saveFailed,
                        onJump = { playerViewModel.jumpToChord(songId, it) },
                        onCorrect = viewModel::correct,
                    )
                }
            }
        }
    }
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
) {
    val colors = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val currentPosition by rememberUpdatedState(positionMs)
    val active by remember(timeline, playingSong) {
        derivedStateOf { if (playingSong) timeline.indexAt(currentPosition()) else -1 }
    }
    var editingIndex by rememberSaveable { mutableIntStateOf(-1) }
    val uniqueChords = remember(timeline.segments, transpose) {
        timeline.segments.map { it.symbol }.filter { it != ChordSymbol.NoChord }.distinct()
            .joinToString("   ") { it.transposed(transpose).displayName }
    }

    LaunchedEffect(active) {
        if (active < 0 || list.isScrollInProgress) return@LaunchedEffect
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
        HorizontalDivider()
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
            itemsIndexed(timeline.segments, key = { _, segment -> segment.startMs }) { index, segment ->
                val selected = active == index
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
                        modifier = Modifier.weight(1f).clickable(enabled = playingSong) { onJump(segment.startMs) }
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
                        if (selected) Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = colors.onSecondaryContainer)
                    }
                    IconButton(enabled = !saving, onClick = { editingIndex = index }) {
                        Icon(Icons.Rounded.Edit, stringResource(R.string.chord_progression_edit_at, formatChordTime(segment.startMs)))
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

private fun formatChordTime(ms: Long): String = String.format(
    Locale.ROOT, "%d:%02d.%02d", ms / 60_000, ms / 1_000 % 60, ms / 10 % 100,
)

private fun formatChordSeconds(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1000.0)
