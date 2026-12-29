package com.pisces312.piscesplayer.presentation.talkingpiano

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.talkingpiano.MAX_TALKING_PIANO_CLIP_MS
import com.pisces312.piscesplayer.data.talkingpiano.VocalRange
import com.pisces312.piscesplayer.data.talkingpiano.VocalWaveform
import com.pisces312.piscesplayer.presentation.components.rememberModalSheetState
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.sqrt

@Composable
internal fun TalkingPianoRecording(session: TalkingPianoSession) {
    val recording by session.recording.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.talking_piano_recording), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(
                    R.string.talking_piano_clock,
                    clockText(recording.elapsedMs),
                    clockText(MAX_TALKING_PIANO_CLIP_MS),
                ),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        val description = stringResource(R.string.talking_piano_record_waveform)
        Canvas(Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(12.dp))
            .semantics { contentDescription = description }) {
            drawRect(colors.surfaceContainerHighest)
            val recordedWidth = size.width * (recording.elapsedMs.toFloat() / MAX_TALKING_PIANO_CLIP_MS)
            drawLine(colors.outlineVariant, center.copy(x = 0f), center.copy(x = size.width))
            drawPeaks(recording.peaks, recordedWidth, colors.primary)
        }
        Text(
            stringResource(if (recording.quiet) R.string.talking_piano_record_quiet else R.string.talking_piano_record_level),
            style = MaterialTheme.typography.labelLarge,
        )
        LinearProgressIndicator(
            progress = { sqrt(recording.level).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            OutlinedButton(onClick = session::cancelRecording) {
                Text(stringResource(R.string.talking_piano_cancel))
            }
            Button(onClick = session::finishRecording, enabled = recording.elapsedMs > 0) {
                Text(stringResource(R.string.talking_piano_finish_recording))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TalkingPianoVocalEditor(session: TalkingPianoSession) {
    val song = session.vocalSong ?: return
    val waveform = session.vocalWaveform
    ModalBottomSheet(
        onDismissRequest = session::closeVocals,
        sheetState = rememberModalSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.talking_piano_vocal_range), style = MaterialTheme.typography.titleLarge)
            Text(song.title, style = MaterialTheme.typography.bodyLarge)
            if (waveform == null) {
                Text(stringResource(R.string.talking_piano_loading_waveform), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(onClick = session::closeVocals) { Text(stringResource(R.string.talking_piano_cancel)) }
            } else {
                VocalRangeControls(waveform, session)
            }
        }
    }
}

@Composable
private fun VocalRangeControls(waveform: VocalWaveform, session: TalkingPianoSession) {
    val trackMs = waveform.durationMs
    var range by remember(waveform) { mutableStateOf(VocalRange(0, minOf(MAX_TALKING_PIANO_CLIP_MS, trackMs))) }
    val onRange: (VocalRange) -> Unit = {
        if (it != range) {
            session.stopVocalPreview()
            range = it
        }
    }
    Text(
        stringResource(R.string.talking_piano_vocal_range_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    RangeWaveform(waveform, range, onRange) {
        if (session.previewing) session.previewPositionMs else null
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(clockText(0), style = MaterialTheme.typography.labelMedium)
        Text(clockText(trackMs), style = MaterialTheme.typography.labelMedium)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        RangeBoundary(
            range.startMs,
            R.string.talking_piano_range_start,
            range.adjustStart(range.startMs - STEP_MS, trackMs) != range,
            range.adjustStart(range.startMs + STEP_MS, trackMs) != range,
        ) { delta -> onRange(range.adjustStart(range.startMs + delta, trackMs)) }
        RangeBoundary(
            range.endMs,
            R.string.talking_piano_range_end,
            range.adjustEnd(range.endMs - STEP_MS, trackMs) != range,
            range.adjustEnd(range.endMs + STEP_MS, trackMs) != range,
        ) { delta -> onRange(range.adjustEnd(range.endMs + delta, trackMs)) }
    }
    Text(
        stringResource(R.string.talking_piano_range_length, range.durationMs / 1_000f),
        style = MaterialTheme.typography.labelLarge,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val label = when {
            session.previewing -> R.string.talking_piano_pause
            session.previewLoading -> R.string.talking_piano_cancel
            else -> R.string.talking_piano_loop_preview
        }
        OutlinedButton(onClick = { session.toggleVocalPreview(range) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(label))
        }
        Button(onClick = { session.importVocals(range) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.talking_piano_convert_selection))
        }
    }
}

@Composable
private fun RangeBoundary(
    millis: Long,
    label: Int,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onStep: (Long) -> Unit,
) {
    val name = stringResource(label)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.talking_piano_boundary, name, clockText(millis, decimals = true)))
        Row {
            IconButton(onClick = { onStep(-STEP_MS) }, enabled = canDecrease) {
                Icon(Icons.Rounded.Remove, stringResource(R.string.talking_piano_boundary_earlier, name))
            }
            IconButton(onClick = { onStep(STEP_MS) }, enabled = canIncrease) {
                Icon(Icons.Rounded.Add, stringResource(R.string.talking_piano_boundary_later, name))
            }
        }
    }
}

