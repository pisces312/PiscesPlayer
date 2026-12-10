package com.pisces312.piscesplayer.presentation.score

import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.chords.ChordKey
import com.pisces312.piscesplayer.data.score.MELODY_TICKS_PER_BEAT
import com.pisces312.piscesplayer.data.score.MelodyBeam
import com.pisces312.piscesplayer.data.score.MelodyClef
import com.pisces312.piscesplayer.data.score.MelodyEvent
import com.pisces312.piscesplayer.data.score.MelodyMeasure
import com.pisces312.piscesplayer.data.score.MelodyScore
import com.pisces312.piscesplayer.data.score.melodyFifths
import com.pisces312.piscesplayer.data.score.melodyPitch
import kotlin.math.abs

@Composable
internal fun MelodyScorePreview(
    score: MelodyScore,
    playingSong: Boolean,
    positionMs: () -> Long,
    onJump: (Long) -> Unit,
) {
    val listState = rememberLazyListState()
    val latestPosition by rememberUpdatedState(positionMs)
    val currentMeasure by remember(score, playingSong) {
        derivedStateOf {
            if (!playingSong) -1 else {
                val position = latestPosition()
                val index = score.measures.binarySearchBy(position, selector = MelodyMeasure::startMs)
                val containing = if (index >= 0) index else -index - 2
                containing.takeIf { position < (score.measures.getOrNull(it)?.endMs ?: 0) } ?: -1
            }
        }
    }
    LaunchedEffect(currentMeasure) {
        if (currentMeasure >= 0 && !listState.isScrollInProgress &&
            listState.layoutInfo.visibleItemsInfo.none { it.index == currentMeasure }
        ) {
            listState.scrollToItem(currentMeasure)
        }
    }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(score.measures, key = { _, measure -> measure.startMs }) { index, measure ->
            val current = currentMeasure == index
            val colors = MaterialTheme.colorScheme
            val label = if (measure.number == 0) stringResource(R.string.melody_score_pickup)
                else stringResource(R.string.melody_score_measure, measure.number)
            Surface(
                color = if (current) colors.primaryContainer else colors.surfaceContainerLow,
                contentColor = if (current) colors.onPrimaryContainer else colors.onSurface,
                shape = MaterialTheme.shapes.large,
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .clickable(
                            enabled = playingSong,
                            onClickLabel = stringResource(R.string.melody_score_play_measure),
                            role = Role.Button,
                        ) { onJump(measure.startMs) }
                        .semantics { selected = current }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, style = MaterialTheme.typography.labelLarge)
                        Text(formatMelodyTime(measure.startMs), style = MaterialTheme.typography.labelMedium)
                    }
                    MelodyStaff(measure, score.beatsPerBar, score.key, score.clef)
                }
            }
        }
    }
}

private val sharpPositions = listOf(8, 5, 9, 6, 3, 7, 4)
private val flatPositions = listOf(4, 7, 3, 6, 2, 5, 1)
private val bassSharpPositions = listOf(6, 3, 7, 4, 1, 5, 2)
private val bassFlatPositions = listOf(2, 5, 1, 4, 0, 3, 6)
private val sharpSteps = "FCGDAEB"
private val flatSteps = "BEADGCF"

private data class StaffNote(val event: MelodyEvent, val position: Int?, val accidental: String?)
private data class StaffAnchor(val tick: Int, val advanceDp: Int)
private data class BeamStem(val tipY: Float, val down: Boolean)

