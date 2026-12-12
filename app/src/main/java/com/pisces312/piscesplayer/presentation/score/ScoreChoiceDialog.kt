package com.pisces312.piscesplayer.presentation.score

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel

@Composable
internal fun ScoreChoiceDialog(
    songId: String,
    playerViewModel: PlayerViewModel,
    recommendationViewModel: ScoreRecommendationViewModel,
    onDismiss: () -> Unit,
    onMelody: () -> Unit,
    onOriginal: (piano: Boolean) -> Unit,
) {
    val playback by playerViewModel.stablePlayerState.collectAsStateWithLifecycle()
    val observedSong by remember(songId) { playerViewModel.observeSong(songId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val song = (observedSong ?: playback.currentSong?.takeIf { it.id == songId })
        ?.takeIf(playerViewModel.stemSeparation::supports)
    val recommendation by produceState<ScoreRecommendation?>(null, song?.contentUriString, song?.dateModified) {
        value = song?.let { recommendationViewModel.recommend(it) }
    }
    val badge = when (recommendation?.remembered) {
        true -> R.string.score_choice_last_used
        false -> R.string.score_choice_recommended
        null -> null
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Text(
                stringResource(R.string.score_choice_title),
                Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                style = MaterialTheme.typography.headlineSmall,
            )
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                ScoreChoiceItem(R.string.score_choice_melody, R.string.score_choice_melody_summary,
                    Icons.Rounded.LibraryMusic, onClick = onMelody)
                ScoreChoiceItem(R.string.score_choice_original, R.string.score_choice_original_summary,
                    Icons.Rounded.GraphicEq, badge.takeIf { recommendation?.piano == false }) { onOriginal(false) }
                ScoreChoiceItem(R.string.piano_solo, R.string.score_choice_piano_summary,
                    Icons.Rounded.Piano, badge.takeIf { recommendation?.piano == true }) { onOriginal(true) }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).padding(end = 16.dp)) {
                Text(stringResource(R.string.stem_cancel))
            }
        }
    }
}

@Composable
private fun ScoreChoiceItem(title: Int, summary: Int, icon: ImageVector, badge: Int? = null, onClick: () -> Unit) {
    ListItem(
        supportingContent = { Text(stringResource(summary)) },
        overlineContent = badge?.let { label ->
            { Text(stringResource(label), color = MaterialTheme.colorScheme.primary) }
        },
        leadingContent = { Icon(icon, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
    ) { Text(stringResource(title)) }
}
