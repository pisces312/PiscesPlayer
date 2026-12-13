package com.pisces312.piscesplayer.presentation.score

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
    val canDetect = song != null && song.duration >= MIN_SCORE_DETECTION_MS
    val engineVersion by recommendationViewModel.engineVersion.collectAsStateWithLifecycle()
    var detectionRequest by remember(song?.id, song?.contentUriString, song?.dateModified) { mutableIntStateOf(0) }
    val recommendation by produceState<ScoreRecommendation?>(
        null, song?.id, song?.contentUriString, song?.dateModified, canDetect, detectionRequest,
    ) {
        value = null
        if (song == null) return@produceState
        val lastUsed = if (detectionRequest == 0) recommendationViewModel.lastUsed(song) else null
        if (lastUsed != null) {
            value = lastUsed
        } else if (canDetect && (engineVersion != null || detectionRequest > 0)) {
            value = ScoreRecommendation.Checking
            value = if (recommendationViewModel.requestEngine()) recommendationViewModel.detect(song) else null
        }
    }
    val current = recommendation
    val piano = when (current) {
        is ScoreRecommendation.LastUsed -> current.piano
        is ScoreRecommendation.Detected -> current.outcome.piano
        else -> null
    }
    val badge = if (current is ScoreRecommendation.LastUsed) {
        R.string.score_choice_last_used
    } else {
        R.string.score_choice_recommended
    }
    val detectionStatus = when (current) {
        ScoreRecommendation.Checking -> stringResource(R.string.score_choice_checking)
        is ScoreRecommendation.Detected -> {
            val label = when (current.outcome) {
                ScoreDetection.PIANO, ScoreDetection.FULL_RECORDING -> R.string.score_choice_detection_elapsed
                ScoreDetection.INCONCLUSIVE -> R.string.score_choice_detection_inconclusive
                ScoreDetection.TIMED_OUT -> R.string.score_choice_detection_timeout
                ScoreDetection.UNAVAILABLE -> R.string.score_choice_detection_unavailable
            }
            stringResource(label, current.elapsedMs)
        }
        else -> null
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
                    Icons.Rounded.GraphicEq, badge.takeIf { piano == false }) { onOriginal(false) }
                ScoreChoiceItem(R.string.piano_solo, R.string.score_choice_piano_summary,
                    Icons.Rounded.Piano, badge.takeIf { piano == true }) { onOriginal(true) }
            }
            if (detectionStatus != null) {
                Text(
                    detectionStatus,
                    Modifier.padding(horizontal = 24.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = if (canDetect) Arrangement.SpaceBetween else Arrangement.End,
            ) {
                if (canDetect) {
                    TextButton(onClick = { detectionRequest++ }, enabled = current != ScoreRecommendation.Checking) {
                        Text(stringResource(R.string.score_choice_redetect))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.stem_cancel))
                }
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