@Composable
private fun MelodyStaff(measure: MelodyMeasure, beatsPerBar: Int, key: ChordKey?, clef: MelodyClef) {
    val foreground = androidx.compose.material3.LocalContentColor.current
    val fifths = key?.let(::melodyFifths) ?: 0
    val notes = remember(measure, key, clef) {
        val accidentals = mutableMapOf<Int, Int>()
        measure.events.map { event ->
            if (event.pitch == null) StaffNote(event, null, null) else {
                val pitch = melodyPitch(event.pitch, key)
                val position = pitch.octave * 7 + "CDEFGAB".indexOf(pitch.step) - clef.staffBottom
                val signature = when {
                    fifths > 0 && pitch.step in sharpSteps.take(fifths) -> 1
                    fifths < 0 && pitch.step in flatSteps.take(-fifths) -> -1
                    else -> 0
                }
                val prior = accidentals[position] ?: signature
                val accidental = if (event.tieStop || prior == pitch.alter) null else accidentalGlyph(pitch.alter)
                if (!event.tieStop) accidentals[position] = pitch.alter
                StaffNote(event, position, accidental)
            }
        }
    }
    val beamGroups = remember(notes) {
        buildList {
            var start = 0
            notes.forEachIndexed { index, note ->
                when (note.event.beams.firstOrNull()) {
                    MelodyBeam.BEGIN -> start = index
                    MelodyBeam.END -> add(notes.subList(start, index + 1))
                    else -> Unit
                }
            }
        }
    }
    val harmonies = measure.harmonies.associate { it.tick to it.symbol.displayName }
    val anchors = remember(measure) {
        val ticks = (listOf(0, measure.ticks) + measure.events.map { it.tick } + harmonies.keys).distinct().sorted()
        ticks.dropLast(1).map { tick ->
            val chord = harmonies[tick]
            StaffAnchor(tick, maxOf(17, (chord?.length ?: 0) * 8 + 5))
        }
    }
    val topPosition = maxOf(10, notes.maxOfOrNull { it.position ?: 4 } ?: 4)
    val bottomPosition = minOf(-2, notes.minOfOrNull { it.position ?: 4 } ?: 4)
    val chordHeight = if (harmonies.isEmpty()) 0 else 18
    val staffHeight = (topPosition - bottomPosition) * 4 + chordHeight + 66
    val signatureWidth = 8 * abs(fifths)
    val bodyStart = 51 + signatureWidth
    val requiredWidth = bodyStart + anchors.sumOf { it.advanceDp } + 14
    val chordDescription = remember(harmonies) { harmonies.values.joinToString(", ") }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxOf(maxWidth, requiredWidth.dp)
        Canvas(
            Modifier.horizontalScroll(rememberScrollState()).width(width).height(staffHeight.dp)
                .semantics { if (chordDescription.isNotEmpty()) contentDescription = chordDescription },
        ) {
            val gap = 8.dp.toPx()
            val bottom = (33 + chordHeight + topPosition * 4).dp.toPx()
            val staffStart = 2.dp.toPx()
            val staffEnd = size.width - 4.dp.toPx()
            for (line in 0..4) {
                val y = bottom - line * gap
                drawLine(foreground.copy(alpha = 0.52f), Offset(staffStart, y), Offset(staffEnd, y), 1.dp.toPx())
            }
            drawLine(foreground, Offset(staffEnd, bottom - gap * 4), Offset(staffEnd, bottom), 1.dp.toPx())
            when (clef) {
                MelodyClef.TREBLE -> drawTrebleClef(foreground, x = 8.dp.toPx(), gLine = bottom - gap, gap = gap)
                MelodyClef.BASS -> drawBassClef(foreground, x = 7.dp.toPx(), fLine = bottom - 3 * gap, gap = gap)
            }
            val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = foreground.toArgb()
                textSize = 15.dp.toPx()
                textAlign = Paint.Align.CENTER
            }
            val canvas = drawContext.canvas.nativeCanvas
            val signaturePositions = when {
                clef == MelodyClef.BASS && fifths >= 0 -> bassSharpPositions
                clef == MelodyClef.BASS -> bassFlatPositions
                fifths >= 0 -> sharpPositions
                else -> flatPositions
            }
            for (index in 0 until abs(fifths)) {
                val x = (29 + index * 8).dp.toPx()
                val y = bottom - signaturePositions[index] * gap / 2
                canvas.drawText(if (fifths >= 0) "♯" else "♭", x, y + 5.dp.toPx(), symbolPaint)
            }
            val meterX = (32 + signatureWidth).dp.toPx()
            symbolPaint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            canvas.drawText(beatsPerBar.toString(), meterX, bottom - gap * 2 - 1.dp.toPx(), symbolPaint)
            canvas.drawText("4", meterX, bottom - 1.dp.toPx(), symbolPaint)

            val trailingWidth = 14.dp.toPx()
            val reserve = anchors.sumOf { it.advanceDp }.dp.toPx()
            val rhythmicWidth = (size.width - bodyStart.dp.toPx() - trailingWidth - reserve).coerceAtLeast(0f)
            var reservedWidth = 0f
            val positions = anchors.associate { anchor ->
                val timeFraction = anchor.tick.toFloat() / measure.ticks.coerceAtLeast(1)
                val x = bodyStart.dp.toPx() + reservedWidth + timeFraction * rhythmicWidth
                reservedWidth += anchor.advanceDp.dp.toPx()
                anchor.tick to x
            }

            symbolPaint.textAlign = Paint.Align.LEFT
            symbolPaint.textSize = 12.dp.toPx()
            harmonies.forEach { (tick, chord) ->
                val x = positions[tick] ?: return@forEach
                canvas.drawText(chord, x - 4.dp.toPx(), 16.dp.toPx(), symbolPaint)
            }
            symbolPaint.typeface = android.graphics.Typeface.DEFAULT
            symbolPaint.textSize = 14.dp.toPx()
            symbolPaint.textAlign = Paint.Align.CENTER
            val beamStems = buildMap {
                for (group in beamGroups) {
                    val tips = drawBeams(group, positions, bottom, gap, foreground)
                    for ((index, note) in group.withIndex()) put(note.event.tick, tips[index])
                }
            }
            var tupletTicks = 0
            notes.forEachIndexed { index, note ->
                val x = positions[note.event.tick] ?: return@forEachIndexed
                val position = note.position
                val y = bottom - (position ?: 4) * gap / 2
                if (position == null) {
                    drawRest(note.event.type, x, bottom, gap, foreground)
                } else {
                    for (ledger in if (position < 0) (-2 downTo position step 2) else (10..position step 2)) {
                        val lineY = bottom - ledger * gap / 2
                        drawLine(foreground, Offset(x - gap, lineY), Offset(x + gap, lineY), 1.dp.toPx())
                    }
                    note.accidental?.let {
                        canvas.drawText(it, x - gap * 1.3f, y + 4.dp.toPx(), symbolPaint)
                    }
                    val stem = beamStems[note.event.tick]
                    val stemDown = stem?.down ?: (position >= 4)
                    drawStaffNote(note.event.type, stemDown, x, y, gap, foreground, stem?.tipY)
                    if (note.event.tieStart) {
                        val next = notes.getOrNull(index + 1)
                        val same = next?.takeIf { it.event.tieStop && it.position == position }
                        val to = same?.let { positions[it.event.tick] } ?: staffEnd
                        drawTie(x + gap * 0.42f, to - gap * 0.42f, y, stemDown, gap, foreground)
                    }
                    if (note.event.tieStop && notes.getOrNull(index - 1)?.event?.tieStart != true) {
                        drawTie((45 + signatureWidth).dp.toPx(), x - gap * 0.32f, y, stemDown, gap, foreground)
                    }
                }
                repeat(note.event.dots) { dot ->
                    val dotY = if (position != null && position % 2 == 0) y - gap / 2 else y
                    drawCircle(foreground, 1.05.dp.toPx(), Offset(x + gap + dot * 4.dp.toPx(), dotY))
                }
                if (note.event.triplet) {
                    if (tupletTicks == 0) {
                        val above = beamStems[note.event.tick]?.tipY ?: y
                        canvas.drawText("3", x, minOf(y - gap * 3.9f, above - gap, bottom - gap * 4.8f), symbolPaint)
                    }
                    tupletTicks = (tupletTicks + note.event.ticks) % MELODY_TICKS_PER_BEAT
                }
            }
        }
    }
}

