package com.pisces312.piscesplayer.presentation.score

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import com.pisces312.piscesplayer.data.offline.CloudOfflineRepository
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScoreSongPicker(
    playerViewModel: PlayerViewModel,
    onDismiss: () -> Unit,
    onPick: (Song) -> Unit,
) {
    val library by playerViewModel.allSongsFlow.collectAsStateWithLifecycle()
    val playback by playerViewModel.stablePlayerState.collectAsStateWithLifecycle()
    val supports = { song: Song ->
        !CloudOfflineRepository.isCloudSong(song) && playerViewModel.stemSeparation.supports(song)
    }
    val current = playback.currentSong?.takeIf(supports)
    var query by rememberSaveable { mutableStateOf("") }
    val local = remember(library) { library.filter(supports).distinctBy(Song::id) }
    val songs = remember(local, query) {
        val term = query.trim()
        local.filter { it.title.contains(term, true) || it.artist.contains(term, true) || it.album.contains(term, true) }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier.fillMaxHeight(0.86f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (current != null) {
                Button(onClick = { onPick(current) }, modifier = Modifier.padding(horizontal = 20.dp)) {
                    Text(stringResource(R.string.score_select_current))
                }
                Text(
                    current.title, Modifier.padding(horizontal = 20.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                HorizontalDivider()
            }
            Text(
                stringResource(R.string.score_select_song),
                Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                label = { Text(stringResource(R.string.search_songs_by_title_artist_album)) },
                singleLine = true,
            )
            if (songs.isEmpty()) {
                Text(stringResource(R.string.score_no_matching_songs), Modifier.padding(horizontal = 20.dp))
            }
            LazyColumn {
                items(songs, key = Song::id) { song ->
                    ListItem(
                        headlineContent = { Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.clickable { onPick(song) },
                    )
                }
            }
        }
    }
}
