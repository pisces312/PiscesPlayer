package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.chords.ChordKey
import com.pisces312.piscesplayer.data.chords.ChordSymbol
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.data.game.GameNote
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal const val MELODY_TICKS_PER_BEAT = 24
private const val BEAT = MELODY_TICKS_PER_BEAT
private const val STRAIGHT_STEP = 6
private const val TRIPLET_STEP = 8

internal data class MelodyInput(
    val durationMs: Long,
    val beatsMs: List<Long>,
    val downbeatIndex: Int,
    val beatsPerBar: Int,
    val notes: List<GameNote>,
    val chords: ChordTimeline?,
)

internal data class MelodyScore(
    val measures: List<MelodyMeasure>,
    val beatsPerBar: Int,
    val key: ChordKey?,
)

internal data class MelodyMeasure(
    val number: Int,
    val startMs: Long,
    val endMs: Long,
    val ticks: Int,
    val tempo: Double,
    val events: List<MelodyEvent>,
    val harmonies: List<MelodyHarmony>,
    val implicit: Boolean,
    val tempoChanges: List<MelodyTempo>,
)

internal data class MelodyEvent(
    val tick: Int,
    val ticks: Int,
    val pitch: Int?,
    val originalStartMs: Long?,
    val originalEndMs: Long?,
    val tieStart: Boolean,
    val tieStop: Boolean,
    val type: String,
    val dots: Int,
    val triplet: Boolean,
)

internal data class MelodyHarmony(val tick: Int, val symbol: ChordSymbol)
internal data class MelodyTempo(val tick: Int, val bpm: Double)

private data class QuantizedNote(val from: Int, val to: Int, val source: GameNote)
private data class NoteValue(val ticks: Int, val type: String, val dots: Int = 0)

private val straightValues = listOf(
    NoteValue(96, "whole"), NoteValue(72, "half", 1), NoteValue(48, "half"),
    NoteValue(36, "quarter", 1), NoteValue(24, "quarter"), NoteValue(18, "eighth", 1),
    NoteValue(12, "eighth"), NoteValue(6, "16th"),
)

internal fun buildMelodyScore(
    input: MelodyInput,
    beatsPerBar: Int = input.beatsPerBar,
    downbeatIndex: Int = input.downbeatIndex,
): MelodyScore {
    require(input.durationMs > 0 && beatsPerBar in 2..4)
    val grid = BeatGrid(input.beatsMs)
    val barTicks = beatsPerBar * BEAT
    val downbeat = downbeatIndex.mod(beatsPerBar) * BEAT
    val start = grid.straightTick(0)
    val end = maxOf(start + STRAIGHT_STEP, grid.straightTick(input.durationMs))
    val source = input.notes.filter {
        it.pitch in 0..127 && it.start.isFinite() && it.end.isFinite() &&
            it.end > maxOf(0.0, it.start) && it.start * 1_000 < input.durationMs
    }.sortedBy(GameNote::start)
    val tripletBeats = findTripletBeats(source, grid, start, end)
    val notes = quantize(source, grid, tripletBeats, start, end)
    val chords = input.chords?.takeIf { abs(it.durationMs - input.durationMs) <= 120 }
    val harmonies = alignHarmonies(chords, grid, start, end)

    var bar = start - (start - downbeat).mod(barTicks)
    var number = if (bar == start) 1 else 0
    var noteIndex = 0
    var harmonyIndex = 0
    val measures = buildList {
        while (bar < end) {
            val from = maxOf(bar, start)
            val to = minOf(bar + barTicks, end)
            val events = mutableListOf<MelodyEvent>()
            var cursor = from
            while (noteIndex < notes.size) {
                val note = notes[noteIndex]
                if (note.to <= from) {
                    noteIndex++
                    continue
                }
                if (note.from >= to) break
                val onset = maxOf(from, note.from)
                val release = minOf(to, note.to)
                addEvents(events, cursor, onset, from, null, tripletBeats)
                addEvents(events, onset, release, from, note, tripletBeats)
                cursor = release
                if (note.to > to) break
                noteIndex++
            }
            addEvents(events, cursor, to, from, null, tripletBeats)
            val marks = buildList {
                while (harmonyIndex < harmonies.size && harmonies[harmonyIndex].tick < to) {
                    val mark = harmonies[harmonyIndex++]
                    add(mark.copy(tick = mark.tick - from))
                }
            }
            val tempos = buildList {
                var tick = from - from.mod(BEAT) + BEAT
                while (tick < to) {
                    add(MelodyTempo(tick - from, grid.tempo(tick)))
                    tick += BEAT
                }
            }
            val startMs = if (from == start) 0L else grid.millis(from).roundToLong()
            val endMs = if (to == end) input.durationMs else grid.millis(to).roundToLong()
            add(MelodyMeasure(number++, startMs, endMs, to - from, grid.tempo(from),
                events, marks, to - from != barTicks, tempos))
            bar += barTicks
        }
    }
    return MelodyScore(measures, beatsPerBar, chords?.key)
}

private class BeatGrid(private val beats: List<Long>) {
    init {
        require(beats.size >= 2 && beats.zipWithNext().all { (a, b) -> b > a })
    }

    fun tick(ms: Long): Double {
        val index = beats.binarySearch(ms)
        if (index >= 0) return index * BEAT.toDouble()
        val beat = -index - 2
        val reference = beat.coerceIn(0, beats.lastIndex)
        return reference * BEAT + (ms - beats[reference]) * BEAT.toDouble() / length(beat)
    }

