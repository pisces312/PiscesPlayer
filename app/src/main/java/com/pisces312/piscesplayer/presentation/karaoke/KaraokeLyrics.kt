package com.pisces312.piscesplayer.presentation.karaoke

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.karaoke.KaraokeStageSession
import com.pisces312.piscesplayer.data.model.Lyrics
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.presentation.components.LyricLineRow
import com.pisces312.piscesplayer.presentation.components.PlainLyricsLine
import com.pisces312.piscesplayer.presentation.components.rememberInterpolatedPlaybackPosition
import com.pisces312.piscesplayer.presentation.components.resolveSeekPositionMs
import com.pisces312.piscesplayer.presentation.components.subcomps.FetchLyricsDialog
import com.pisces312.piscesplayer.presentation.viewmodel.LyricsSearchUiState
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import com.pisces312.piscesplayer.ui.theme.RoundedSans
import com.pisces312.piscesplayer.utils.LyricsImportSecurity
import com.pisces312.piscesplayer.utils.LyricsImportValidationResult
import com.pisces312.piscesplayer.utils.resolveCurrentLineIndex
import com.pisces312.piscesplayer.utils.validateLyricsImport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import timber.log.Timber

@Composable
internal fun KaraokeLyrics(
    playerViewModel: PlayerViewModel,
    session: KaraokeStageSession,
    song: Song,
    positionMs: Long,
    seekPreview: Long?,
    isPlaying: Boolean,
    editable: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lyrics by remember(song.id) { mutableStateOf<Lyrics?>(null) }
    var loading by remember(song.id) { mutableStateOf(true) }
    var showSearch by rememberSaveable(song.id) { mutableStateOf(false) }
    var showOffset by rememberSaveable(song.id) { mutableStateOf(false) }
    val searchState by playerViewModel.lyricsSearchUiState.collectAsStateWithLifecycle()
    val offset by remember(playerViewModel, song.id) { playerViewModel.karaokeLyricsOffset(song.id) }
        .collectAsStateWithLifecycle(initialValue = 0)

    LaunchedEffect(song.id) {
        try {
            lyrics = playerViewModel.loadKaraokeLyrics(song)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "Could not load lyrics for karaoke")
        } finally {
            loading = false
        }
    }
    LaunchedEffect(searchState, showSearch) {
        val result = searchState as? LyricsSearchUiState.Success
        if (showSearch && result != null) {
            lyrics = result.lyrics
            showSearch = false
            playerViewModel.resetLyricsSearchState()
        }
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                when (val validation = validateLyricsImport(context, uri)) {
                    is LyricsImportValidationResult.Valid -> {
                        playerViewModel.importKaraokeLyrics(song, validation.value)
                        lyrics = validation.value.parsedLyrics
                        showSearch = false
                        playerViewModel.resetLyricsSearchState()
                    }
                    is LyricsImportValidationResult.Invalid ->
                        playerViewModel.sendToast(LyricsImportSecurity.messageFor(validation.reason))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not read karaoke lyrics file")
                playerViewModel.sendToast(context.getString(R.string.karaoke_import_failed))
            }
        }
    }

    val synced = lyrics?.synced.orEmpty()
    val plain = lyrics?.plain.orEmpty()
    val lyricStyle = MaterialTheme.typography.headlineMedium.copy(
        fontFamily = RoundedSans,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
    )
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 4.dp)) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            when {
                synced.isNotEmpty() -> {
                    val position = rememberInterpolatedPlaybackPosition(
                        sampledPositionMs = positionMs,
                        isPlaying = isPlaying,
                        playbackSpeed = 1f,
                        positionOverrideMs = seekPreview,
                    ) + offset
                    val current = resolveCurrentLineIndex(synced, position.coerceAtLeast(0L)).coerceAtLeast(0)
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (index in (current - 1).coerceAtLeast(0)..(current + 1).coerceAtMost(synced.lastIndex)) {
                            val line = synced[index]
                            if (line.line.isBlank()) continue
                            LyricLineRow(
                                line = line,
                                nextTime = synced.getOrNull(index + 1)?.time ?: Int.MAX_VALUE,
                                position = position,
                                distanceFromCurrent = kotlin.math.abs(current - index),
                                lyricsAlignment = "center",
                                showTranslation = false,
                                showRomanization = false,
                                accentColor = MaterialTheme.colorScheme.primary,
                                style = if (index == current) lyricStyle else MaterialTheme.typography.titleLarge,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = if (editable) {
                                    { session.seek(resolveSeekPositionMs(line.time.toLong(), offset)) }
                                } else null,
                            )
                        }
                    }
                }
                plain.isNotEmpty() -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    items(plain) { line ->
                        PlainLyricsLine(
                            line = line,
                            style = lyricStyle,
                            lyricsAlignment = "center",
                            showTranslation = false,
                            showRomanization = false,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                else -> Text(
                    if (loading) stringResource(R.string.loading_lyrics) else stringResource(R.string.karaoke_no_lyrics),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (editable && !loading) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                TextButton(onClick = {
                    playerViewModel.resetLyricsSearchState()
                    showSearch = true
                }) { Text(stringResource(R.string.karaoke_find_lyrics)) }
                if (synced.isNotEmpty()) {
                    TextButton(onClick = { showOffset = true }) {
                        Text(stringResource(R.string.lyrics_more_adjust_sync))
                    }
                }
            }
        }
    }
    if (showSearch && editable) {
        FetchLyricsDialog(
            uiState = searchState,
            currentSong = song,
            onConfirm = { playerViewModel.fetchKaraokeLyrics(song, it) },
            onPickResult = { playerViewModel.acceptKaraokeLyrics(song, it) },
            onManualSearch = playerViewModel::searchLyricsManually,
            onDismiss = {
                showSearch = false
                playerViewModel.resetLyricsSearchState()
            },
            onImport = { importPicker.launch(LyricsImportSecurity.pickerMimeTypes()) },
        )
    }
    if (showOffset && editable) {
        KaraokeOffsetDialog(
            offset = offset,
            onDismiss = { showOffset = false },
            onSave = {
                playerViewModel.setKaraokeLyricsOffset(song.id, it)
                showOffset = false
            },
        )
    }
}

@Composable
private fun KaraokeOffsetDialog(offset: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var adjusted by rememberSaveable { mutableIntStateOf(offset) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lyrics_more_adjust_sync)) },
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { adjusted -= 100 }) {
                    Icon(Icons.Rounded.Remove, stringResource(R.string.karaoke_lyrics_later))
                }
                Text(stringResource(R.string.rhythm_generate_offset_value, adjusted))
                IconButton(onClick = { adjusted += 100 }) {
                    Icon(Icons.Rounded.Add, stringResource(R.string.karaoke_lyrics_earlier))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(adjusted) }) { Text(stringResource(R.string.action_done)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
