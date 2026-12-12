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
    val originalAudio: Boolean = false,
    val piano: PianoPerformance? = null,
)

internal data class MelodyScore(
    val measures: List<MelodyMeasure>,
    val beatsPerBar: Int,
    val key: ChordKey?,
    val clef: MelodyClef,
    val originalAudio: Boolean = false,
    val piano: Boolean = false,
    val pedals: List<ScorePedal> = emptyList(),
    val compound: Boolean = false,
) {
    fun auditions(): List<ScoreAudition> {
        val hasNotes = measures.any { measure ->
            measure.events.any { it.pitch != null } || measure.bassEvents.any { it.pitch != null }
        }
        if (originalAudio) return if (hasNotes) listOf(ScoreAudition.ORIGINAL) else emptyList()
        val hasChords = measures.any { measure -> measure.harmonies.any { it.symbol != ChordSymbol.NoChord } }
        return buildList {
            if (hasNotes) add(ScoreAudition.MELODY)
            if (hasChords) add(ScoreAudition.ACCOMPANIMENT)
            if (hasNotes && hasChords) add(ScoreAudition.ENSEMBLE)
        }
    }
}

internal enum class MelodyClef(val sign: Char, val line: Int, val staffBottom: Int) {
    TREBLE('G', 2, 4 * 7 + 2),
    BASS('F', 4, 2 * 7 + 4),
}

internal enum class MelodyBeam(val xml: String) {
    BEGIN("begin"), CONTINUE("continue"), END("end"),
    FORWARD_HOOK("forward hook"), BACKWARD_HOOK("backward hook"),
}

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
    val bassEvents: List<MelodyEvent> = emptyList(),
    val beatOffsetTicks: Int = 0,
    val upperClef: MelodyClef? = null,
    val lowerClef: MelodyClef = MelodyClef.BASS,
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
    val beams: List<MelodyBeam> = emptyList(),
    val chord: List<MelodyChordTone> = emptyList(),
    val voice: Int = 1,
    val stemDown: Boolean? = null,
    val velocity: Int = 80,
)

internal data class MelodyChordTone(
    val pitch: Int,
    val originalStartMs: Long,
    val originalEndMs: Long,
    val tieStart: Boolean,
    val tieStop: Boolean,
    val velocity: Int = 80,
)

internal data class MelodyHarmony(val tick: Int, val symbol: ChordSymbol)
internal data class MelodyTempo(val tick: Int, val bpm: Double)

internal data class QuantizedNote(val from: Int, val to: Int, val source: GameNote, val velocity: Int = 80)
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
    beatOffsetMs: Int = 0,
    quantization: MelodyQuantization = MelodyQuantization.SIXTEENTH,
    detectTriplets: Boolean = true,
): MelodyScore {
    require(input.durationMs > 0 && beatsPerBar in 2..4)
    val grid = BeatGrid(if (beatOffsetMs == 0) input.beatsMs else input.beatsMs.map { it + beatOffsetMs })
    val barTicks = beatsPerBar * BEAT
    val downbeat = downbeatIndex.mod(beatsPerBar) * BEAT
    val start = grid.straightTick(0)
    val end = maxOf(start + STRAIGHT_STEP, grid.straightTick(input.durationMs))
    val source = input.notes.filter {
        it.pitch in 0..127 && it.start.isFinite() && it.end.isFinite() &&
            it.end > maxOf(0.0, it.start) && it.start * 1_000 < input.durationMs
    }.sortedBy(GameNote::start)
    val tripletBeats = if (input.originalAudio || !detectTriplets) emptySet() else findTripletBeats(source, grid, start, end, quantization.ticks)
    val notes = if (input.originalAudio) emptyList() else quantize(source, grid, tripletBeats, start, end, quantization.ticks)
    val polyphonic = if (input.originalAudio) quantizeOriginalPitches(source, grid, start, end) else emptyList()
    val treble = PolyphonicStaff(polyphonic.filter { it.source.pitch >= 60 })
    val bass = PolyphonicStaff(polyphonic.filter { it.source.pitch < 60 })
    val clef = if (notes.isNotEmpty() && notes.all { it.source.pitch <= 60 } &&
        notes.any { it.source.pitch < 60 }) MelodyClef.BASS else MelodyClef.TREBLE
    val chords = input.chords?.takeIf { abs(it.durationMs - input.durationMs) <= 120 }
    val harmonies = alignHarmonies(chords, grid, start, end, !input.originalAudio, tripletBeats)

    var bar = start - (start - downbeat).mod(barTicks)
    var number = if (bar == start) 1 else 0
    var noteIndex = 0
    var harmonyIndex = 0
    val measures = buildList {
        while (bar < end) {
            val from = maxOf(bar, start)
            val to = minOf(bar + barTicks, end)
            val marks = buildList {
                while (harmonyIndex < harmonies.size && harmonies[harmonyIndex].tick < to) {
                    val mark = harmonies[harmonyIndex++]
                    add(mark.copy(tick = mark.tick - from))
                }
            }
            val events = mutableListOf<MelodyEvent>()
            var splitIndex = 0
            fun appendMelody(start: Int, end: Int, note: QuantizedNote?) {
                var onset = start
                while (splitIndex < marks.size) {
                    val split = from + marks[splitIndex].tick
                    if (split >= end) break
                    if (split > onset) {
                        addEvents(events, onset, split, from, bar, beatsPerBar, note, tripletBeats)
                        onset = split
                    }
                    splitIndex++
                }
                addEvents(events, onset, end, from, bar, beatsPerBar, note, tripletBeats)
            }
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
                appendMelody(cursor, onset, null)
                appendMelody(onset, release, note)
                cursor = release
                if (note.to > to) break
                noteIndex++
            }
            if (input.originalAudio) treble.appendBar(events, from, to, bar, beatsPerBar)
            else appendMelody(cursor, to, null)
            addBeams(events, from)
            val bassEvents = if (input.originalAudio) buildList {
                bass.appendBar(this, from, to, bar, beatsPerBar)
                addBeams(this, from)
            } else emptyList()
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
                events, marks, to - from != barTicks, tempos, bassEvents, from - bar))
            bar += barTicks
        }
    }
    return MelodyScore(measures, beatsPerBar, chords?.key, clef, input.originalAudio)
}

