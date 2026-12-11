package com.pisces312.piscesplayer.presentation.components

import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.presentation.navigation.Screen
import com.pisces312.piscesplayer.presentation.navigation.navigateSafely
import com.pisces312.piscesplayer.presentation.score.ScoreRequest
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel

internal enum class SongTool(val label: Int, val icon: ImageVector, val localAudioOnly: Boolean = false) {
    CHORDS(R.string.chord_progression_title, Icons.Rounded.MusicNote, localAudioOnly = true),
    MELODY(R.string.melody_score_title, Icons.Rounded.LibraryMusic, localAudioOnly = true),
    ACCOMPANIMENT(R.string.accompaniment_score_title, Icons.Rounded.GraphicEq, localAudioOnly = true),
    ORIGINAL_SCORE(R.string.original_score_title, Icons.Rounded.Piano, localAudioOnly = true),
    SEPARATE(R.string.stem_separate, Icons.Rounded.GraphicEq, localAudioOnly = true),
    KARAOKE(R.string.karaoke_title, Icons.Rounded.Mic, localAudioOnly = true),
    RHYTHM(R.string.song_info_rhythm_game, Icons.Rounded.Piano),
    ASK_AI(R.string.ai_song_qa_cd_open, Icons.Rounded.AutoAwesome),
    REMOVE_STEMS(R.string.stem_remove, Icons.Rounded.Delete, localAudioOnly = true),
}

internal class SongTools(private val navigation: NavController, private val player: PlayerViewModel) {
    val separation get() = player.stemSeparation
    var separationSong by mutableStateOf<Song?>(null)
        private set
    var aiSong by mutableStateOf<Song?>(null)
        private set
    var removalSong by mutableStateOf<Song?>(null)
        private set

    fun open(tool: SongTool, song: Song, fromPlayer: Boolean = false) {
        when (tool) {
            SongTool.CHORDS -> navigation.navigateSafely(Screen.ChordProgression.createRoute(song.id))
            SongTool.MELODY -> navigation.navigateSafely(Screen.MelodyScore.createRoute(song.id, ScoreRequest.MELODY))
            SongTool.ACCOMPANIMENT -> navigation.navigateSafely(Screen.MelodyScore.createRoute(song.id, ScoreRequest.ACCOMPANIMENT))
            SongTool.ORIGINAL_SCORE -> navigation.navigateSafely(Screen.OriginalAudioScore.createRoute(song.id))
            SongTool.SEPARATE -> separationSong = song
            SongTool.KARAOKE -> {
                val route = Screen.KaraokeStage.createRoute(song.id, player.karaokeSongPosition(song.id), fromPlayer)
                if (navigation.navigateSafely(route) && fromPlayer) player.collapsePlayerSheet()
            }
            SongTool.RHYTHM -> navigation.navigateSafely(Screen.RhythmSetup.createRoute(song.id))
            SongTool.ASK_AI -> aiSong = song
            SongTool.REMOVE_STEMS -> removalSong = song
        }
    }

    fun closeSeparation() {
        separationSong = null
    }

    fun closeAi() {
        aiSong = null
    }

    fun closeRemoval() {
        removalSong = null
    }
}

internal val LocalSongTools = staticCompositionLocalOf<SongTools?> { null }

@Composable
internal fun PlayerSongToolItems(
    song: Song,
    removal: StemRemovalAvailability,
    onDismiss: () -> Unit,
    onRhythm: () -> Unit,
    onAskAi: () -> Unit,
) {
    val tools = LocalSongTools.current ?: return
    Text(
        stringResource(R.string.song_tools_title),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 2.dp),
    )
    SongToolItems(tools, song, removal, onDismiss = onDismiss) { tool ->
        onDismiss()
        when (tool) {
            SongTool.RHYTHM -> onRhythm()
            SongTool.ASK_AI -> onAskAi()
            else -> tools.open(tool, song, fromPlayer = true)
        }
    }
    HorizontalDivider()
}