private fun accidentalGlyph(alter: Int): String = when (alter) {
    -2 -> "♭♭"
    -1 -> "♭"
    1 -> "♯"
    2 -> "𝄪"
    else -> "♮"
}

private fun DrawScope.drawTrebleClef(color: Color, x: Float, gLine: Float, gap: Float) {
    val clef = "𝄞"
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 44.dp.toPx()
        this.color = color.toArgb()
    }
    if (paint.hasGlyph(clef)) {
        val rect = Rect()
        paint.getTextBounds(clef, 0, clef.length, rect)
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.translate(x, gLine + gap * 2.65f)
        val scale = gap * 6.2f / rect.height().coerceAtLeast(1)
        canvas.scale(scale, scale)
        canvas.drawText(clef, -rect.left.toFloat(), -rect.bottom.toFloat(), paint)
        canvas.restore()
        return
    }
    val unit = gap * 0.64f
    val path = Path().apply {
        moveTo(x + unit, gLine + unit * 3.0f)
        cubicTo(x - unit, gLine + unit * 4.1f, x + unit * 3.3f, gLine + unit * 5.2f, x + unit * 2.6f, gLine + unit * 2.0f)
        cubicTo(x + unit * 2.3f, gLine, x + unit * 0.4f, gLine - unit * 4.2f, x + unit * 2.0f, gLine - unit * 5.5f)
        cubicTo(x + unit * 5.6f, gLine - unit * 3.0f, x - unit * 1.4f, gLine - unit * 1.7f, x + unit * 0.2f, gLine + unit * 0.7f)
        cubicTo(x + unit * 1.4f, gLine + unit * 2.4f, x + unit * 5.4f, gLine + unit * 0.6f, x + unit * 3.0f, gLine - unit * 1.25f)
        cubicTo(x + unit * 1.4f, gLine - unit * 2.4f, x + unit * 0.35f, gLine + unit * 0.35f, x + unit * 1.7f, gLine + unit * 0.65f)
    }
    drawPath(path, color, style = Stroke(width = 1.55.dp.toPx(), cap = StrokeCap.Round))
}