internal class BeatGrid(private val beats: List<Long>) {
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

internal fun findTripletBeats(
    notes: List<GameNote>,
    grid: BeatGrid,
    start: Int,
    end: Int,
    straightStep: Int,
): Set<Int> {
    val positions = notes.flatMap { listOf(it.start, it.end) }.map { grid.tick((it * 1_000).roundToLong()) }
    return positions.groupBy { floor(it / BEAT).toInt() }
        .filter { (beat, ticks) ->
            if (beat * BEAT < start || (beat + 1) * BEAT > end) return@filter false
            val offsets = ticks.map { it - beat * BEAT }
            val fitsTriplet = offsets.minOf { abs(it - 8) } <= 1.5 &&
                offsets.minOf { abs(it - 16) } <= 1.5
            fitsTriplet && offsets.sumOf { abs(it - (it / TRIPLET_STEP).roundToInt() * TRIPLET_STEP) } <
                offsets.sumOf { abs(it - (it / straightStep).roundToInt() * straightStep) }
        }.keys
}

private fun quantize(
    notes: List<GameNote>,
    grid: BeatGrid,
    tripletBeats: Set<Int>,
    start: Int,
    end: Int,
    straightStep: Int,
): List<QuantizedNote> {
    fun snap(seconds: Double): Int {
        val tick = grid.tick((seconds * 1_000).roundToLong())
        val step = if (floor(tick / BEAT).toInt() in tripletBeats) TRIPLET_STEP else straightStep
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
            val step = if ((from - from.mod(BEAT)) / BEAT in tripletBeats) TRIPLET_STEP else straightStep
            val to = minOf(next, maxOf(snap(note.end), from + step))
            if (to > from) {
                add(QuantizedNote(from, to, note))
                cursor = to
            }
        }
    }
}

private fun quantizeOriginalPitches(
    source: List<GameNote>,
    grid: BeatGrid,
    start: Int,
    end: Int,
): List<QuantizedNote> = source.groupBy(GameNote::pitch).values.flatMap { samePitch ->
    val attacks = samePitch.groupBy { grid.straightTick((it.start * 1_000).roundToLong()).coerceIn(start, end) }
        .entries.toList()
    attacks.mapIndexedNotNull { index, (from, candidates) ->
        val note = candidates.maxBy(GameNote::end)
        val nextOnset = attacks.getOrNull(index + 1)?.key ?: end
        val release = grid.straightTick((note.end * 1_000).roundToLong())
        val to = minOf(nextOnset, maxOf(from + STRAIGHT_STEP, release))
        if (to > from) QuantizedNote(from, to, note) else null
    }
}.sortedWith(compareBy({ it.from }, { it.source.pitch }))

internal class PolyphonicStaff(private val notes: List<QuantizedNote>) {
    private val active = mutableListOf<QuantizedNote>()
    private var index = 0

    fun appendBar(events: MutableList<MelodyEvent>, from: Int, to: Int, bar: Int, meter: Int, triplets: Set<Int> = emptySet()) {
        var tick = from
        while (tick < to) {
            active.removeAll { it.to <= tick }
            while (index < notes.size && notes[index].from <= tick) active.add(notes[index++])
            val boundary = minOf(to, notes.getOrNull(index)?.from ?: to, active.minOfOrNull { it.to } ?: to)
            val sounding = active.sortedBy { it.source.pitch }
            val first = events.size
            addEvents(events, tick, boundary, from, bar, meter, sounding.firstOrNull(), triplets)
            if (sounding.size > 1) {
                for (i in first until events.size) {
                    val event = events[i]
                    val startTick = from + event.tick
                    events[i] = event.copy(chord = sounding.drop(1).map { note ->
                        MelodyChordTone(
                            note.source.pitch, (note.source.start * 1_000).roundToLong(),
                            (note.source.end * 1_000).roundToLong(), tieStart = startTick + event.ticks < note.to,
                            tieStop = startTick > note.from, velocity = note.velocity,
                        )
                    })
                }
            }
            tick = boundary
        }
    }
}

