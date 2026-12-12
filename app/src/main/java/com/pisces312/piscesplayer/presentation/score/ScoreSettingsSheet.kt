package com.pisces312.piscesplayer.presentation.score

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.game.VocalNoteProfile
import com.pisces312.piscesplayer.data.score.AccompanimentPattern
import com.pisces312.piscesplayer.data.score.MelodyNotation
import com.pisces312.piscesplayer.data.score.MelodyQuantization
import com.pisces312.piscesplayer.data.score.MelodyVersionData
import com.pisces312.piscesplayer.presentation.components.AnalysisVersionsDialog
import com.pisces312.piscesplayer.presentation.components.displayName
import com.pisces312.piscesplayer.presentation.components.rememberModalSheetState

private enum class SettingsPage(val title: Int) {
    MAIN(R.string.score_settings_title),
    GRID(R.string.melody_score_adjust_grid),
    PROFILE(R.string.score_profile_regenerate),
    VERSIONS(R.string.score_versions),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScoreSettingsSheet(
    ready: MelodyScoreState.Ready,
    versions: AnalysisVersions<MelodyVersionData>?,
    hasMidi: Boolean,
    hasAccompaniment: Boolean,
    pattern: AccompanimentPattern,
    transpose: Int,
    onArrangementChange: (AccompanimentPattern, Int) -> Unit,
    onNotation: (MelodyNotation) -> Unit,
    onRegenerate: (VocalNoteProfile) -> Unit,
    onVersionsChange: ((AnalysisVersions<MelodyVersionData>) -> AnalysisVersions<MelodyVersionData>) -> Unit,
    onOpenChords: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (page != SettingsPage.MAIN) {
                    IconButton(onClick = { page = SettingsPage.MAIN }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.chord_progression_back))
                    }
                }
                Text(stringResource(page.title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.score_version_close))
                }
            }
            if (page == SettingsPage.VERSIONS && versions != null) {
                AnalysisVersionsDialog(
                    versions = versions,
                    details = { entry ->
                        stringResource(R.string.score_melody_version_summary, stringResource(entry.profile.label()),
                            entry.notation.meter, stringResource(entry.notation.quantization.label()))
                    },
                    onDismiss = onDismiss,
                    onChange = onVersionsChange,
                    inSheet = true,
                )
            } else {
                key(page) {
                    Column(Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (page) {
                            SettingsPage.MAIN -> {
                                if (hasMidi) {
                                    Text(stringResource(R.string.score_settings_audition), style = MaterialTheme.typography.titleSmall)
                                    if (hasAccompaniment) {
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            for (option in AccompanimentPattern.entries) {
                                                FilterChip(
                                                    selected = option == pattern,
                                                    onClick = { if (option != pattern) onArrangementChange(option, transpose) },
                                                    label = { Text(stringResource(option.label())) },
                                                )
                                            }
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(enabled = transpose > -12, onClick = { onArrangementChange(pattern, transpose - 1) }) {
                                            Icon(Icons.Rounded.Remove, stringResource(R.string.chord_progression_transpose_down))
                                        }
                                        Text(stringResource(R.string.score_midi_transpose, transpose))
                                        IconButton(enabled = transpose < 12, onClick = { onArrangementChange(pattern, transpose + 1) }) {
                                            Icon(Icons.Rounded.Add, stringResource(R.string.chord_progression_transpose_up))
                                        }
                                    }
                                    HorizontalDivider()
                                }
                                Text(stringResource(R.string.score_settings_notation), style = MaterialTheme.typography.titleSmall)
                                TextButton(onClick = { page = SettingsPage.GRID }) {
                                    Text(stringResource(R.string.melody_score_adjust_grid))
                                }
                                if (ready.input.originalAudio) {
                                    Text(stringResource(R.string.original_score_draft), style = MaterialTheme.typography.bodySmall)
                                } else {
                                    TextButton(onClick = { page = SettingsPage.PROFILE }) {
                                        Text(stringResource(R.string.score_profile_regenerate))
                                    }
                                    if (onOpenChords != null) {
                                        TextButton(onClick = onOpenChords) {
                                            Text(stringResource(R.string.chord_progression_title))
                                        }
                                    }
                                    versions?.active?.let { version ->
                                        TextButton(enabled = !ready.draft, onClick = { page = SettingsPage.VERSIONS }) {
                                            Column {
                                                Text(stringResource(R.string.score_versions))
                                                Text(version.displayName(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }
                            }
                            SettingsPage.GRID -> BeatGridSettings(ready, onNotation)
                            SettingsPage.PROFILE -> VocalProfileSettings(ready.result.profile, onRegenerate)
                            SettingsPage.VERSIONS -> Unit
                        }
                    }
                }
            }
        }
    }
}

private fun AccompanimentPattern.label(): Int = when (this) {
    AccompanimentPattern.BLOCK -> R.string.score_pattern_block
    AccompanimentPattern.BASS_CHORD -> R.string.score_pattern_bass_chord
    AccompanimentPattern.ARPEGGIO -> R.string.score_pattern_arpeggio
}

@Composable
private fun VocalProfileSettings(initial: VocalNoteProfile, onApply: (VocalNoteProfile) -> Unit) {
    var profile by rememberSaveable { mutableStateOf(initial) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.score_profile_description))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (value in VocalNoteProfile.entries) {
                FilterChip(
                    selected = profile == value,
                    onClick = { profile = value },
                    label = { Text(stringResource(value.label())) },
                )
            }
        }
        Button(onClick = { onApply(profile) }) { Text(stringResource(R.string.score_version_preview)) }
    }
}

