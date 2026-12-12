package com.pisces312.piscesplayer.presentation.score

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.score.ScoreAudition

@Composable
internal fun ScorePlaybackBar(
    auditions: List<ScoreAudition>,
    selection: ScoreAudition?,
    playing: Boolean,
    loading: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    onSelect: (ScoreAudition?) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(enabled = enabled && !loading, onClick = onToggle) {
            if (loading) {
                val status = stringResource(R.string.score_midi_loading)
                CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = status }, strokeWidth = 2.dp)
            } else Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                stringResource(if (playing) R.string.score_transport_pause else R.string.score_transport_play),
            )
        }
        Box(Modifier.weight(1f)) {
            if (auditions.isEmpty()) {
                Text(sourceLabel(null), Modifier.padding(horizontal = 12.dp))
            } else {
                TextButton(enabled = enabled, onClick = { choosing = true }) {
                    Text(sourceLabel(selection), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
                }
            }
            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                for (source in listOf(null) + auditions) {
                    DropdownMenuItem(
                        text = { Text(sourceLabel(source)) },
                        modifier = Modifier.semantics { selected = source == selection },
                        trailingIcon = {
                            if (source == selection) Icon(Icons.Rounded.Check, contentDescription = null)
                        },
                        onClick = {
                            choosing = false
                            onSelect(source)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun sourceLabel(source: ScoreAudition?): String {
    val label = when (source) {
        null -> return stringResource(R.string.score_original_track)
        ScoreAudition.MELODY -> R.string.score_part_melody
        ScoreAudition.ACCOMPANIMENT -> R.string.score_part_accompaniment
        ScoreAudition.ENSEMBLE -> R.string.score_part_ensemble
        ScoreAudition.ORIGINAL -> return stringResource(R.string.score_midi_audition)
    }
    return stringResource(R.string.score_transport_midi_source, stringResource(label))
}