private fun addEvents(
    events: MutableList<MelodyEvent>,
    from: Int,
    to: Int,
    measureStart: Int,
    barStart: Int,
    beatsPerBar: Int,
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
            val crossedBeat = (tick - barStart) / BEAT + 1
            // Allow midpoint syncopation across weak beats, keeping strong beats and pickups legible.
            val syncopated = note != null && inBeat == BEAT / 2 && crossedBeat < beatsPerBar &&
                !(beatsPerBar == 4 && crossedBeat == 2)
            straightValues.first {
                val target = tick + it.ticks
                val fitsBeat = inBeat == 0 || it.ticks <= BEAT - inBeat ||
                    (syncopated && it.ticks in BEAT..(BEAT + BEAT / 2))
                it.ticks <= length && fitsBeat &&
                    (target.mod(BEAT) == 0 || (target - target.mod(BEAT)) / BEAT !in tripletBeats)
            }
        }
        val next = tick + value.ticks
        events += MelodyEvent(
            tick - measureStart, value.ticks, note?.source?.pitch,
            note?.source?.let { (it.start * 1_000).roundToLong() },
            note?.source?.let { (it.end * 1_000).roundToLong() },
            note != null && next < note.to, note != null && tick > note.from,
            value.type, value.dots, triplet, velocity = note?.velocity ?: 80,
        )
        tick = next
    }
}

internal fun addBeams(events: MutableList<MelodyEvent>, measureStart: Int, group: Int = BEAT) {
    fun levels(event: MelodyEvent): Int = if (event.pitch == null) 0 else when (event.type) {
        "eighth" -> 1
        "16th" -> 2
        else -> 0
    }
    val beatOffset = measureStart.mod(group)
    fun connected(left: Int, right: Int): Boolean {
        val a = events.getOrNull(left) ?: return false
        val b = events.getOrNull(right) ?: return false
        return levels(a) > 0 && levels(b) > 0 && a.triplet == b.triplet &&
            (a.tick + beatOffset) / group == (b.tick + beatOffset) / group
    }
    fun beam(before: Boolean, after: Boolean): MelodyBeam = when {
        before && after -> MelodyBeam.CONTINUE
        before -> MelodyBeam.END
        else -> MelodyBeam.BEGIN
    }
    for (index in events.indices) {
        val event = events[index]
        if (levels(event) == 0) continue
        val before = connected(index - 1, index)
        val after = connected(index, index + 1)
        if (!before && !after) continue
        val primary = beam(before, after)
        val beams = if (levels(event) == 1) listOf(primary) else {
            val secondaryBefore = before && levels(events[index - 1]) == 2
            val secondaryAfter = after && levels(events[index + 1]) == 2
            val secondary = when {
                secondaryBefore || secondaryAfter -> beam(secondaryBefore, secondaryAfter)
                !before || (after && (event.tick + beatOffset).mod(BEAT) <= BEAT / 2) ->
                    MelodyBeam.FORWARD_HOOK
                else -> MelodyBeam.BACKWARD_HOOK
            }
            listOf(primary, secondary)
        }
        events[index] = event.copy(beams = beams)
    }
}

private fun alignHarmonies(
    timeline: ChordTimeline?,
    grid: BeatGrid,
    start: Int,
    end: Int,
    includeSilence: Boolean,
    tripletBeats: Set<Int>,
): List<MelodyHarmony> {
    val marks = linkedMapOf<Int, ChordSymbol>()
    for (segment in timeline?.segments.orEmpty()) {
        val uncertain = segment.uncertain && !segment.edited
        if (uncertain && !includeSilence) continue
        val position = grid.tick(segment.startMs)
        val step = when {
            floor(position / BEAT).toInt() in tripletBeats -> TRIPLET_STEP
            includeSilence || segment.edited -> STRAIGHT_STEP
            else -> BEAT / 2
        }
        val tick = (position / step).roundToInt() * step
        val tolerance = (grid.millis(tick + BEAT) - grid.millis(tick)) * 0.12
        if (!includeSilence && abs(grid.millis(tick) - segment.startMs) > tolerance.coerceIn(25.0, 75.0)) continue
        if (tick >= end) continue
        marks[tick.coerceAtLeast(start)] = if (uncertain) ChordSymbol.NoChord else segment.symbol
    }
    var previous = ChordSymbol.NoChord
    return buildList {
        for ((tick, symbol) in marks) {
            if (symbol != previous && (includeSilence || symbol != ChordSymbol.NoChord)) {
                add(MelodyHarmony(tick, symbol))
            }
            previous = symbol
        }
    }
}
