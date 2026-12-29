package com.pisces312.piscesplayer.presentation.talkingpiano

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.talkingpiano.SpeechMidiNote
import kotlin.math.abs
import kotlin.math.ceil

private const val LOOK_AHEAD_MS = 1_900f

internal class PianoViewport {
    var zoom by mutableFloatStateOf(1f)
        private set
    var firstWhiteKey by mutableFloatStateOf(0f)
        private set

    fun transform(centroid: Float, pan: Float, scale: Float, whiteCount: Int) {
        val oldWidth = whiteCount / zoom
        val nextZoom = (zoom * scale).coerceIn(1f, (whiteCount / 7f).coerceAtLeast(1f))
        val width = whiteCount / nextZoom
        val focus = firstWhiteKey + (centroid - pan) * oldWidth
        firstWhiteKey = (focus - centroid * width).coerceIn(0f, (whiteCount - width).coerceAtLeast(0f))
        zoom = nextZoom
    }

    fun reset() {
        firstWhiteKey = 0f
        zoom = 1f
    }
}

@Composable
internal fun TalkingPianoRoll(
    notes: List<SpeechMidiNote>,
    viewport: PianoViewport,
    session: TalkingPianoSession,
    positionMs: () -> Float,
    modifier: Modifier = Modifier,
    keyboardHeight: Dp = 66.dp,
) {
    val keys = remember(notes) {
        val low = notes.minOf { it.pitch } / 12 * 12
        val high = (notes.maxOf { it.pitch } / 12 * 12 + 11).coerceAtMost(127)
        var white = 0
        (low..high).map { pitch ->
            val black = pitch % 12 in BLACK_KEYS
            val center = if (black) white.toFloat() else white + 0.5f
            if (!black) white++
            PianoKey(pitch, black, center)
        }
    }
    val longest = remember(notes) { notes.maxOf { it.endMs - it.startMs } }
    val whiteKeys = remember(keys) { keys.filterNot { it.black } }
    val blackKeys = remember(keys) { keys.filter { it.black } }
    val drawOrder = remember(whiteKeys, blackKeys) { whiteKeys + blackKeys }
    val whiteCount = whiteKeys.size
    val description = stringResource(R.string.talking_piano_roll)
    val colors = MaterialTheme.colorScheme
    val noteStart = lerp(colors.primary, Color.White, 0.30f)
    val noteEnd = lerp(colors.tertiary, Color.White, 0.30f)
    val playedColor = lerp(colors.tertiary, Color.White, 0.25f)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = Color(0xFF191825))
    val octaveLabels = remember(whiteKeys, measurer, labelStyle) {
        whiteKeys.filter { it.pitch % 12 == 0 }.associate { key ->
            key.pitch to measurer.measure("C${key.pitch / 12 - 1}", labelStyle)
        }
    }

    Canvas(
        modifier.clip(RoundedCornerShape(16.dp))
            .semantics { contentDescription = description }
            .pointerInput(keys, viewport, keyboardHeight, session) {
                try {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val keyboardPx = keyboardHeight.toPx()
                        val strike = size.height - keyboardPx
                        if (down.position.y >= strike && session.keysReady) {
                            fun pitchAt(point: Offset): Int? {
                                if (point.x !in 0f..size.width.toFloat() || point.y !in strike..size.height.toFloat()) return null
                                val unit = viewport.firstWhiteKey + point.x * whiteCount / (viewport.zoom * size.width)
                                if (point.y < strike + keyboardPx * 0.62f) {
                                    blackKeys.firstOrNull { abs(unit - it.center) < BLACK_KEY_WIDTH / 2 }?.let { return it.pitch }
                                }
                                return whiteKeys.getOrNull(unit.toInt())?.pitch
                            }
                            down.consume()
                            session.updatePressedPitches(setOfNotNull(pitchAt(down.position)))
                            do {
                                val event = awaitPointerEvent()
                                session.updatePressedPitches(event.changes.mapNotNullTo(mutableSetOf()) {
                                    if (it.pressed) pitchAt(it.position) else null
                                })
                                event.changes.forEach { it.consume() }
                            } while (event.changes.any { it.pressed })
                        } else if (down.position.y < strike) {
                            var accumulated = Offset.Zero
                            var transforming = false
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.any { it.isConsumed }) break
                                val pan = event.calculatePan()
                                val zoom = event.calculateZoom()
                                accumulated += pan
                                if (!transforming) {
                                    val manyFingers = event.changes.count { it.pressed } > 1
                                    val horizontal = abs(accumulated.x) > viewConfiguration.touchSlop &&
                                        abs(accumulated.x) > abs(accumulated.y) && viewport.zoom > 1f
                                    transforming = manyFingers || horizontal
                                }
                                if (transforming) {
                                    val center = event.calculateCentroid()
                                    if (center != Offset.Unspecified && size.width > 0) {
                                        viewport.transform(center.x / size.width, pan.x / size.width, zoom, whiteCount)
                                    }
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                } finally {
                    session.updatePressedPitches(emptySet())
                }
            },
    ) {
        val time = positionMs()
        val strike = (size.height - keyboardHeight.toPx()).coerceAtLeast(1f)
        val dyPerMs = strike / LOOK_AHEAD_MS
        val keyWidth = size.width * viewport.zoom / whiteCount
        val firstKey = viewport.firstWhiteKey
        val pressed = session.pressedPitches
        val active = BooleanArray(keys.size)
        val grid = Color(0xFF38364B)

        drawRect(Color(0xFF191825))
        clipRect(bottom = strike) {
            for (key in keys) {
                if (key.pitch % 12 != 0) continue
                val x = (key.center - firstKey - 0.5f) * keyWidth
                drawLine(grid, Offset(x, 0f), Offset(x, strike))
            }
            var tick = ceil(time / 250f) * 250f
            while (tick < time + LOOK_AHEAD_MS) {
                val y = strike - (tick - time) * dyPerMs
                drawLine(grid, Offset(0f, y), Offset(size.width, y))
                tick += 250f
            }
            for (index in firstNoteAt(notes, time - longest) until notes.size) {
                val note = notes[index]
                if (note.startMs > time + LOOK_AHEAD_MS) break
                if (note.endMs <= time) continue
                val keyIndex = note.pitch - keys.first().pitch
                val key = keys[keyIndex]
                if (note.startMs <= time) active[keyIndex] = true
                val x = (key.center - firstKey) * keyWidth
                if (x < -keyWidth || x > size.width + keyWidth) continue
                val width = (keyWidth * if (key.black) 0.46f else 0.72f).coerceAtLeast(1.5f)
                val top = strike - (note.endMs - time) * dyPerMs
                val bottom = strike - (note.startMs - time).coerceAtLeast(0f) * dyPerMs
                val tone = lerp(noteStart, noteEnd, keyIndex.toFloat() / keys.lastIndex)
                drawRect(
                    tone.copy(alpha = 0.48f + note.velocity / 250f),
                    Offset(x - width / 2, top),
                    Size(width, (bottom - top).coerceAtLeast(1.5f)),
                )
            }
        }
        for (key in drawOrder) {
            val x = (key.center - firstKey) * keyWidth
            if (x < -keyWidth || x > size.width + keyWidth) continue
            val width = (keyWidth * if (key.black) BLACK_KEY_WIDTH else 1f).coerceAtLeast(1f)
            val height = (size.height - strike) * if (key.black) 0.62f else 1f
            val color = when {
                key.pitch in pressed -> playedColor
                active[key.pitch - keys.first().pitch] -> noteStart
                key.black -> Color(0xFF343248)
                else -> Color(0xFFE7E4EE)
            }
            drawRect(color, Offset(x - width / 2f, strike), Size((width - 1f).coerceAtLeast(1f), height))
            val label = octaveLabels[key.pitch]
            if (label != null && label.size.width + 3.dp.toPx() < width) {
                drawText(label, topLeft = Offset(x - label.size.width / 2f, size.height - label.size.height - 4.dp.toPx()))
            }
        }
        drawLine(noteStart, Offset(0f, strike), Offset(size.width, strike), strokeWidth = 2.dp.toPx())
    }
}

private data class PianoKey(val pitch: Int, val black: Boolean, val center: Float)
private val BLACK_KEYS = setOf(1, 3, 6, 8, 10)
private const val BLACK_KEY_WIDTH = 0.62f

private fun firstNoteAt(notes: List<SpeechMidiNote>, position: Float): Int {
    var low = 0
    var high = notes.size
    while (low < high) {
        val mid = (low + high) / 2
        if (notes[mid].startMs < position) low = mid + 1 else high = mid
    }
    return low
}
