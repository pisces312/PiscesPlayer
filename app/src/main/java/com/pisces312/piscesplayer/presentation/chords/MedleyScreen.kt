package com.pisces312.piscesplayer.presentation.chords

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.chords.MedleyClip
import com.pisces312.piscesplayer.data.chords.MedleyRange
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import java.util.Locale
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import timber.log.Timber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MedleyScreen(
    songId: String,
    playerViewModel: PlayerViewModel,
    viewModel: MedleyViewModel,
    onBack: () -> Unit,
) {
    val playback by playerViewModel.stablePlayerState.collectAsStateWithLifecycle()
    val observedSong by remember(songId) { playerViewModel.observeSong(songId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val song = observedSong ?: playback.currentSong?.takeIf { it.id == songId }
    LaunchedEffect(song) { song?.let(viewModel::bind) }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val library by viewModel.libraryAnalysis.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var preview by remember { mutableStateOf<MedleyPreview?>(null) }
    var previewError by remember { mutableStateOf(false) }
    var savedOpen by rememberSaveable { mutableStateOf(false) }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    var libraryOpen by rememberSaveable { mutableStateOf(false) }
    var methodOpen by rememberSaveable { mutableStateOf(false) }
    var saveOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        if (message == R.string.medley_saved) saveOpen = false
        snackbar.showSnackbar(context.getString(message))
        viewModel.clearMessage()
    }
    LaunchedEffect(previewError) {
        if (previewError) {
            snackbar.showSnackbar(context.getString(R.string.chord_match_preview_failed))
            previewError = false
        }
    }

    fun play(request: MedleyPreview) {
        if (preview == request) {
            preview = null
        } else {
            playerViewModel.pauseForForegroundAudioTool()
            preview = request
        }
    }

    val list = rememberLazyListState()
    val reorderable = rememberReorderableLazyListState(list) { from, to ->
        val fromKey = from.key as? String
        val toKey = to.key as? String
        if (!state.saving && fromKey != null && toKey != null) {
            preview = null
            viewModel.moveClip(fromKey, toKey)
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.project?.name ?: stringResource(R.string.medley_title), maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.chord_progression_back))
                    }
                },
                actions = {
                    IconButton(onClick = { methodOpen = true }, enabled = !state.loading && !state.saving) {
                        Icon(Icons.Rounded.Tune, stringResource(R.string.medley_chord_method))
                    }
                    IconButton(onClick = { savedOpen = true }, enabled = !state.saving) {
                        Icon(Icons.Rounded.LibraryMusic, stringResource(R.string.medley_saved_list))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val playing = preview?.type == MedleyPreviewType.SEQUENCE
                    Button(
                        onClick = { play(MedleyPreview(MedleyPreviewType.SEQUENCE, state.clips)) },
                        enabled = state.clips.isNotEmpty() && !state.saving,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null)
                        Text(stringResource(if (playing) R.string.medley_stop else R.string.medley_preview_sequence))
                    }
                    OutlinedButton(
                        onClick = { preview = null; saveOpen = true },
                        enabled = state.clips.isNotEmpty() && !state.saving,
                    ) { Text(stringResource(R.string.chord_progression_save)) }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            state = list,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (state.loading) item {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                MedleyNote(stringResource(R.string.medley_analyzing))
            }
            if (state.openingError) item {
                MedleyNote(stringResource(R.string.medley_song_unavailable))
                TextButton(onClick = viewModel::openSeed, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(stringResource(R.string.chord_progression_retry))
                }
            }
            if (state.unavailableCount > 0) item {
                MedleyNote(stringResource(R.string.medley_missing, state.unavailableCount))
            }
            if (!state.loading) item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.medley_clips), style = MaterialTheme.typography.titleLarge)
                    TextButton(enabled = !state.saving, onClick = { preview = null; pickerOpen = true }) {
                        Icon(Icons.Rounded.Add, null)
                        Text(stringResource(R.string.medley_add_song))
                    }
                }
            }
            items(state.clips, key = MedleyClip::key) { clip ->
                val index = state.clips.indexOf(clip)
                ReorderableItem(reorderable, key = clip.key) { dragging ->
                    val request = MedleyPreview(MedleyPreviewType.CLIP, listOf(clip))
                    val mainLoop = state.mainLoop
                    val tag = when {
                        clip != state.reference -> null
                        mainLoop != null -> stringResource(R.string.medley_main_loop, mainLoop.occurrences)
                        state.hasManualOpening -> stringResource(R.string.medley_no_loop)
                        else -> null
                    }
                    val up = stringResource(R.string.medley_move_up)
                    val down = stringResource(R.string.medley_move_down)
                    val dragLabel = stringResource(R.string.medley_drag, clip.song.title)
                    Column(Modifier.fillMaxWidth()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            shape = MaterialTheme.shapes.large,
                            color = if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest
                            else MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Row(
                                Modifier.padding(start = 6.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.DragHandle, null,
                                    modifier = Modifier.size(44.dp)
                                        .draggableHandle(enabled = !state.saving)
                                        .semantics {
                                            contentDescription = dragLabel
                                            customActions = buildList {
                                                if (!state.saving && index > 0) add(CustomAccessibilityAction(up) {
                                                    preview = null
                                                    viewModel.moveClip(clip.key, state.clips[index - 1].key)
                                                    true
                                                })
                                                if (!state.saving && index < state.clips.lastIndex) add(CustomAccessibilityAction(down) {
                                                    preview = null
                                                    viewModel.moveClip(clip.key, state.clips[index + 1].key)
                                                    true
                                                })
                                            }
                                        }.padding(11.dp),
                                )
                                Column(
                                    Modifier.weight(1f).clickable(enabled = !state.saving) {
                                        preview = null
                                        viewModel.edit(clip.song, clip.range)
                                    }.padding(vertical = 5.dp),
                                ) {
                                    MedleyClipText(clip, tag)
                                }
                                MedleyPreviewButton(clip, preview == request, !state.saving) { play(request) }
                                MedleyIconAction(Icons.Rounded.Edit, stringResource(R.string.medley_edit_clip, clip.song.title), !state.saving) {
                                    preview = null
                                    viewModel.edit(clip.song, clip.range)
                                }
                                MedleyIconAction(Icons.Rounded.Close, stringResource(R.string.medley_remove_clip, clip.song.title), !state.saving) {
                                    preview = null
                                    viewModel.removeClip(clip)
                                }
                            }
                        }
                        if (index > 0) {
                            val previous = state.clips[index - 1]
                            val tail = previous.copy(range = MedleyRange(
                                maxOf(previous.range.startMs, previous.range.endMs - 2_500), previous.range.endMs,
                            ))
                            val head = clip.copy(range = MedleyRange(
                                clip.range.startMs, minOf(clip.range.startMs + 2_500, clip.range.endMs),
                            ))
                            val seam = MedleyPreview(MedleyPreviewType.TRANSITION, listOf(tail, head))
                            TextButton(
                                onClick = { play(seam) }, enabled = !state.saving && !dragging,
                                modifier = Modifier.padding(start = 20.dp),
                            ) { Text(stringResource(if (preview == seam) R.string.medley_stop else R.string.medley_preview_join)) }
                        }
                    }
                }
            }
            if (state.reference != null) {
                item {
                    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp)) {
                        Text(stringResource(R.string.medley_suggestions), style = MaterialTheme.typography.titleMedium)
                        state.suggestions?.let {
                            Text(
                                stringResource(R.string.chord_match_coverage, it.analyzed, it.total - it.analyzed),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        library.progress?.let { progress ->
                            if (library.currentTitle != null) Text(
                                stringResource(R.string.chord_library_counts, progress.checked, progress.total, progress.ready),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { libraryOpen = true }) {
                                Text(stringResource(R.string.chord_library_analyze))
                            }
                            TextButton(onClick = viewModel::refreshSuggestions, enabled = !state.searching) {
                                Text(stringResource(R.string.medley_refresh))
                            }
                        }
                    }
                    when {
                        state.searching -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                        state.searchFailed -> MedleyNote(stringResource(R.string.chord_match_search_failed))
                        state.suggestions?.clips.isNullOrEmpty() -> MedleyNote(stringResource(R.string.medley_no_matches))
                    }
                }
                items(state.suggestions?.clips.orEmpty().filter { match ->
                    state.clips.none { it.key == match.key }
                }, key = { "suggestion-${it.key}" }) { clip ->
                    val request = MedleyPreview(MedleyPreviewType.CLIP, listOf(clip))
                    Row(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) { MedleyClipText(clip, null) }
                        MedleyPreviewButton(clip, preview == request, !state.saving) { play(request) }
                        IconButton(onClick = { preview = null; viewModel.addClip(clip) }, enabled = !state.saving) {
                            Icon(Icons.Rounded.Add, stringResource(R.string.medley_add_clip, clip.song.title))
                        }
                    }
                }
            }
        }
    }

    if (savedOpen) MedleySavedDialog(
        saved = state.saved,
        onOpen = { preview = null; savedOpen = false; viewModel.openSaved(it) },
        onNew = { preview = null; savedOpen = false; viewModel.openSeed() },
        onDismiss = { savedOpen = false },
    )
    if (pickerOpen) MedleySongPicker(
        load = viewModel::availableSongs,
        onPick = { pickerOpen = false; viewModel.edit(it, state.clips.firstOrNull { clip -> clip.key == it.contentUriString }?.range) },
        onDismiss = { pickerOpen = false },
    )
    if (libraryOpen) ChordLibraryAnalysisDialog(viewModel.libraryAnalysis, onDismiss = {
        libraryOpen = false
        viewModel.refreshSuggestions()
    })
    if (methodOpen) MedleyMethodDialog(
        preferred = state.preferredMethod,
        onSelect = {
            methodOpen = false
            viewModel.setPreferredMethod(it)
        },
        onDismiss = { methodOpen = false },
    )
    if (saveOpen) MedleyNameDialog(
        initial = state.project?.name ?: state.clips.firstOrNull()?.song?.title.orEmpty(),
        saving = state.saving,
        failed = state.message == R.string.medley_save_failed,
        onSave = viewModel::save,
        onDismiss = { saveOpen = false },
    )
    if (state.editorLoading) MedleyPreparingDialog(viewModel::closeEditor)
    state.editor?.let { editor ->
        MedleyClipEditorDialog(
            editor = editor,
            playing = preview?.type == MedleyPreviewType.EDITOR,
            onPreview = { range -> play(MedleyPreview(MedleyPreviewType.EDITOR, listOf(MedleyClip(editor.song, range)))) },
            onSelectionChanged = { if (preview?.type == MedleyPreviewType.EDITOR) preview = null },
            onApply = { preview = null; viewModel.applyEdit(it) },
            onDismiss = { preview = null; viewModel.closeEditor() },
        )
    }
    preview?.let { request ->
        MedleyPlayback(request) { error ->
            if (preview == request) {
                preview = null
                previewError = error
            }
        }
    }
}

