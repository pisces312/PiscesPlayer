package com.pisces312.piscesplayer.presentation.score

import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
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
import com.pisces312.piscesplayer.data.score.MELODY_TICKS_PER_BEAT
import com.pisces312.piscesplayer.data.score.MelodyBeam
import com.pisces312.piscesplayer.data.score.MelodyClef
import com.pisces312.piscesplayer.data.score.MelodyEvent
import com.pisces312.piscesplayer.data.score.MelodyMeasure
import com.pisces312.piscesplayer.data.score.MelodyScore
import com.pisces312.piscesplayer.data.score.ScorePedal
import com.pisces312.piscesplayer.data.score.melodyFifths
import com.pisces312.piscesplayer.data.score.melodyPitch
import kotlin.math.abs

@Composable
internal fun MelodyScorePreview(
    score: MelodyScore,
    listState: LazyListState,
    playingSong: Boolean,
    followPlayback: Boolean,
    modifier: Modifier = Modifier,
    jumpLabel: Int = R.string.melody_score_play_measure,
    positionMs: () -> Long,
    onJump: (Long) -> Unit,
) {
    val barTicks = remember(score) { score.measures.runningFold(0) { tick, bar -> tick + bar.ticks } }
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
    LaunchedEffect(currentMeasure, followPlayback) {
        if (followPlayback && currentMeasure >= 0 && !listState.isScrollInProgress &&
            listState.layoutInfo.visibleItemsInfo.none { it.index == currentMeasure }
        ) {
            listState.scrollToItem(currentMeasure)
        }
    }
    LazyColumn(
        modifier = modifier,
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
                            onClickLabel = stringResource(jumpLabel),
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
                    val scroll = rememberScrollState()
                    MelodyStaff(measure, score, measure.upperClef ?: score.clef, scroll)
                    if (score.originalAudio) {
                        val lower = remember(measure) {
                            measure.copy(events = measure.bassEvents, bassEvents = measure.events, harmonies = emptyList())
                        }
                        val pedals = remember(score, index) {
                            val start = barTicks[index]
                            score.pedals.filter { it.from < barTicks[index + 1] && it.to > start }
                                .map { it.copy(from = it.from - start, to = it.to - start) }
                        }
                        MelodyStaff(lower, score, measure.lowerClef, scroll, pedals)
                    }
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

private data class StaffNote(
    val event: MelodyEvent,
    val position: Int?,
    val accidental: String?,
    val chord: List<StaffNote> = emptyList(),
) {
    fun pitches(): List<StaffNote> = listOf(this) + chord
}
private data class StaffAnchor(val tick: Int, val advanceDp: Int)
private data class BeamStem(val tipY: Float, val down: Boolean)

@Composable
private fun MelodyStaff(
    measure: MelodyMeasure, score: MelodyScore, clef: MelodyClef, scroll: ScrollState,
    pedals: List<ScorePedal> = emptyList(),
) {
    val key = score.key
    val foreground = androidx.compose.material3.LocalContentColor.current
    val fifths = key?.let(::melodyFifths) ?: 0
    val notes = remember(measure, key, clef) {
        val accidentals = mutableMapOf<Int, Int>()
        fun staffNote(event: MelodyEvent): StaffNote =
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
        measure.events.sortedBy { it.tick }.map { event ->
            staffNote(event).copy(chord = event.chord.map { tone ->
                staffNote(event.copy(pitch = tone.pitch, tieStart = tone.tieStart, tieStop = tone.tieStop))
            })
        }.sortedBy { it.event.voice }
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
        val ticks = (listOf(0, measure.ticks) + (measure.events + measure.bassEvents).map { it.tick } + harmonies.keys)
            .distinct().sorted()
        val chordTicks = (measure.events + measure.bassEvents).filter { it.chord.isNotEmpty() }.map { it.tick }.toSet()
        ticks.dropLast(1).map { tick ->
            val chord = harmonies[tick]
            val spacing = if (tick in chordTicks) 27 else 17
            StaffAnchor(tick, maxOf(spacing, (chord?.length ?: 0) * 8 + 5))
        }
    }
    val pitchPositions = remember(notes) { notes.flatMap { it.pitches().mapNotNull(StaffNote::position) } }
    val topPosition = maxOf(10, pitchPositions.maxOrNull() ?: 4)
    val bottomPosition = minOf(-2, pitchPositions.minOrNull() ?: 4)
    val chordHeight = if (harmonies.isEmpty()) 0 else 18
    val staffHeight = (topPosition - bottomPosition) * 4 + chordHeight + 66 + if (pedals.isEmpty()) 0 else 30
    val signatureWidth = 8 * abs(fifths)
    val bodyStart = 51 + signatureWidth
    val requiredWidth = bodyStart + anchors.sumOf { it.advanceDp } + 14
    val chordDescription = remember(harmonies) { harmonies.values.joinToString(", ") }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxOf(maxWidth, requiredWidth.dp)
        Canvas(
            Modifier.horizontalScroll(scroll).width(width).height(staffHeight.dp)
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
            canvas.drawText(if (score.compound) "6" else score.beatsPerBar.toString(), meterX, bottom - gap * 2 - 1.dp.toPx(), symbolPaint)
            canvas.drawText(if (score.compound) "8" else "4", meterX, bottom - 1.dp.toPx(), symbolPaint)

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
            if (pedals.isNotEmpty()) {
                fun pedalX(tick: Int): Float {
                    if (tick <= 0) return bodyStart.dp.toPx()
                    val left = anchors.last { it.tick <= tick }
                    val right = anchors.firstOrNull { it.tick > tick }
                    val x = positions.getValue(left.tick)
                    val end = right?.let { positions.getValue(it.tick) } ?: staffEnd
                    val fraction = (minOf(tick, measure.ticks) - left.tick).toFloat() / ((right?.tick ?: measure.ticks) - left.tick)
                    return x + fraction * (end - x)
                }
                symbolPaint.textSize = 10.dp.toPx()
                for (pedal in pedals) {
                    val y = size.height - (if (pedal.control == 64) 19 else 5).dp.toPx()
                    val left = pedalX(pedal.from)
                    val right = pedalX(pedal.to)
                    canvas.drawText(if (pedal.control == 64) "Ped." else "una", bodyStart.dp.toPx() - 16.dp.toPx(), y, symbolPaint)
                    drawLine(foreground, Offset(left, y), Offset(right, y), 1.dp.toPx())
                    if (pedal.from >= 0) drawLine(foreground, Offset(left, y), Offset(left, y - gap), 1.dp.toPx())
                    if (pedal.to <= measure.ticks) drawLine(foreground, Offset(right, y), Offset(right, y - gap), 1.dp.toPx())
                }
                symbolPaint.textSize = 14.dp.toPx()
            }
            val beamStems = buildMap {
                for (group in beamGroups) {
                    val tips = drawBeams(group, positions, bottom, gap, foreground)
                    for ((index, note) in group.withIndex()) put(note.event, tips[index])
                }
            }
            var tupletTicks = 0
            notes.forEachIndexed { index, note ->
                val x = positions[note.event.tick] ?: return@forEachIndexed
                val position = note.position
                val restShift = when (note.event.stemDown) {
                    true -> 2 * gap
                    false -> -2 * gap
                    null -> 0f
                }
                val y = if (position == null) bottom + restShift - 2 * gap else bottom - position * gap / 2
                if (position == null) {
                    drawRest(note.event.type, x, bottom + restShift, gap, foreground)
                } else {
                    val sounding = note.pitches()
                    val stem = beamStems[note.event]
                    val stemDown = stem?.down ?: note.event.stemDown ?: (sounding.mapNotNull(StaffNote::position).average() >= 4)
                    val outerY = bottom - (sounding.last().position ?: position) * gap / 2
                    val previous = notes.getOrNull(index - 1)?.takeIf { it.event.voice == note.event.voice }?.pitches().orEmpty()
                    val next = notes.getOrNull(index + 1)?.takeIf { it.event.voice == note.event.voice }?.pitches().orEmpty()
                    var displaced = false
                    for ((toneIndex, tone) in sounding.withIndex()) {
                        val pitchPosition = requireNotNull(tone.position)
                        val toneY = bottom - pitchPosition * gap / 2
                        val preceding = sounding.getOrNull(toneIndex - 1)?.position
                        displaced = !displaced && preceding != null && pitchPosition - preceding <= 1
                        val headX = x + if (displaced) (if (stemDown) -1 else 1) * gap * 1.15f else 0f
                        for (ledger in if (pitchPosition < 0) (-2 downTo pitchPosition step 2) else (10..pitchPosition step 2)) {
                            val lineY = bottom - ledger * gap / 2
                            drawLine(foreground, Offset(headX - gap, lineY), Offset(headX + gap, lineY), 1.dp.toPx())
                        }
                        tone.accidental?.let {
                            canvas.drawText(it, x - gap * (1.3f + toneIndex % 2), toneY + 4.dp.toPx(), symbolPaint)
                        }
                        drawStaffNote(
                            tone.event.type, stemDown, headX, toneY, gap, foreground, stem?.tipY,
                            headOnly = toneIndex > 0, chordEdgeY = outerY,
                        )
                        if (tone.event.tieStart) {
                            val same = next.firstOrNull { it.event.tieStop && it.event.pitch == tone.event.pitch }
                            val to = same?.let { positions[it.event.tick] } ?: staffEnd
                            drawTie(headX + gap * 0.42f, to - gap * 0.42f, toneY, stemDown, gap, foreground)
                        }
                        if (tone.event.tieStop && previous.none { it.event.tieStart && it.event.pitch == tone.event.pitch }) {
                            drawTie((45 + signatureWidth).dp.toPx(), headX - gap * 0.32f, toneY, stemDown, gap, foreground)
                        }
                    }
                }
                repeat(note.event.dots) { dot ->
                    val dotY = if (position != null && position % 2 == 0) y - gap / 2 else y
                    drawCircle(foreground, 1.05.dp.toPx(), Offset(x + gap + dot * 4.dp.toPx(), dotY))
                }
                if (note.event.triplet) {
                    if (tupletTicks == 0) {
                        val above = beamStems[note.event]?.tipY ?: y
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
    val notePositions = group.map { note -> note.pitches().mapNotNull(StaffNote::position) }
    val down = group.first().event.stemDown ?: (notePositions.flatten().average() >= 4)
    val pitchPositions = notePositions.map { if (down) it.first() else it.last() }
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
    headOnly: Boolean = false, chordEdgeY: Float = y,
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
    if (whole || headOnly) return
    val direction = if (stemDown) 1 else -1
    val stemX = x - direction * headWidth * 0.85f
    val tip = beamTipY ?: ((if (stemDown) y else chordEdgeY) + direction * gap * 3.15f)
    drawLine(color, Offset(stemX, if (stemDown) chordEdgeY else y), Offset(stemX, tip), 1.25.dp.toPx())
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
