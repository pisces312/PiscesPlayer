package com.pisces312.piscesplayer.presentation.karaoke

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.karaoke.KaraokeExportFormat
import com.pisces312.piscesplayer.data.karaoke.KaraokeStagePhase
import com.pisces312.piscesplayer.data.karaoke.KaraokeStageSession
import com.pisces312.piscesplayer.data.karaoke.KaraokeStageState
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import com.pisces312.piscesplayer.ui.theme.RoundedSans
import com.pisces312.piscesplayer.utils.formatDuration
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
internal fun KaraokeConsole(
    playerViewModel: PlayerViewModel,
    session: KaraokeStageSession,
    state: KaraokeStageState,
    song: Song?,
    showMix: Boolean,
) {
    val phase = state.phase
    val ready = phase == KaraokeStagePhase.READY
    val reviewing = phase == KaraokeStagePhase.REVIEW
    val showReview = reviewing || phase == KaraokeStagePhase.EXPORTING ||
        (phase == KaraokeStagePhase.FINISHING && song == null)
    val context = LocalContext.current
    var showDraftPrompt by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var showFormats by rememberSaveable { mutableStateOf(false) }
    var exportFormat by rememberSaveable { mutableStateOf(KaraokeExportFormat.WAV) }
    var seekPreview by remember(song?.id, showReview, phase) { mutableStateOf<Long?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && session.state.value.song?.id == song?.id) session.startRecording()
        else if (!granted) playerViewModel.sendToast(context.getString(R.string.karaoke_permission_denied))
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) session.export(folder, exportFormat)
    }
    val requestRecording = {
        when {
            state.draft != null -> showDraftPrompt = true
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                session.startRecording()
            else -> {
                if (state.isPlaying) session.interrupt()
                permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (showReview) {
                ReviewArtwork(state)
            } else if (song != null) {
                KaraokeLyrics(
                    playerViewModel = playerViewModel,
                    session = session,
                    song = song,
                        positionMs = state.positionMs,
                    seekPreview = seekPreview,
                    isPlaying = state.isPlaying,
                    editable = ready,
                )
            }
            if (phase == KaraokeStagePhase.COUNTDOWN) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = CircleShape,
                    modifier = Modifier.size(116.dp).semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (state.countdown > 0) {
                            Text(state.countdown.toString(), style = MaterialTheme.typography.displayLarge, fontFamily = RoundedSans)
                        } else {
                            CircularProgressIndicator(Modifier.size(34.dp))
                        }
                    }
                }
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val canSeek = ready || reviewing
            KaraokeTimeline(
                position = seekPreview ?: state.positionMs,
                duration = state.durationMs,
                enabled = canSeek,
                onSeekPreview = { seekPreview = it },
                onSeek = {
                    seekPreview?.let(session::seek)
                    seekPreview = null
                },
            )
            if (showMix && (!showReview || state.draft?.legacyMix != true)) {
                KaraokeMixer(session, state, showReview, canSeek)
            }
            when (phase) {
                KaraokeStagePhase.READY -> {
                    if (state.draft != null) {
                        TextButton(onClick = session::openDraft, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            Text(stringResource(R.string.karaoke_latest_draft))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { session.seek(0) }) {
                            Text(stringResource(R.string.karaoke_restart))
                        }
                        StagePlayButton(state.isPlaying, rehearse = true, onClick = session::togglePlayback)
                        Button(onClick = requestRecording) {
                            Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.karaoke_record), modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
                KaraokeStagePhase.REVIEW -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { confirmDiscard = true }) {
                        Text(stringResource(R.string.karaoke_discard_short))
                    }
                    StagePlayButton(state.isPlaying, onClick = session::togglePlayback)
                    Button(onClick = { showFormats = true }) { Text(stringResource(R.string.action_export)) }
                }
                KaraokeStagePhase.COUNTDOWN, KaraokeStagePhase.RECORDING -> Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val recording = phase == KaraokeStagePhase.RECORDING
                    val status = if (recording) {
                        stringResource(R.string.karaoke_recording_elapsed, formatDuration(state.recordingElapsedMs))
                    } else {
                        stringResource(R.string.karaoke_starting)
                    }
                    Text(
                        status,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    FilledTonalButton(onClick = session::stopRecording) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            stringResource(if (recording) R.string.karaoke_stop_recording else R.string.cancel),
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
                KaraokeStagePhase.PITCHING -> ConsoleStatus(R.string.karaoke_pitch_preparing)
                KaraokeStagePhase.FINISHING -> ConsoleStatus(R.string.karaoke_finishing)
                KaraokeStagePhase.EXPORTING -> {
                    ConsoleStatus(R.string.karaoke_exporting)
                    TextButton(onClick = session::cancelExport, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }

    if (showDraftPrompt) {
        AlertDialog(
            onDismissRequest = { showDraftPrompt = false },
            title = { Text(stringResource(R.string.karaoke_latest_draft)) },
            text = { Text(stringResource(R.string.karaoke_keep_draft_prompt)) },
            confirmButton = {
                TextButton(onClick = {
                    showDraftPrompt = false
                    session.openDraft()
                }) { Text(stringResource(R.string.karaoke_review)) }
            },
            dismissButton = {
                TextButton(onClick = { showDraftPrompt = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.karaoke_discard)) },
            text = { Text(stringResource(R.string.karaoke_discard_detail)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    session.discardDraft()
                }) { Text(stringResource(R.string.karaoke_discard_short)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (showFormats) {
        fun choose(format: KaraokeExportFormat) {
            showFormats = false
            exportFormat = format
            folderPicker.launch(null)
        }
        AlertDialog(
            onDismissRequest = { showFormats = false },
            title = { Text(stringResource(R.string.karaoke_export_format)) },
            text = {
                if (!session.mp3Available) Text(stringResource(R.string.karaoke_mp3_unavailable))
            },
            confirmButton = {
                if (session.mp3Available) TextButton(onClick = { choose(KaraokeExportFormat.MP3) }) {
                    Text(stringResource(R.string.karaoke_export_mp3))
                } else TextButton(onClick = { choose(KaraokeExportFormat.WAV) }) {
                    Text(stringResource(R.string.karaoke_export_wav))
                }
            },
            dismissButton = {
                if (session.mp3Available) TextButton(onClick = { choose(KaraokeExportFormat.WAV) }) {
                    Text(stringResource(R.string.karaoke_export_wav))
                }
            },
        )
    }
}

@Composable
private fun ReviewArtwork(state: KaraokeStageState) {
    val draft = state.draft ?: return
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier.size(110.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Headphones,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        val key = if (draft.legacyMix) stringResource(R.string.karaoke_legacy_mix)
            else stringResource(R.string.karaoke_take_pitch, pitchLabel(draft.semitones))
        Text(
            key,
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleMedium,
        )
        if (draft.interrupted) {
            Text(
                stringResource(R.string.karaoke_interrupted),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun KaraokeTimeline(
    position: Long,
    duration: Long,
    enabled: Boolean,
    onSeekPreview: (Long) -> Unit,
    onSeek: () -> Unit,
) {
    val label = stringResource(R.string.karaoke_position)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(formatDuration(position), style = MaterialTheme.typography.labelSmall)
        Slider(
            value = position.coerceIn(0L, duration.coerceAtLeast(0L)).toFloat(),
            valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
            onValueChange = { onSeekPreview(it.roundToLong()) },
            onValueChangeFinished = onSeek,
            enabled = enabled && duration > 0,
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
        )
        Text(formatDuration(duration), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun KaraokeMixer(
    session: KaraokeStageSession,
    state: KaraokeStageState,
    reviewing: Boolean,
    enabled: Boolean,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(22.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                GainFader(
                    label = stringResource(R.string.stem_accompaniment),
                    value = state.backingGain,
                    enabled = enabled,
                    onChange = session::setBackingGain,
                    modifier = Modifier.weight(1f),
                )
                GainFader(
                    label = stringResource(if (reviewing) R.string.karaoke_my_voice else R.string.karaoke_guide_voice),
                    value = state.secondaryGain,
                    enabled = enabled,
                    onChange = session::setSecondaryGain,
                    modifier = Modifier.weight(1f),
                    secondary = true,
                )
            }
            if (!reviewing) {
                val pitchEnabled = enabled && !state.isPlaying
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.karaoke_pitch),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { session.setPitch(state.pitch - 1) },
                        enabled = pitchEnabled && state.pitch > -4,
                    ) {
                        Icon(Icons.Rounded.Remove, stringResource(R.string.karaoke_pitch_down))
                    }
                    TextButton(onClick = { session.setPitch(0) }, enabled = pitchEnabled && state.pitch != 0) {
                        Text(pitchLabel(state.pitch), fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(
                        onClick = { session.setPitch(state.pitch + 1) },
                        enabled = pitchEnabled && state.pitch < 4,
                    ) {
                        Icon(Icons.Rounded.Add, stringResource(R.string.karaoke_pitch_up))
                    }
                }
            }
        }
    }
}

@Composable
private fun GainFader(
    label: String,
    value: Float,
    enabled: Boolean,
    onChange: (Float) -> Unit,
    modifier: Modifier,
    secondary: Boolean = false,
) {
    val accent = if (secondary) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(
                stringResource(R.string.stem_percent, (value * 100).roundToInt()),
                color = accent,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        )
    }
}

@Composable
private fun StagePlayButton(isPlaying: Boolean, rehearse: Boolean = false, onClick: () -> Unit) {
    val label = when {
        isPlaying -> R.string.cd_pause
        rehearse -> R.string.karaoke_rehearse
        else -> R.string.cd_play
    }
    FilledTonalButton(onClick = onClick) {
        Icon(
            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Text(stringResource(label), modifier = Modifier.padding(start = 5.dp))
    }
}

@Composable
private fun ConsoleStatus(message: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        Text(stringResource(message), fontSize = 14.sp)
    }
}

@Composable
private fun pitchLabel(semitones: Int): String = when {
    semitones == 0 -> stringResource(R.string.karaoke_original_pitch)
    semitones > 0 -> stringResource(R.string.karaoke_pitch_positive, semitones)
    else -> stringResource(R.string.karaoke_pitch_negative, -semitones)
}
