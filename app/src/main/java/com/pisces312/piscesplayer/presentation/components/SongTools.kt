package com.pisces312.piscesplayer.presentation.components

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.presentation.navigation.Screen
import com.pisces312.piscesplayer.presentation.navigation.navigateSafely
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel

internal enum class SongTool(val label: Int, val icon: ImageVector, val localAudioOnly: Boolean = false) {
    CHORDS(R.string.chord_progression_title, Icons.Rounded.MusicNote, localAudioOnly = true),
    MELODY(R.string.melody_score_title, Icons.Rounded.LibraryMusic, localAudioOnly = true),
    ORIGINAL_SCORE(R.string.original_score_title, Icons.Rounded.Piano, localAudioOnly = true),
    SEPARATE(R.string.stem_separate, Icons.Rounded.GraphicEq, localAudioOnly = true),
    KARAOKE(R.string.karaoke_title, Icons.Rounded.Mic, localAudioOnly = true),
    RHYTHM(R.string.song_info_rhythm_game, Icons.Rounded.Piano),
    ASK_AI(R.string.ai_song_qa_cd_open, Icons.Rounded.AutoAwesome),
}

internal class SongTools(private val navigation: NavController, private val player: PlayerViewModel) {
    var separationSong by mutableStateOf<Song?>(null)
        private set
    var aiSong by mutableStateOf<Song?>(null)
        private set

    fun forSong(song: Song): List<SongTool> {
        val localAudio = player.stemSeparation.supports(song)
        return SongTool.entries.filter { !it.localAudioOnly || localAudio }
    }

    fun open(tool: SongTool, song: Song, fromPlayer: Boolean = false) {
        when (tool) {
            SongTool.CHORDS -> navigation.navigateSafely(Screen.ChordProgression.createRoute(song.id))
            SongTool.MELODY -> navigation.navigateSafely(Screen.MelodyScore.createRoute(song.id))
            SongTool.ORIGINAL_SCORE -> navigation.navigateSafely(Screen.OriginalAudioScore.createRoute(song.id))
            SongTool.SEPARATE -> separationSong = song
            SongTool.KARAOKE -> {
                val route = Screen.KaraokeStage.createRoute(song.id, player.karaokeSongPosition(song.id), fromPlayer)
                if (navigation.navigateSafely(route) && fromPlayer) player.collapsePlayerSheet()
            }
            SongTool.RHYTHM -> navigation.navigateSafely(Screen.RhythmSetup.createRoute(song.id))
            SongTool.ASK_AI -> aiSong = song
        }
    }

    fun closeSeparation() {
        separationSong = null
    }

    fun closeAi() {
        aiSong = null
    }
}

internal val LocalSongTools = staticCompositionLocalOf<SongTools?> { null }

@Composable
internal fun PlayerSongToolItems(
    song: Song,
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
    for (tool in tools.forSong(song)) {
        SongToolItem(tool) {
            onDismiss()
            when (tool) {
                SongTool.RHYTHM -> onRhythm()
                SongTool.ASK_AI -> onAskAi()
                else -> tools.open(tool, song, fromPlayer = true)
            }
        }
    }
    HorizontalDivider()
}

@Composable
internal fun SongListTools(song: Song, onDismiss: () -> Unit, onRhythm: (() -> Unit)?) {
    val tools = LocalSongTools.current ?: return
    var expanded by rememberSaveable(song.id) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.large,
    ) {
        Column {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.song_tools_title), style = MaterialTheme.typography.titleSmall) },
                leadingIcon = { Icon(Icons.Rounded.Equalizer, null, tint = MaterialTheme.colorScheme.primary) },
                trailingIcon = { Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null) },
                onClick = { expanded = !expanded },
            )
            if (expanded) {
                HorizontalDivider(Modifier.padding(horizontal = 12.dp))
                for (tool in tools.forSong(song)) {
                    SongToolItem(tool) {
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
    }
}

@Composable
private fun SongToolItem(tool: SongTool, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(tool.label)) },
        leadingIcon = { Icon(tool.icon, contentDescription = null) },
        onClick = onClick,
    )
}

@Composable
internal fun SongToolDialogs(tools: SongTools, player: PlayerViewModel, onOpenAiSettings: () -> Unit) {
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