private fun VocalNoteProfile.label(): Int = when (this) {
    VocalNoteProfile.CLEAN -> R.string.score_profile_clean
    VocalNoteProfile.STANDARD -> R.string.score_profile_standard
    VocalNoteProfile.DETAILED -> R.string.score_profile_detailed
}

private fun MelodyQuantization.label(): Int = when (this) {
    MelodyQuantization.SIXTEENTH -> R.string.score_notation_sixteenth
    MelodyQuantization.EIGHTH -> R.string.score_notation_eighth
}

@Composable
private fun BeatGridSettings(
    ready: MelodyScoreState.Ready,
    onApply: (MelodyNotation) -> Unit,
) {
    val notation = ready.result.notation
    var meter by rememberSaveable { mutableIntStateOf(notation.meter) }
    var downbeat by rememberSaveable { mutableIntStateOf(notation.downbeat) }
    var beatOffset by rememberSaveable { mutableIntStateOf(notation.offsetMs) }
    var quantization by rememberSaveable { mutableStateOf(notation.quantization) }
    var triplets by rememberSaveable { mutableStateOf(notation.detectTriplets) }
    val firstBeat = (ready.input.beatsMs.getOrNull(downbeat) ?: 0) + beatOffset
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(if (notation == MelodyNotation.estimated(ready.input))
                R.string.melody_score_estimated_grid else R.string.score_notation_adjusted),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(stringResource(R.string.melody_score_meter))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (value in 2..4) {
                FilterChip(
                    selected = value == meter,
                    onClick = {
                        meter = value
                        downbeat = downbeat.coerceAtMost(value - 1)
                    },
                    label = { Text(stringResource(R.string.melody_score_meter_value, value)) },
                )
            }
        }
        Text(stringResource(R.string.melody_score_downbeat))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = downbeat > 0, onClick = { downbeat-- }) {
                Icon(Icons.Rounded.Remove, stringResource(R.string.melody_score_shift_earlier))
            }
            Text(formatMelodyTime(firstBeat.coerceAtLeast(0)), style = MaterialTheme.typography.titleSmall)
            IconButton(
                enabled = downbeat < meter - 1 && downbeat + 1 < ready.input.beatsMs.size,
                onClick = { downbeat++ },
            ) {
                Icon(Icons.Rounded.Add, stringResource(R.string.melody_score_shift_later))
            }
        }
        Text(stringResource(R.string.original_score_grid_offset))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = beatOffset > -500, onClick = { beatOffset -= 25 }) {
                Icon(Icons.Rounded.Remove, stringResource(R.string.original_score_grid_earlier))
            }
            Text(stringResource(R.string.original_score_grid_offset_value, beatOffset))
            IconButton(enabled = beatOffset < 500, onClick = { beatOffset += 25 }) {
                Icon(Icons.Rounded.Add, stringResource(R.string.original_score_grid_later))
            }
        }
        if (!ready.input.originalAudio) {
            Text(stringResource(R.string.score_notation_quantization))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (value in MelodyQuantization.entries) {
                    FilterChip(
                        selected = quantization == value,
                        onClick = { quantization = value },
                        label = { Text(stringResource(value.label())) },
                    )
                }
            }
            FilterChip(
                selected = triplets,
                onClick = { triplets = !triplets },
                label = { Text(stringResource(R.string.score_notation_triplets)) },
            )
        }
        TextButton(onClick = {
            meter = ready.input.beatsPerBar
            downbeat = ready.input.downbeatIndex
            beatOffset = 0
            quantization = MelodyQuantization.SIXTEENTH
            triplets = true
        }, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text(stringResource(R.string.melody_score_reset_grid))
        }
        Button(onClick = { onApply(MelodyNotation(meter, downbeat, beatOffset, quantization, triplets)) }) {
            Text(stringResource(if (ready.input.originalAudio) R.string.chord_progression_save else R.string.score_version_preview))
        }
    }
}
