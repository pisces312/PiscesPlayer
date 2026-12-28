package com.pisces312.piscesplayer.presentation.talkingpiano

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TalkingPianoAudioPicker(
    playerViewModel: PlayerViewModel,
    onDismiss: () -> Unit,
    onOpenFile: () -> Unit,
    onPickVocals: (Song) -> Unit,
) {
    val library by playerViewModel.allSongsFlow.collectAsStateWithLifecycle()
    val playerState = playerViewModel.playerUiState.collectAsStateWithLifecycle()
    val loadingLibrary by remember(playerState) { derivedStateOf { playerState.value.isLoadingInitialSongs } }
    val separation = playerViewModel.stemSeparation
    val vocalSongs by remember(library, separation) { separation.observeSongsWithVocals(library) }
        .collectAsStateWithLifecycle(initialValue = null)
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(vocalSongs, query) {
        val term = query.trim()
        vocalSongs.orEmpty().filter { song ->
            song.title.contains(term, ignoreCase = true) ||
                song.displayArtist.contains(term, ignoreCase = true) ||
                song.album.contains(term, ignoreCase = true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxHeight(0.82f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.talking_piano_open_file)) },
                leadingContent = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onOpenFile),
            )
            HorizontalDivider()
            Text(
                stringResource(R.string.talking_piano_library_vocals),
                Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            when {
                vocalSongs == null || (loadingLibrary && library.isEmpty()) ->
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                vocalSongs.orEmpty().isEmpty() -> Text(
                    stringResource(R.string.talking_piano_no_vocals),
                    Modifier.padding(horizontal = 20.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.search_songs_by_title_artist_album)) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        singleLine = true,
                    )
                    if (matches.isEmpty()) {
                        Text(stringResource(R.string.karaoke_no_matches), Modifier.padding(horizontal = 20.dp))
                    }
                    LazyColumn(Modifier.weight(1f)) {
                        items(matches, key = Song::id) { song ->
                            ListItem(
                                headlineContent = { Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(song.displayArtist, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.clickable { onPickVocals(song) },
                            )
                        }
                    }
                }
            }
        }
    }
}