    fun straightTick(ms: Long): Int = (tick(ms) / STRAIGHT_STEP).roundToInt() * STRAIGHT_STEP

    fun millis(tick: Int): Double {
        val beat = (tick - tick.mod(BEAT)) / BEAT
        val reference = beat.coerceIn(0, beats.lastIndex)
        return beats[reference] + (tick - reference * BEAT) * length(beat).toDouble() / BEAT
    }

    fun tempo(tick: Int): Double = 60_000.0 / length((tick - tick.mod(BEAT)) / BEAT)

    private fun length(beat: Int): Long {
        val index = beat.coerceIn(0, beats.lastIndex - 1)
        return beats[index + 1] - beats[index]
    }
}

private fun findTripletBeats(notes: List<GameNote>, grid: BeatGrid, start: Int, end: Int): Set<Int> {
    val positions = notes.flatMap { listOf(it.start, it.end) }.map { grid.tick((it * 1_000).roundToLong()) }
    return positions.groupBy { floor(it / BEAT).toInt() }
        .filter { (beat, ticks) ->
            if (beat * BEAT < start || (beat + 1) * BEAT > end) return@filter false
            val offsets = ticks.map { it - beat * BEAT }
            val fitsTriplet = offsets.minOf { abs(it - 8) } <= 1.5 &&
                offsets.minOf { abs(it - 16) } <= 1.5
            fitsTriplet && offsets.sumOf { abs(it - (it / TRIPLET_STEP).roundToInt() * TRIPLET_STEP) } <
                offsets.sumOf { abs(it - (it / STRAIGHT_STEP).roundToInt() * STRAIGHT_STEP) }
        }.keys
}

private fun quantize(
    notes: List<GameNote>,
    grid: BeatGrid,
    tripletBeats: Set<Int>,
    start: Int,
    end: Int,
): List<QuantizedNote> {
    fun snap(seconds: Double): Int {
        val tick = grid.tick((seconds * 1_000).roundToLong())
        val step = if (floor(tick / BEAT).toInt() in tripletBeats) TRIPLET_STEP else STRAIGHT_STEP
        return ((tick / step).roundToInt() * step).coerceIn(start, end)
    }

    val candidates = notes.groupBy { snap(it.start) }.map { (tick, sameOnset) ->
        tick to sameOnset.maxBy { it.end - it.start }
    }
    return buildList {
        var cursor = start
        for ((index, candidate) in candidates.withIndex()) {
            val (startTick, note) = candidate
            val next = candidates.getOrNull(index + 1)?.first ?: end
            val from = maxOf(cursor, startTick)
            val step = if ((from - from.mod(BEAT)) / BEAT in tripletBeats) TRIPLET_STEP else STRAIGHT_STEP
            val to = minOf(next, maxOf(snap(note.end), from + step))
            if (to > from) {
                add(QuantizedNote(from, to, note))
                cursor = to
            }
        }
    }
}

private fun addEvents(
    events: MutableList<MelodyEvent>,
    from: Int,
    to: Int,
    measureStart: Int,
    note: QuantizedNote?,
    tripletBeats: Set<Int>,
) {
    val lastBeat = to - to.mod(BEAT)
    val endsInsideTriplet = to != lastBeat && lastBeat / BEAT in tripletBeats
    var tick = from
    while (tick < to) {
        val inBeat = tick.mod(BEAT)
        val inTripletBeat = (tick - inBeat) / BEAT in tripletBeats
        val triplet = inTripletBeat && (inBeat != 0 || to - tick < BEAT)
        val limit = if (endsInsideTriplet && tick < lastBeat) lastBeat else to
        val length = if (triplet) minOf(BEAT - inBeat, limit - tick) else limit - tick
        val value = if (triplet) {
            if (length == 16) NoteValue(16, "quarter") else NoteValue(8, "eighth")
        } else {
            straightValues.first {
                val target = tick + it.ticks
                it.ticks <= length && (inBeat == 0 || it.ticks <= BEAT - inBeat) &&
                    (target.mod(BEAT) == 0 || (target - target.mod(BEAT)) / BEAT !in tripletBeats)
            }
        }
        val next = tick + value.ticks
        events += MelodyEvent(
            tick - measureStart, value.ticks, note?.source?.pitch,
            note?.source?.let { (it.start * 1_000).roundToLong() },
            note?.source?.let { (it.end * 1_000).roundToLong() },
            note != null && next < note.to, note != null && tick > note.from,
            value.type, value.dots, triplet,
        )
        tick = next
    }
}

private fun alignHarmonies(
    timeline: ChordTimeline?,
    grid: BeatGrid,
    start: Int,
    end: Int,
): List<MelodyHarmony> {
    val marks = linkedMapOf<Int, MelodyHarmony>()
    var previous: ChordSymbol? = null
    for (segment in timeline?.segments.orEmpty()) {
        if (segment.uncertain && !segment.edited) continue
        val step = if (segment.edited) STRAIGHT_STEP else BEAT / 2
        val tick = (grid.tick(segment.startMs) / step).roundToInt() * step
        val tolerance = (grid.millis(tick + BEAT) - grid.millis(tick)) * 0.12
        if (tick !in start until end ||
            abs(grid.millis(tick) - segment.startMs) > tolerance.coerceIn(25.0, 75.0)
        ) continue
        if (segment.symbol == ChordSymbol.NoChord) {
            previous = null
        } else if (segment.symbol != previous) {
            marks[tick] = MelodyHarmony(tick, segment.symbol)
            previous = segment.symbol
        }
    }
    return marks.values.toList()
}