@Composable
private fun MedleyClipText(clip: MedleyClip, label: String?) {
    Text(clip.song.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(medleyRangeLabel(clip.range), style = MaterialTheme.typography.bodyMedium)
    if (label != null) Text(
        label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun MedleyNote(text: String) {
    Text(
        text, Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun MedleyPreviewButton(clip: MedleyClip, playing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    MedleyIconAction(
        if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
        stringResource(if (playing) R.string.chord_match_stop_preview else R.string.chord_match_preview, clip.song.title),
        enabled,
        onClick,
    )
}

@Composable
private fun MedleyIconAction(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, label,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
        )
    }
}

internal fun medleyRangeLabel(range: MedleyRange): String =
    "${formatChordTime(range.startMs)}–${formatChordTime(range.endMs)}"

internal fun medleySeconds(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

private enum class MedleyPreviewType { CLIP, EDITOR, TRANSITION, SEQUENCE }

private data class MedleyPreview(val type: MedleyPreviewType, val clips: List<MedleyClip>)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun MedleyPlayback(request: MedleyPreview, onFinished: (Boolean) -> Unit) {
    val context = LocalContext.current.applicationContext
    val finish by rememberUpdatedState(onFinished)
    LifecycleStartEffect(request) {
        val player = ExoPlayer.Builder(context).build()
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) finish(false)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) finish(false)
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) finish(false)
            }

            override fun onPlayerError(error: PlaybackException) {
                Timber.w(error, "Could not play medley clip")
                finish(true)
            }
        }
        player.setAudioAttributes(AudioAttributes.DEFAULT, true)
        player.setHandleAudioBecomingNoisy(true)
        player.repeatMode = if (request.type == MedleyPreviewType.CLIP || request.type == MedleyPreviewType.EDITOR) {
            Player.REPEAT_MODE_ONE
        } else Player.REPEAT_MODE_OFF
        player.addListener(listener)
        player.setMediaItems(request.clips.map { clip ->
            MediaItem.Builder()
                .setUri(Uri.parse(clip.key))
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.range.startMs)
                    .setEndPositionMs(clip.range.endMs)
                    .build())
                .build()
        })
        player.prepare()
        player.play()
        onStopOrDispose {
            player.removeListener(listener)
            player.release()
            finish(false)
        }
    }
}
