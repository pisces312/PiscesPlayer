package com.pisces312.piscesplayer.presentation.home

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.home.HomeCard
import com.pisces312.piscesplayer.data.home.HomeCardType
import com.pisces312.piscesplayer.data.model.Playlist
import com.pisces312.piscesplayer.presentation.components.rememberModalSheetState
import com.pisces312.piscesplayer.presentation.navigation.HomeCardShortcutResolver
import com.pisces312.piscesplayer.utils.AppShortcutManager
import com.pisces312.piscesplayer.utils.HomeShortcutIconFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeShortcutSheet(
    cards: List<HomeCard>,
    playlists: Map<String, Playlist>?,
    shortcutManager: AppShortcutManager,
    onDismiss: () -> Unit,
    onAddCards: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pins by shortcutManager.homePins.collectAsStateWithLifecycle()
    val requesting = remember { mutableStateMapOf<String, Unit>() }
    var queried by remember { mutableStateOf(false) }

    LaunchedEffect(shortcutManager, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            shortcutManager.refreshHomePins()
            queried = true
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.home_grid_shortcut_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            when {
                pins.queryFailed -> {
                    Text(
                        text = stringResource(R.string.home_grid_shortcut_query_failed),
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                    TextButton(
                        onClick = { scope.launch { shortcutManager.refreshHomePins() } },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) {
                        Text(stringResource(R.string.home_grid_shortcut_retry))
                    }
                }
                pins.supported == false -> Text(
                    text = stringResource(R.string.home_grid_shortcut_unsupported),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            if (cards.isEmpty()) {
                Text(
                    text = stringResource(R.string.home_grid_shortcut_empty),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                TextButton(onClick = onAddCards, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(stringResource(R.string.home_grid_add_card))
                }
            } else {
                LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                    items(cards, key = { it.uid }) { card ->
                        val spec = HomeCardCatalog.forType(card.type)
                        val isPlaylist = card.type == HomeCardType.PLAYLIST
                        val playlist = card.targetId?.let { playlists?.get(it) }
                        val missingPlaylist = isPlaylist && playlists != null && playlist == null
                        val title = playlist?.name?.takeIf { it.isNotBlank() } ?: stringResource(spec.nameRes)
                        val subtitle = when {
                            playlist != null -> stringResource(R.string.home_grid_playlist_tracks_format, playlist.songIds.size)
                            missingPlaylist -> stringResource(R.string.home_grid_shortcut_missing_playlist)
                            isPlaylist -> stringResource(R.string.home_grid_shortcut_loading_playlist)
                            spec.subtitleRes != null -> stringResource(spec.subtitleRes)
                            else -> stringResource(R.string.home_grid_shortcut_opens, title)
                        }
                        val id = HomeCardShortcutResolver.shortcutId(card)
                        val pinned = id != null && id in pins.pinnedIds.orEmpty()
                        val action = when {
                            missingPlaylist -> R.string.home_grid_shortcut_unavailable
                            id == null -> R.string.home_grid_shortcut_coming_soon
                            else -> R.string.home_grid_shortcut_add
                        }
                        ListItem(
                            leadingContent = { HomeShortcutIconPreview(card.type) },
                            supportingContent = {
                                Column {
                                    Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (pinned) Text(stringResource(R.string.home_grid_shortcut_pinned))
                                }
                            },
                            trailingContent = {
                                TextButton(
                                    enabled = queried && pins.pinnedIds != null && pins.supported == true &&
                                        id != null && id !in requesting && (!isPlaylist || playlist != null),
                                    onClick = {
                                        if (id != null && requesting.put(id, Unit) == null) {
                                            scope.launch {
                                                try {
                                                    when (shortcutManager.pinHomeCard(card, title)) {
                                                        AppShortcutManager.PinResult.Requested -> delay(1_000)
                                                        AppShortcutManager.PinResult.Unsupported -> Toast.makeText(
                                                            context, R.string.home_grid_shortcut_unsupported, Toast.LENGTH_SHORT,
                                                        ).show()
                                                        AppShortcutManager.PinResult.Failed -> Toast.makeText(
                                                            context, R.string.home_grid_shortcut_request_failed, Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }
                                                } finally {
                                                    requesting.remove(id)
                                                }
                                            }
                                        }
                                    },
                                ) {
                                    Text(stringResource(action))
                                }
                            },
                        ) {
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Text(
                text = stringResource(R.string.home_grid_shortcut_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun HomeShortcutIconPreview(type: HomeCardType) {
    val (background, glyph) = HomeShortcutIconFactory.style(type)
    Box(
        modifier = Modifier.size(36.dp).background(Color(background), MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(glyph), contentDescription = null, modifier = Modifier.size(21.dp), tint = Color.White)
    }
}