@Composable
internal fun SongListTools(song: Song, onDismiss: () -> Unit, onRhythm: (() -> Unit)?) {
    val tools = LocalSongTools.current ?: return
    val removal = if (tools.separation.supports(song)) {
        stemRemovalAvailability(song, tools.separation)
    } else {
        StemRemovalAvailability.HIDDEN
    }
    var expandRequested by rememberSaveable(song.contentUriString) { mutableStateOf(false) }
    val expanded = expandRequested && removal != null
    var opened by rememberSaveable(song.contentUriString) { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val motionEnabled = decorativeMotionEnabled()
    val expansionState = stringResource(
        if (expanded) R.string.song_tools_expanded else R.string.song_tools_collapsed,
    )
    Box {
        Surface(
            onClick = {
                opened = true
                expandRequested = !expandRequested
            },
            modifier = Modifier
                .onVisibilityChanged(minFractionVisible = 0.5f) { visible = it }
                .semantics {
                    role = Role.Button
                    stateDescription = expansionState
                },
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = CircleShape,
        ) {
            Row(
                modifier = Modifier.heightIn(min = 56.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SongToolsIcon(animate = visible && motionEnabled && !opened && !expanded)
                Text(
                    stringResource(R.string.song_tools_title),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expandRequested = false }) {
            SongToolItems(
                tools, song, removal ?: StemRemovalAvailability.HIDDEN,
                onDismiss = {
                    expandRequested = false
                    onDismiss()
                },
            ) { tool ->
                expandRequested = false
                if (tool == SongTool.RHYTHM && onRhythm != null) {
                    onRhythm()
                } else {
                    onDismiss()
                    tools.open(tool, song)
                }
            }
        }
    }
}

@Composable
private fun SongToolsIcon(animate: Boolean) {
    val rotation = if (animate) {
        val angle = remember { Animatable(0f) }
        LaunchedEffect(angle) {
            angle.animateTo(0f, keyframes {
                durationMillis = 520
                0f at 0 using FastOutSlowInEasing
                -12f at 150 using FastOutSlowInEasing
                8f at 335 using FastOutSlowInEasing
                0f at 520
            })
        }
        Modifier.graphicsLayer { rotationZ = angle.value }
    } else Modifier
    Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = rotation.size(20.dp))
}

@Composable
private fun SongToolItems(
    tools: SongTools,
    song: Song,
    removal: StemRemovalAvailability,
    onDismiss: () -> Unit,
    onSelect: (SongTool) -> Unit,
) {
    val localAudio = tools.separation.supports(song)
    var pendingRemoval by remember(tools) { mutableStateOf<Song?>(null) }
    DisposableEffect(tools) {
        onDispose {
            // DropdownMenu retains this content until its exit animation finishes.
            pendingRemoval?.let { tools.open(SongTool.REMOVE_STEMS, it) }
        }
    }
    for (tool in SongTool.entries) {
        if (tool.localAudioOnly && !localAudio) continue
        val destructive = tool == SongTool.REMOVE_STEMS
        if (destructive && removal == StemRemovalAvailability.HIDDEN) continue
        if (destructive) HorizontalDivider(Modifier.padding(horizontal = 12.dp))
        val colors = if (destructive) {
            MenuDefaults.itemColors(
                textColor = MaterialTheme.colorScheme.error,
                leadingIconColor = MaterialTheme.colorScheme.error,
            )
        } else MenuDefaults.itemColors()
        DropdownMenuItem(
            text = { Text(stringResource(tool.label), style = MaterialTheme.typography.labelLarge) },
            leadingIcon = { Icon(tool.icon, contentDescription = null) },
            colors = colors,
            enabled = !destructive || removal == StemRemovalAvailability.AVAILABLE,
            onClick = {
                if (destructive) {
                    pendingRemoval = song
                    onDismiss()
                } else {
                    onSelect(tool)
                }
            },
        )
    }
}

@Composable
internal fun SongToolDialogs(tools: SongTools, player: PlayerViewModel, onOpenAiSettings: () -> Unit) {
    tools.removalSong?.let { song ->
        val removal = stemRemovalAvailability(song, tools.separation)
        RemoveSeparatedTracksDialog(
            enabled = removal == StemRemovalAvailability.AVAILABLE,
            onDismiss = tools::closeRemoval,
            onConfirm = {
                tools.closeRemoval()
                player.removeSeparatedTracks(song)
            },
        )
    }
    val aiSong = tools.aiSong
    val separationSong = tools.separationSong
    if (aiSong == null && separationSong == null) return
    val playback by player.stablePlayerState.collectAsStateWithLifecycle()
    if (aiSong != null) {
        UnifiedPlayerAiQaLayer(
            show = true,
            initialSong = aiSong,
            preset = null,
            currentPlayerSong = playback.currentSong,
            albumColorScheme = MaterialTheme.colorScheme,
            onDismiss = tools::closeAi,
            onOpenAiSettings = onOpenAiSettings,
        )
    }
    if (separationSong != null) {
        SongToolSeparation(separationSong, playback.currentSong?.id == separationSong.id, player, tools::closeSeparation)
    }
}

@Composable
private fun SongToolSeparation(song: Song, isCurrent: Boolean, player: PlayerViewModel, onDismiss: () -> Unit) {
    val separation = player.stemSeparation
    val context = LocalContext.current
    val state by remember(separation, song) { separation.observe(song) }.collectAsStateWithLifecycle(initialValue = null)
    var setup by rememberSaveable(song.id) { mutableStateOf(false) }
    val start: (Song, Uri?) -> Unit = { target, folder ->
        if (!separation.start(target, folder)) player.sendToast(context.getString(R.string.stem_busy))
    }
    if (setup) {
        StemModelSetupDialog(
            song = song,
            separation = separation,
            onDismiss = { setup = false },
            onFolderSelected = start,
            onModelReady = { target ->
                setup = false
                start(target, null)
            },
        )
    } else {
        StemTrackSheet(
            song = song,
            player = player,
            state = state,
            canSwitchTrack = isCurrent,
            onDismiss = onDismiss,
            onRequestSeparation = {
                when (state?.separationAction()) {
                    PlayerStemAction.START -> start(song, null)
                    PlayerStemAction.SET_UP_MODEL -> setup = true
                    PlayerStemAction.BUSY -> player.sendToast(context.getString(R.string.stem_busy))
                    null -> Unit
                }
            },
        )
    }
}