private fun DrawScope.drawBassClef(color: Color, x: Float, fLine: Float, gap: Float) {
    val curve = Path().apply {
        moveTo(x + gap * 0.12f, fLine)
        cubicTo(x - gap * 0.05f, fLine - gap, x + gap * 1.65f, fLine - gap * 1.45f,
            x + gap * 1.52f, fLine - gap * 0.23f)
        cubicTo(x + gap * 1.46f, fLine + gap * 0.88f, x + gap * 0.6f, fLine + gap * 1.43f,
            x, fLine + gap * 1.8f)
    }
    drawPath(curve, color, style = Stroke(width = gap * 0.25f, cap = StrokeCap.Round))
    drawCircle(color, gap * 0.32f, Offset(x + gap * 0.17f, fLine))
    for (side in listOf(-1, 1)) {
        drawCircle(color, gap * 0.16f, Offset(x + gap * 1.97f, fLine + side * gap * 0.5f))
    }
}

private fun DrawScope.drawBeams(
    group: List<StaffNote>,
    positions: Map<Int, Float>,
    bottom: Float,
    gap: Float,
    color: Color,
): List<BeamStem> {
    val pitchPositions = group.map { requireNotNull(it.position) }
    val down = pitchPositions.average() >= 4
    val direction = if (down) 1 else -1
    val xs = group.map { positions.getValue(it.event.tick) - direction * gap * 0.595f }
    val ys = pitchPositions.map { bottom - it * gap / 2 }
    val dy = (ys.last() - ys.first()).coerceIn(-gap, gap)
    val offsets = xs.map { dy * (it - xs.first()) / (xs.last() - xs.first()) }
    val adjustedYs = ys.zip(offsets) { y, offset -> y - offset }
    val origin = (if (down) adjustedYs.max() else adjustedYs.min()) + direction * gap * 3.15f
    val tips = xs.zip(offsets) { x, offset -> Offset(x, origin + offset) }
    drawLine(color, tips.first(), tips.last(), gap * 0.48f)
    val secondLevel = Offset(0f, -direction * gap * 0.72f)
    for ((index, note) in group.withIndex()) {
        val beam = note.event.beams.getOrNull(1) ?: continue
        val start = tips[index]
        val end = when (beam) {
            MelodyBeam.BEGIN, MelodyBeam.CONTINUE -> tips[index + 1]
            MelodyBeam.FORWARD_HOOK -> start + (tips[index + 1] - start) * 0.45f
            MelodyBeam.BACKWARD_HOOK -> start + (tips[index - 1] - start) * 0.45f
            MelodyBeam.END -> continue
        }
        drawLine(color, start + secondLevel, end + secondLevel, gap * 0.48f)
    }
    return tips.map { BeamStem(it.y, down) }
}

