package com.pisces312.piscesplayer.presentation.voice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.voice.VOICE_COMMAND_WINDOW_MS
import com.pisces312.piscesplayer.data.voice.VOICE_LEVEL_BARS
import com.pisces312.piscesplayer.data.voice.VOICE_ZERO_LEVELS
import com.pisces312.piscesplayer.data.voice.VoiceCommand

private val CUE_PREVIEW_BARS = listOf(0.2f, 0.35f, 0.5f, 0.3f, 0.45f, 0.32f, 0.5f, 0.3f, 0.18f)

/**
 * Non-modal listening card. Never draws a full-screen scrim or pointer blocker, so playback controls
 * underneath stay reachable and can take over (which cancels the voice turn).
 */
@Composable
internal fun VoiceListeningOverlay(
    assistant: VoiceAssistantController,
    anchorTop: Boolean,
    modifier: Modifier = Modifier,
) {
    val overlay by assistant.overlay.collectAsStateWithLifecycle()

    val listeningTitle = stringResource(R.string.voice_listening_title)
    val cueSubtitle = stringResource(R.string.voice_cue_wait_subtitle)
    val examples = stringResource(R.string.voice_command_examples)
    val executed = stringResource(R.string.voice_command_executed)
    val noCommand = stringResource(R.string.voice_no_command)
    val resumed = stringResource(R.string.voice_turn_resumed)
    val nothing = stringResource(R.string.voice_turn_not_executed)
    val cancelDescription = stringResource(R.string.voice_cancel_command)
    val labelNext = stringResource(R.string.voice_cmd_next)
    val labelPrevious = stringResource(R.string.voice_cmd_previous)
    val labelPause = stringResource(R.string.voice_cmd_pause)
    val labelStop = stringResource(R.string.voice_cmd_stop)
    val labelRestart = stringResource(R.string.voice_cmd_restart)
    val labelShuffle = stringResource(R.string.voice_cmd_shuffle)
    val labelPlay = stringResource(R.string.voice_cmd_play)

    val title = when (overlay.stage) {
        VoiceOverlayStage.CUE, VoiceOverlayStage.LISTENING -> listeningTitle
        VoiceOverlayStage.CONFIRMED -> when (overlay.command) {
            VoiceCommand.NEXT -> labelNext
            VoiceCommand.PREVIOUS -> labelPrevious
            VoiceCommand.PAUSE -> labelPause
            VoiceCommand.STOP -> labelStop
            VoiceCommand.RESTART -> labelRestart
            VoiceCommand.SHUFFLE -> labelShuffle
            VoiceCommand.PLAY -> labelPlay
            null -> executed
        }
        VoiceOverlayStage.TIMEOUT -> noCommand
    }
    val subtitle = when (overlay.stage) {
        VoiceOverlayStage.CUE -> cueSubtitle
        VoiceOverlayStage.LISTENING -> examples
        VoiceOverlayStage.CONFIRMED -> executed
        VoiceOverlayStage.TIMEOUT -> if (overlay.wasPlaying) resumed else nothing
    }

    val isListening = overlay.stage == VoiceOverlayStage.LISTENING
    val progress = remember(overlay.turnId) { Animatable(1f) }
    LaunchedEffect(overlay.turnId, isListening) {
        if (isListening) {
            progress.snapTo(1f)
            progress.animateTo(0f, tween(VOICE_COMMAND_WINDOW_MS.toInt(), easing = LinearEasing))
        }
    }

    AnimatedVisibility(
        visible = overlay.visible,
        modifier = modifier,
        enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { if (anchorTop) -it / 3 else it / 3 },
        exit = fadeOut(tween(220)) + slideOutVertically(tween(220)) { if (anchorTop) -it / 3 else it / 3 },
    ) {
        val accent = MaterialTheme.colorScheme.primary
        val borderColor = when (overlay.stage) {
            VoiceOverlayStage.CUE, VoiceOverlayStage.LISTENING -> accent.copy(alpha = 0.45f)
            VoiceOverlayStage.CONFIRMED -> accent
            VoiceOverlayStage.TIMEOUT -> MaterialTheme.colorScheme.outlineVariant
        }
        Surface(
            onClick = assistant::cancelTurn,
            modifier = Modifier.fillMaxWidth().height(76.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 12.dp, end = 6.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val badgeBg = if (overlay.stage == VoiceOverlayStage.TIMEOUT) {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    }
                    val badgeFg = if (overlay.stage == VoiceOverlayStage.TIMEOUT) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                    Box(
                        modifier = Modifier.size(38.dp).clip(CircleShape).background(badgeBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (overlay.stage == VoiceOverlayStage.CONFIRMED) {
                                Icons.Rounded.Check
                            } else {
                                Icons.Rounded.Mic
                            },
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = badgeFg,
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    val barValues = when (overlay.stage) {
                        VoiceOverlayStage.CUE -> CUE_PREVIEW_BARS
                        VoiceOverlayStage.LISTENING -> overlay.levels
                        else -> VOICE_ZERO_LEVELS
                    }
                    val barColor = if (overlay.stage == VoiceOverlayStage.TIMEOUT) {
                        MaterialTheme.colorScheme.outlineVariant
                    } else {
                        accent
                    }
                    Row(
                        modifier = Modifier
                            .width(60.dp)
                            .height(28.dp)
                            .alpha(if (overlay.stage == VoiceOverlayStage.CUE) 0.5f else 1f),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(VOICE_LEVEL_BARS) { index ->
                            val scale = 0.12f + barValues.getOrElse(index) { 0f }.coerceIn(0f, 1f) * 0.88f
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(24.dp)
                                    .graphicsLayer { scaleY = scale }
                                    .background(barColor, RoundedCornerShape(2.dp)),
                            )
                        }
                    }

                    IconButton(
                        onClick = assistant::cancelTurn,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = cancelDescription,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (overlay.stage == VoiceOverlayStage.CUE || overlay.stage == VoiceOverlayStage.LISTENING) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(if (isListening) progress.value.coerceIn(0f, 1f) else 1f)
                                .fillMaxHeight()
                                .background(accent),
                        )
                    }
                }
            }
        }
    }
}