private const val STEP_MS = 500L

private enum class RangeDrag { START, END, WHOLE }

@Composable
private fun RangeWaveform(
    waveform: VocalWaveform,
    range: VocalRange,
    onRange: (VocalRange) -> Unit,
    previewOffset: () -> Float?,
) {
    val description = stringResource(R.string.talking_piano_vocal_waveform)
    val latestRange by rememberUpdatedState(range)
    val update by rememberUpdatedState(onRange)
    val colors = MaterialTheme.colorScheme
    val duration = waveform.durationMs
    Box(Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(12.dp))) {
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = description }
                .pointerInput(waveform) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun timeAt(x: Float) = (x.toDouble() * duration / size.width).roundToLong()
                        val current = latestRange
                        val startX = current.startMs.toFloat() / duration * size.width
                        val endX = current.endMs.toFloat() / duration * size.width
                        val x = down.position.x
                        val handle = minOf(18.dp.toPx(), (endX - startX) / 3).coerceAtLeast(2.dp.toPx())
                        var origin = current
                        val drag = when {
                            abs(x - startX) <= handle && abs(x - startX) <= abs(x - endX) -> RangeDrag.START
                            abs(x - endX) <= handle -> RangeDrag.END
                            else -> RangeDrag.WHOLE
                        }
                        if (drag == RangeDrag.WHOLE && x !in startX..endX) {
                            origin = current.moveTo(timeAt(x) - current.durationMs / 2, duration)
                            update(origin)
                        }
                        down.consume()
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val delta = timeAt(change.position.x - x)
                            update(when (drag) {
                                RangeDrag.START -> origin.adjustStart(origin.startMs + delta, duration)
                                RangeDrag.END -> origin.adjustEnd(origin.endMs + delta, duration)
                                RangeDrag.WHOLE -> origin.moveTo(origin.startMs + delta, duration)
                            })
                            change.consume()
                        } while (change.pressed)
                    }
                },
        ) {
            val start = range.startMs.toFloat() / duration * size.width
            val end = range.endMs.toFloat() / duration * size.width
            drawRect(colors.surfaceContainerHighest)
            drawRect(colors.primaryContainer, Offset(start, 0f), Size(end - start, size.height))
            drawLine(colors.outlineVariant, center.copy(x = 0f), center.copy(x = size.width))
            drawPeaks(waveform.peaks, size.width, colors.onSurfaceVariant)
            for (x in listOf(start, end)) {
                val edge = x.coerceIn(2.dp.toPx(), size.width - 2.dp.toPx())
                drawLine(colors.primary, Offset(edge, 0f), Offset(edge, size.height), strokeWidth = 3.dp.toPx())
                drawLine(colors.primary, Offset(edge, size.height * 0.36f), Offset(edge, size.height * 0.64f), strokeWidth = 8.dp.toPx())
            }
            previewOffset()?.let { time ->
                val x = ((range.startMs + time) / duration * size.width).coerceIn(start, end)
                drawLine(colors.tertiary, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
            }
        }
    }
}

private fun DrawScope.drawPeaks(peaks: FloatArray, width: Float, color: Color) {
    if (peaks.isEmpty() || width <= 0) return
    val bars = minOf(peaks.size, (width / 2.5.dp.toPx()).toInt().coerceAtLeast(1))
    val step = width / bars
    for (bar in 0 until bars) {
        val from = bar * peaks.size / bars
        val to = (bar + 1) * peaks.size / bars
        var peak = 0f
        for (index in from until to) peak = maxOf(peak, peaks[index])
        val height = sqrt(peak) * size.height * 0.44f
        val x = (bar + 0.5f) * step
        drawLine(color, Offset(x, center.y - height), Offset(x, center.y + height), strokeWidth = step * 0.66f)
    }
}

private fun clockText(ms: Long, decimals: Boolean = false): String {
    val seconds = ms / 1_000
    val whole = "${(seconds / 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
    return if (decimals) "$whole.${ms % 1_000 / 100}" else whole
}