private fun DrawScope.drawStaffNote(
    type: String, stemDown: Boolean, x: Float, y: Float, gap: Float, color: Color, beamTipY: Float?,
) {
    val whole = type == "whole"
    val half = type == "half"
    val headWidth = gap * if (whole) 0.9f else 0.70f
    val origin = Offset(x - headWidth, y - gap * 0.43f)
    val headSize = Size(headWidth * 2, gap * 0.86f)
    rotate(if (whole) 0f else -20f, pivot = Offset(x, y)) {
        if (whole || half) drawOval(color, origin, headSize, style = Stroke(width = 1.35.dp.toPx()))
        else drawOval(color, origin, headSize)
    }
    if (whole) return
    val direction = if (stemDown) 1 else -1
    val stemX = x - direction * headWidth * 0.85f
    val tip = beamTipY ?: (y + direction * gap * 3.15f)
    drawLine(color, Offset(stemX, y), Offset(stemX, tip), 1.25.dp.toPx())
    if (beamTipY != null) return
    repeat(flagCount(type)) { index ->
        val top = tip - direction * gap * 0.75f * index
        val flag = Path().apply {
            moveTo(stemX, top)
            quadraticTo(stemX + gap * 0.15f, top - direction * gap * 0.55f, stemX + gap * 0.8f, top - direction * gap * 0.95f)
            quadraticTo(stemX + gap * 1.25f, top - direction * gap * 1.25f, stemX + gap, top - direction * gap * 1.67f)
        }
        drawPath(flag, color, style = Stroke(width = 1.45.dp.toPx(), cap = StrokeCap.Round))
    }
}

private fun DrawScope.drawRest(type: String, x: Float, bottom: Float, gap: Float, color: Color) {
    if (type == "whole" || type == "half") {
        val y = if (type == "whole") bottom - gap * 3 else bottom - gap * 2.5f
        drawRect(color, Offset(x - gap * 0.62f, y), Size(gap * 1.24f, gap * 0.5f))
        return
    }
    val y = bottom - gap * 3.4f
    val flags = flagCount(type)
    if (flags > 0) {
        drawLine(
            color, Offset(x + gap * 0.58f, y + gap * 0.22f),
            Offset(x - gap * 0.48f, y + gap * (0.7f + flags * 0.95f)), 1.3.dp.toPx(),
        )
        repeat(flags) { flag ->
            val flagY = y + flag * gap * 0.72f
            val flagX = x - gap * (0.37f + flag * 0.23f)
            drawCircle(color, gap * 0.25f, Offset(flagX, flagY))
            drawLine(color, Offset(flagX, flagY + gap * 0.15f), Offset(flagX + gap * 0.94f, flagY + gap * 0.25f), 1.25.dp.toPx())
        }
        return
    }
    val path = Path().apply {
        moveTo(x - gap * 0.28f, y)
        lineTo(x + gap * 0.46f, y + gap * 0.93f)
        lineTo(x - gap * 0.30f, y + gap * 1.68f)
        lineTo(x + gap * 0.32f, y + gap * 2.33f)
        cubicTo(x - gap * 0.95f, y + gap * 1.99f, x - gap * 0.42f, y + gap * 3.18f, x + gap * 0.22f, y + gap * 3.20f)
    }
    drawPath(path, color, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round))
}

private fun DrawScope.drawTie(left: Float, right: Float, y: Float, stemDown: Boolean, gap: Float, color: Color) {
    if (right <= left) return
    val direction = if (stemDown) -1 else 1
    val edge = y + direction * gap * 0.7f
    val curve = edge + direction * gap * 0.72f
    val path = Path().apply {
        moveTo(left, edge)
        quadraticTo((left + right) / 2, curve, right, edge)
    }
    drawPath(path, color, style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round))
}

private fun flagCount(type: String): Int = when (type) {
    "eighth" -> 1
    "16th" -> 2
    "32nd" -> 3
    "64th" -> 4
    else -> 0
}
