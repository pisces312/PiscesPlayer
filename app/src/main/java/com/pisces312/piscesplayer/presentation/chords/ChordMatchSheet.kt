package com.pisces312.piscesplayer.presentation.chords

import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.chords.ChordMatch
import com.pisces312.piscesplayer.data.model.Playlist
import com.pisces312.piscesplayer.presentation.components.rememberModalSheetState
import kotlinx.coroutines.CancellationException
import timber.log.Timber

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChordMatchSheet(
    state: ChordSearchState,
    transpose: Int,
    viewModel: ChordProgressionViewModel,
    pauseOriginal: () -> Unit,
    onOpenLibrary: () -> Unit,
) {
    var preview by remember { mutableStateOf<ChordMatch?>(null) }
    var previewFailed by remember { mutableStateOf(false) }
    var showPlaylists by rememberSaveable { mutableStateOf(false) }
    var showSave by rememberSaveable { mutableStateOf(false) }
    val pattern = state.query.symbols.joinToString(" → ") { it.transposed(transpose).displayName }
    val result = state.results
    val saving by rememberUpdatedState(state.saving)

    preview?.let { match ->
        ChordMatchPlayback(match) { finished, failed ->
            if (preview == finished) {
                preview = null
                previewFailed = failed
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = viewModel::closeMatches,
        sheetState = rememberModalSheetState(skipPartiallyExpanded = true) { next ->
            !saving || next != SheetValue.Hidden
        },
        sheetGesturesEnabled = !state.saving,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.chord_match_find), style = MaterialTheme.typography.headlineSmall)
            Text(pattern, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            if (state.searching) {
                val progress = state.analysisProgress
                Text(
                    if (progress != null && progress.second > 0) {
                        stringResource(R.string.chord_match_analysis_progress, progress.first, progress.second)
                    } else stringResource(R.string.chord_match_searching),
                )
                if (progress == null || progress.second == 0) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { progress.first.toFloat() / progress.second },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                if (state.searchFailed) {
                    Text(stringResource(R.string.chord_match_search_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { viewModel.refreshMatches() }) {
                        Text(stringResource(R.string.chord_progression_retry))
                    }
                }
                if (result != null) {
                    Text(
                        stringResource(R.string.chord_match_coverage, result.analyzed, result.total - result.analyzed),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (result.analysisFailures > 0) {
                        Text(stringResource(R.string.chord_match_analysis_failed, result.analysisFailures))
                    }
                    if (result.analyzed < result.total) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(enabled = !state.saving, onClick = {
                                preview = null
                                onOpenLibrary()
                            }) { Text(stringResource(R.string.chord_library_analyze)) }
                            TextButton(enabled = !state.saving, onClick = {
                                preview = null
                                showPlaylists = true
                            }) { Text(stringResource(R.string.chord_match_analyze_playlist)) }
                        }
                    }
                    if (result.matches.isEmpty()) {
                        Text(stringResource(R.string.chord_match_empty))
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val all = state.selected.size == result.matches.size
                            Text(stringResource(R.string.chord_match_selected, state.selected.size, result.matches.size))
                            TextButton(enabled = !state.saving, onClick = {
                                viewModel.updateMatchSelection { selected ->
                                    if (selected.size == result.matches.size) emptySet()
                                    else result.matches.map { it.song.id }.toSet()
                                }
                            }) {
                                Text(stringResource(if (all) R.string.presentation_batch_e_deselect_all else R.string.cd_select_all))
                            }
                        }
                        if (previewFailed) {
                            Text(stringResource(R.string.chord_match_preview_failed), color = MaterialTheme.colorScheme.error)
                        }
                        LazyColumn(Modifier.heightIn(max = 340.dp).weight(1f, fill = false)) {
                            items(result.matches, key = { it.song.id }) { match ->
                                ChordMatchRow(
                                    match = match,
                                    checked = match.song.id in state.selected,
                                    playing = preview == match,
                                    enabled = !state.saving,
                                    onCheck = { checked ->
                                        viewModel.updateMatchSelection { selected ->
                                            if (checked) selected + match.song.id else selected - match.song.id
                                        }
                                    },
                                    onPreview = {
                                        previewFailed = false
                                        preview = if (preview == match) null else {
                                            pauseOriginal()
                                            match
                                        }
                                    },
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = !state.saving, onClick = viewModel::closeMatches) {
                    Text(stringResource(R.string.cd_close))
                }
                if (!state.searching && state.selected.isNotEmpty()) {
                    Button(enabled = !state.saving && !state.saved, onClick = {
                        preview = null
                        showSave = true
                    }) { Text(stringResource(R.string.chord_match_save_playlist)) }
                }
            }
        }
    }

    if (showPlaylists) {
        ChordAnalysisPlaylistDialog(
            loadPlaylists = viewModel::analysisPlaylists,
            onDismiss = { showPlaylists = false },
            onSelect = { playlist ->
                showPlaylists = false
                viewModel.refreshMatches(playlist.songIds.toSet())
            },
        )
    }
    if (showSave) {
        val suggestedName = stringResource(R.string.chord_match_playlist_suggestion, pattern)
        var name by rememberSaveable { mutableStateOf(suggestedName) }
        val dismiss = { if (!state.saving) showSave = false }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.chord_match_save_playlist)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.presentation_batch_e_playlist_name_label)) },
                        singleLine = true,
                        enabled = !state.saving,
                    )
                    if (state.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (state.saveFailed) {
                        Text(stringResource(R.string.chord_match_save_failed), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && !state.saving && !state.saved,
                    onClick = { viewModel.saveMatchPlaylist(name) },
                ) { Text(stringResource(R.string.chord_progression_save)) }
            },
            dismissButton = {
                TextButton(enabled = !state.saving, onClick = dismiss) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun ChordMatchRow(
    match: ChordMatch,
    checked: Boolean,
    playing: Boolean,
    enabled: Boolean,
    onCheck: (Boolean) -> Unit,
    onPreview: () -> Unit,
) {
    val clip = match.clip
    val range = "${formatChordTime(clip.startMs)}–${formatChordTime(clip.endMs)}"
    val includeLabel = stringResource(R.string.chord_match_include, match.song.title)
    val keyLabel = match.key?.let { key ->
        stringResource(
            if (key.minor) R.string.chord_progression_minor_key else R.string.chord_progression_major_key,
            key.displayName(0),
        )
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheck,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = includeLabel },
        )
        Column(Modifier.weight(1f)) {
            Text(match.song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(match.song.displayArtist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            Text(clip.symbols.joinToString(" → ") { it.displayName }, style = MaterialTheme.typography.bodySmall)
            Text(
                if (keyLabel == null) range else "$range · $keyLabel",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onPreview, enabled = enabled) {
            Icon(
                if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                stringResource(if (playing) R.string.chord_match_stop_preview else R.string.chord_match_preview, match.song.title),
            )
        }
    }
}

@Composable
private fun ChordAnalysisPlaylistDialog(
    loadPlaylists: suspend () -> List<Playlist>,
    onDismiss: () -> Unit,
    onSelect: (Playlist) -> Unit,
) {
    var playlists by remember { mutableStateOf<List<Playlist>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            playlists = loadPlaylists()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "Could not load local playlists for chord analysis")
            failed = true
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chord_match_analyze_playlist)) },
        text = {
            val available = playlists
            when {
                failed -> Text(stringResource(R.string.chord_match_playlists_failed))
                available == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                available.isEmpty() -> Text(stringResource(R.string.chord_match_no_playlists))
                else -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(available, key = { it.id }) { playlist ->
                        Text(
                            playlist.name,
                            modifier = Modifier.fillMaxWidth().clickable { onSelect(playlist) }.padding(vertical = 14.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun ChordMatchPlayback(match: ChordMatch, onFinished: (ChordMatch, Boolean) -> Unit) {
    val context = LocalContext.current.applicationContext
    val finish by rememberUpdatedState(onFinished)
    LifecycleStartEffect(match) {
        val player = ExoPlayer.Builder(context).build()
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) finish(match, false)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) finish(match, false)
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) finish(match, false)
            }

            override fun onPlayerError(error: PlaybackException) {
                Timber.w(error, "Could not preview chord match")
                finish(match, true)
            }
        }
        player.setAudioAttributes(AudioAttributes.DEFAULT, true)
        player.setHandleAudioBecomingNoisy(true)
        player.addListener(listener)
        player.setMediaItem(
            MediaItem.Builder()
                .setUri(Uri.parse(match.song.contentUriString))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(match.clip.startMs)
                        .setEndPositionMs(match.clip.endMs)
                        .build(),
                )
                .build(),
        )
        player.prepare()
        player.play()
        onStopOrDispose {
            player.removeListener(listener)
            player.release()
            finish(match, false)
        }
    }
}
