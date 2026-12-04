package com.pisces312.piscesplayer.presentation.karaoke

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.presentation.components.OptimizedAlbumArt
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KaraokePickerScreen(
    playerViewModel: PlayerViewModel,
    onBack: () -> Unit,
    onSong: (Song) -> Unit,
    onDraft: () -> Unit,
) {
    val songs by playerViewModel.allSongsFlow.collectAsStateWithLifecycle()
    val loadingLibrary by remember(playerViewModel) {
        playerViewModel.playerUiState.map { it.isLoadingInitialSongs }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = playerViewModel.playerUiState.value.isLoadingInitialSongs)
    val separation = playerViewModel.stemSeparation
    val draftFlow = remember(playerViewModel) { playerViewModel.karaokeStage.state }
    val draft = draftFlow.collectAsStateWithLifecycle().value.draft
    val localSongs = remember(songs, separation) { songs.filter(separation::supports) }
    var query by rememberSaveable { mutableStateOf("") }
    val matchingSongs = remember(localSongs, query) {
        val search = query.trim()
        localSongs.filter { song ->
            song.title.contains(search, ignoreCase = true) ||
                song.displayArtist.contains(search, ignoreCase = true) ||
                song.album.contains(search, ignoreCase = true)
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.karaoke_pick_song)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.auth_cd_back))
                }
            },
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                placeholder = { Text(stringResource(R.string.karaoke_search_local)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 20.dp),
            ) {
                if (draft != null) {
                    item(key = "recording-draft") {
                        Card(
                            onClick = onDraft,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Icon(Icons.Rounded.Headphones, contentDescription = null)
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.karaoke_latest_draft), style = MaterialTheme.typography.titleSmall)
                                    Text(draft.songTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                            }
                        }
                    }
                }
                if (matchingSongs.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            if (loadingLibrary && localSongs.isEmpty()) {
                                CircularProgressIndicator()
                            } else {
                                Text(stringResource(
                                    if (localSongs.isEmpty()) R.string.karaoke_no_local_songs else R.string.karaoke_no_matches
                                ))
                            }
                        }
                    }
                }
                items(matchingSongs, key = { "song-${it.id}" }) { song ->
                    val prepared = remember(song, separation) { separation.observe(song) }
                        .collectAsStateWithLifecycle(initialValue = null).value?.result != null
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onSong(song) }
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OptimizedAlbumArt(
                            uri = song.albumArtUriString,
                            title = song.title,
                            modifier = Modifier.size(46.dp).clip(RoundedCornerShape(9.dp)),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(song.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.displayArtist, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (prepared) {
                            Text(
                                stringResource(R.string.karaoke_backing_ready),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}
