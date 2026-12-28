package com.pisces312.piscesplayer.presentation.talkingpiano

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.talkingpiano.SpeechMidiNote
import kotlin.math.ceil

private const val LOOK_AHEAD_MS = 1_900f

@Composable
internal fun TalkingPianoRoll(notes: List<SpeechMidiNote>, positionMs: () -> Float) {
    val keys = remember(notes) {
        val low = notes.minOf { it.pitch } / 12 * 12
        val high = notes.maxOf { it.pitch } / 12 * 12 + 11
        var white = 0
        (low..high).map { pitch ->
            val black = pitch % 12 in BLACK_KEYS
            val center = if (black) white.toFloat() else white + 0.5f
            if (!black) white++
            PianoKey(pitch, black, center)
        }
    }
    val longest = remember(notes) { notes.maxOf { it.endMs - it.startMs } }
    val whiteCount = remember(keys) { keys.count { !it.black } }
    val description = stringResource(R.string.talking_piano_roll)
    val colors = MaterialTheme.colorScheme
    val noteStart = lerp(colors.primary, Color.White, 0.30f)
    val noteEnd = lerp(colors.tertiary, Color.White, 0.30f)
    Canvas(
        Modifier.fillMaxWidth().height(308.dp).clip(RoundedCornerShape(16.dp))
            .semantics { contentDescription = description },
    ) {
        val time = positionMs()
        val strike = size.height - 43.dp.toPx()
        val dyPerMs = strike / LOOK_AHEAD_MS
        val keyWidth = size.width / whiteCount
        val active = BooleanArray(keys.size)
        val grid = Color(0xFF38364B)

        drawRect(Color(0xFF191825))
        clipRect(bottom = strike) {
            for (key in keys) {
                if (key.pitch % 12 != 0) continue
                val x = (key.center - 0.5f) * keyWidth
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
                val x = key.center * keyWidth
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
        for (black in listOf(false, true)) {
            for ((i, key) in keys.withIndex()) {
                if (key.black != black) continue
                val width = (keyWidth * if (black) 0.62f else 1f).coerceAtLeast(1f)
                val height = (size.height - strike) * if (black) 0.62f else 1f
                val color = when {
                    active[i] -> colors.primary
                    black -> Color(0xFF343248)
                    else -> Color(0xFFE7E4EE)
                }
                drawRect(color, Offset(key.center * keyWidth - width / 2f, strike), Size((width - 1f).coerceAtLeast(1f), height))
            }
        }
        drawLine(noteStart, Offset(0f, strike), Offset(size.width, strike), strokeWidth = 2.dp.toPx())
    }
}

private data class PianoKey(val pitch: Int, val black: Boolean, val center: Float)
private val BLACK_KEYS = setOf(1, 3, 6, 8, 10)

private fun firstNoteAt(notes: List<SpeechMidiNote>, position: Float): Int {
    var low = 0
    var high = notes.size
    while (low < high) {
        val mid = (low + high) / 2
        if (notes[mid].startMs < position) low = mid + 1 else high = mid
    }
    return low
}
