package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.game.GameNote
import io.github.pisces312.music.score.ChordKey
import io.github.pisces312.music.score.MELODY_TICKS_PER_BEAT
import io.github.pisces312.music.score.MelodyChordTone
import io.github.pisces312.music.score.MelodyClef
import io.github.pisces312.music.score.MelodyEvent
import io.github.pisces312.music.score.MelodyMeasure
import io.github.pisces312.music.score.MelodyScore
import io.github.pisces312.music.score.MelodyTempo
import io.github.pisces312.music.score.ScorePedal
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal data class PianoPerformance(val velocities: List<Int>, val pedals: List<PianoPedal>)
internal data class PianoPedal(val start: Double, val end: Double, val control: Int)

private const val Q = MELODY_TICKS_PER_BEAT
private val sightReadingLengths = intArrayOf(4 * Q, 3 * Q, 2 * Q, 3 * Q / 2, Q, 3 * Q / 4, Q / 2, Q / 4)

// Prefer a stable pulse only when attacks throughout the recording support it.
internal fun pianoBeats(grid: OriginalBeatGrid, notes: List<GameNote>, duration: Long): OriginalBeatGrid {
    if (notes.size < 16 || duration < 4000) return grid
    val intervals = grid.beatsMs.zipWithNext { a, b -> b - a }.sorted()
    val bpm = (60000.0 / intervals[intervals.size / 2]).roundToInt().coerceIn(40, 240)
    val attacks = notes.map { it.start * 1000 }
    val first = attacks.first()
    val anchor = if (first < 45) 0.0 else first
    val candidates = buildList {
        addAll(bpm - 6..bpm + 6)
        if (bpm < 84) addAll(bpm * 2 - 6..bpm * 2 + 6)
        if (bpm > 155) addAll(bpm / 2 - 6..bpm / 2 + 6)
    }
    fun agreement(tempo: Int): Double {
        val period = 60000.0 / tempo
        return attacks.sumOf {
            val beat = (it - anchor) / period
            val error = abs(beat * 4 - (beat * 4).roundToInt()) * period / 4
            if (error > 32) 0.0 else if (abs(beat - beat.roundToInt()) < .07) 1.0 else .78
        } / attacks.size
    }
    val tempo = candidates.maxBy { agreement(it) - abs(it - 110) * .0005 }
    if (agreement(tempo) < .73) return grid
    val period = 60000.0 / tempo
    val origin = anchor % period
    val beats = generateSequence(0) { it + 1 }.map { (origin + it * period).roundToLong() }
        .takeWhile { it < duration }.toList()
    val accents = IntArray(4)
    for (attack in attacks) {
        val beat = (attack - origin) / period
        if (abs(beat - beat.roundToInt()) < .08) accents[beat.roundToInt().mod(4)]++
    }
    val strong = accents.indices.maxBy { accents[it] }
    val four = grid.beatsPerBar == 4 && accents[strong] * 3 >= accents.sum()
    return OriginalBeatGrid(beats, if (four) strong else grid.downbeatIndex, if (four) 4 else grid.beatsPerBar)
}

internal fun pianoGrid(input: MelodyInput, notation: MelodyNotation): List<Long> {
    val tempo = notation.bpm
    val phase = if (notation.sightReading && tempo == null && !notation.compound) sightReadingPhase(input, notation) else 0L
    val offset = phase + notation.offsetMs
    val first = input.beatsMs.first() + offset
    if (tempo == null) return input.beatsMs.map { it + offset }
    val period = 60000.0 / tempo
    return List(maxOf(2, ((input.durationMs - first) / period).roundToInt() + 2)) {
        first + (it * period).roundToLong()
    }
}

private fun sightReadingPhase(input: MelodyInput, notation: MelodyNotation): Long {
    if (input.notes.size < 16) return 0L
    val grid = BeatGrid(input.beatsMs)
    val step = notation.quantization.ticks
    val attacks = input.notes.map { grid.tick((it.start * 1000).roundToLong()) }
    fun agreement(shift: Int): Double = attacks.sumOf { tick ->
        val position = (tick - shift) / step
        maxOf(0.0, 1.0 - abs(position - position.roundToInt()) / .38)
    } / attacks.size
    val unshifted = agreement(0)
    val best = (-step / 2..step / 2).maxBy { agreement(it) - abs(it) * .001 }
    if (agreement(best) < maxOf(.57, unshifted + .045)) return 0L
    val first = attacks.first()
    val period = notation.meter * Q
    val repeatedOpening = input.notes.zip(attacks).any { (note, tick) ->
        val elapsed = tick - first
        note.pitch == input.notes.first().pitch &&
            (abs(elapsed - period) < step / 2.0 || abs(elapsed - period / 2.0) < step / 2.0)
    }
    val opening = best + ((first - best) / step).roundToInt() * step
    val shift = if (repeatedOpening && abs(opening) <= Q / 2) opening else best
    return grid.millis(shift).roundToLong() - input.beatsMs.first()
}

private fun pianoNotes(
    input: MelodyInput, grid: BeatGrid, start: Int, end: Int, triplets: Set<Int>, step: Int, sightReading: Boolean,
): List<QuantizedNote> {
    val velocities = requireNotNull(input.piano).velocities
    fun division(tick: Int) = if (Math.floorDiv(tick, Q) in triplets) 8 else step
    fun following(tick: Int): Int {
        val size = division(tick)
        return tick + size - tick.mod(size)
    }
    fun snap(time: Double, release: Boolean): Int {
        val value = grid.tick((time * 1000).roundToLong())
        val size = division(floor(value).toInt())
        val next = kotlin.math.ceil(value / 12).toInt() * 12
        if (!sightReading && release && size == 6 && next - value < 5.5) return next
        return (value / size).roundToInt() * size
    }
    val last = IntArray(128) { start - 1 }
    val lastSlot = maxOf(start, end - if (division(end - 1) == 8) 8 else 6)
    val notes = input.notes.mapIndexed { index, key ->
        val prior = last[key.pitch]
        val earliest = if (prior < start) start else following(prior)
        val from = maxOf(earliest, minOf(lastSlot, snap(key.start, false)))
        last[key.pitch] = from
        QuantizedNote(from, maxOf(following(from), snap(key.end, true)), key, velocities[index])
    }
    val next = IntArray(128) { end }
    return notes.asReversed().mapNotNull { note ->
        val pitch = note.source.pitch
        val to = minOf(next[pitch], note.to)
        next[pitch] = minOf(next[pitch], note.from)
        if (to > note.from) note.copy(to = to) else null
    }.sortedWith(compareBy({ it.from }, { it.source.pitch }))
}

private fun sightReadingFigures(
    notes: List<QuantizedNote>,
    upper: Boolean,
    step: Int,
    triplets: Set<Int>,
): List<QuantizedNote> {
    val attacks = notes.groupBy { it.from }.entries.toList()
    return attacks.flatMapIndexed { i, (from, chord) ->
        val next = attacks.getOrNull(i + 1)
        val slot = if (Math.floorDiv(from, Q) in triplets) 8 else step
        val limit = next?.key ?: (from + Q)
        val gap = limit - from
        if (gap < slot || Math.floorDiv(limit, Q) in triplets || slot == 8) return@flatMapIndexed chord
        val (held, moving) = chord.partition { note ->
            val pitch = note.source.pitch
            val duration = note.to - from
            val foreground = if (upper) {
                pitch == chord.maxOf { it.source.pitch } &&
                    next?.value.orEmpty().none { it.source.pitch >= pitch }
            } else {
                pitch == chord.minOf { it.source.pitch } &&
                    next?.value.orEmpty().none { it.source.pitch <= pitch }
            }
            foreground && duration >= (if (upper) Q * 3 / 4 else Q) && duration >= gap * 2
        }
        if (moving.isEmpty()) return@flatMapIndexed held
        val typicalEnd = moving.map { it.to }.sorted().let { it[it.size / 2] }
        val end = when {
            next == null -> typicalEnd
            gap <= Q / 2 -> limit
            gap <= Q && typicalEnd >= limit - slot -> limit
            else -> minOf(limit, typicalEnd)
        }
        val inBeat = from.mod(Q)
        val room = if (inBeat == 0) end - from else minOf(end - from, Q - inBeat)
        val length = sightReadingLengths.firstOrNull { value ->
            value in slot..room && (from + value).let { it.mod(Q) == 0 || Math.floorDiv(it, Q) !in triplets }
        } ?: slot
        chord.map { note -> if (note in held) note else note.copy(to = from + length) }
    }
}

// Find a continuous split through the sounding pitches, including held notes.
// Assign each key once, even if the split moves while it is held.
private fun splitStaves(notes: List<QuantizedNote>): Pair<List<QuantizedNote>, List<QuantizedNote>> {
    val groups = notes.groupBy { Math.floorDiv(it.from, Q) }.entries.toList()
    val active = mutableListOf<QuantizedNote>()
    data class Split(val pitch: Int, val cost: Double, val previous: Int)
    val paths = mutableListOf<List<Split>>()
    for ((beat, attacks) in groups) {
        active.removeAll { it.to <= beat * Q }
        active.addAll(attacks)
        val pitches = active.map { it.source.pitch }.distinct().sorted()
        val previous = paths.lastOrNull().orEmpty()
        val gap = paths.isEmpty() || beat - groups[paths.lastIndex].key > 2
        paths += (0..pitches.size).map { i ->
            val low = pitches.getOrNull(i - 1)
            val high = pitches.getOrNull(i)
            val split = when {
                low == null -> minOf(60, pitches.first())
                high == null -> maxOf(60, pitches.last() + 1)
                else -> (low + high + 1) / 2
            }
            fun stretch(span: Int) = maxOf(0, span - 12) * 1.8
            val cost = if (low == null || high == null) {
                val outside = if (low == null) 60 - pitches.first() else pitches.last() - 59
                stretch(pitches.last() - pitches.first()) + maxOf(0, outside) * .4
            } else {
                stretch(low - pitches.first()) + stretch(pitches.last() - high) +
                    5.0 - minOf(16, high - low) * .65 + abs(split - 60) * .055
            }
            fun transition(path: Split) = path.cost + if (gap) 0.0 else minOf(4.0, abs(path.pitch - split) * .32)
            val prior = previous.indices.minByOrNull { transition(previous[it]) }
            Split(split, cost + (prior?.let { transition(previous[it]) } ?: 0.0), prior ?: 0)
        }
    }
    var index = paths.lastOrNull()?.indices?.minBy { paths.last()[it].cost } ?: 0
    val splits = mutableMapOf<Int, Int>()
    for (i in paths.indices.reversed()) {
        val chosen = paths[i][index]
        splits[groups[i].key] = chosen.pitch
        index = chosen.previous
    }
    return notes.partition { it.source.pitch >= splits.getValue(Math.floorDiv(it.from, Q)) }
}

// Recover written values from repeated accompaniment figures. Leave isolated
// gaps, irregular phrases and the original key releases alone.
private fun regularFigures(notes: List<QuantizedNote>, length: Int, downbeat: Int): List<QuantizedNote> {
    val bars = notes.groupBy { Math.floorDiv(it.from - downbeat, length) }
    val patterns = bars.mapValues { (_, bar) -> bar.map { (it.from - downbeat).mod(length) } }
    return bars.flatMap { (number, bar) ->
        val rhythm = patterns.getValue(number)
        if (rhythm != patterns[number - 1] && rhythm != patterns[number + 1]) return@flatMap bar
        val ticks = rhythm.distinct()
        if (ticks.size < 2 || ticks.first() != 0 || ticks.indices.any { ticks[it] * ticks.size != it * length }) {
            return@flatMap bar
        }
        val step = length / ticks.size
        val top = bar.getOrNull(1)?.takeIf { key ->
            bar.size == ticks.size + 1 && key.from == bar.first().from && ticks.size >= 4 &&
                key.to - key.from >= 2 * step && bar.drop(2).all { it.source.pitch < key.source.pitch }
        }
        if (top == null && bar.size != ticks.size) return@flatMap bar
        bar.map { key ->
            val duration = key.to - key.from
            when {
                key == top -> key.copy(to = key.from + length)
                duration * 5 in step * 3..step * 6 -> key.copy(to = key.from + step)
                else -> key
            }
        }
    }
}

private class PianoStaff(notes: List<QuantizedNote>) {
    private val voices: List<PolyphonicStaff>

    init {
        val lanes = mutableListOf(mutableListOf<QuantizedNote>())
        val ends = IntArray(4) { Int.MIN_VALUE }
        for ((tick, attacks) in notes.groupBy { it.from }) {
            for (chord in attacks.groupBy { it.to }.values.sortedByDescending { it.last().source.pitch }) {
                val lane = ends.indexOfFirst { it <= tick }.takeIf { it >= 0 } ?: ends.indices.minBy { ends[it] }
                if (lane == lanes.size) lanes.add(mutableListOf())
                lanes[lane].addAll(chord)
                ends[lane] = maxOf(ends[lane], chord.first().to)
            }
        }
        voices = lanes.map(::PolyphonicStaff)
    }

    fun measure(from: Int, to: Int, bar: Int, notation: MelodyNotation, triplets: Set<Int>): List<MelodyEvent> {
        val parts = voices.mapIndexedNotNull { index, staff ->
            val events = mutableListOf<MelodyEvent>()
            staff.appendBar(events, from, to, bar, notation.meter, triplets)
            if (events.none { it.pitch != null }) return@mapIndexedNotNull null
            addBeams(events, from - bar, if (notation.compound) 36 else Q)
            index to events
        }
        if (parts.isEmpty()) return buildList {
            PolyphonicStaff(emptyList()).appendBar(this, from, to, bar, notation.meter)
        }
        val top = parts.maxBy { (_, events) -> events.mapNotNull { it.pitch }.average() }.first
        return parts.flatMap { (index, events) ->
            events.map { it.copy(voice = index + 1, stemDown = if (parts.size > 1) index != top else null) }
        }
    }
}

private fun clefs(bars: List<List<MelodyEvent>>, default: MelodyClef): List<MelodyClef> {
    val choices = MelodyClef.entries
    val back = Array(bars.size) { IntArray(2) }
    var costs = DoubleArray(2) { if (it == default.ordinal) 0.0 else 14.0 }
    for ((i, events) in bars.withIndex()) {
        val pitches = events.flatMap { listOfNotNull(it.pitch) + it.chord.map(MelodyChordTone::pitch) }
        costs = DoubleArray(2) { c ->
            val mid = if (choices[c] == MelodyClef.TREBLE) 71 else 50
            val ledger = pitches.sumOf { maxOf(0, abs(it - mid) - 8).coerceAtMost(14) }
            val change = if (events.any { it.tieStop && it.tick == 0 }) 31 else 20
            val prior = if (costs[c] <= costs[1 - c] + change) c else 1 - c
            back[i][c] = prior
            costs[prior] + (if (prior == c) 0 else change) + ledger + if (choices[c] == default) 0.0 else 1.0
        }
    }
    var c = costs.indices.minBy { costs[it] }
    return bars.indices.reversed().map { i -> choices[c].also { c = back[i][c] } }.reversed()
}

private fun pianoKey(notes: List<GameNote>): ChordKey? {
    if (notes.size < 12) return null
    val histogram = DoubleArray(12)
    notes.forEach { histogram[it.pitch % 12] += (it.end - it.start).coerceIn(.1, 2.0) }
    val major = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    val minor = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
    return (0..23).map { ChordKey(it % 12, it >= 12) }.maxBy { key ->
        val weights = if (key.minor) minor else major
        val mean = weights.average()
        histogram.indices.sumOf { histogram[it] * (weights[(it - key.tonic).mod(12)] - mean) } /
            kotlin.math.sqrt(weights.sumOf { (it - mean) * (it - mean) })
    }
}

internal fun buildPianoScore(input: MelodyInput, notation: MelodyNotation): MelodyScore {
    val performance = requireNotNull(input.piano)
    val grid = BeatGrid(pianoGrid(input, notation))
    val rawStart = grid.straightTick(0)
    val start = if (notation.sightReading && rawStart == -6 && notation.downbeat == 0 &&
        (input.notes.firstOrNull()?.let { grid.straightTick((it.start * 1000).roundToLong()) } ?: -6) >= 0
    ) 0 else rawStart
    val meter = notation.meter
    val length = meter * Q
    val last = input.notes.maxOfOrNull { grid.straightTick((it.end * 1000).roundToLong()) }
    val full = maxOf(start + 6, grid.straightTick(input.durationMs))
    val end = if (last == null || last <= start) full else minOf(full, last + (notation.downbeat * Q - last).mod(length))
    val step = notation.quantization.ticks
    val triplets = if (notation.detectTriplets && !notation.compound)
        findTripletBeats(input.notes, grid, start, end, step) else emptySet()
    val (upper, lower) = splitStaves(pianoNotes(input, grid, start, end, triplets, step, notation.sightReading))
    fun staff(notes: List<QuantizedNote>, top: Boolean): PianoStaff {
        val regular = regularFigures(notes, length, notation.downbeat * Q)
        return PianoStaff(if (notation.sightReading) sightReadingFigures(regular, top, step, triplets) else regular)
    }
    val right = staff(upper, true)
    val left = staff(lower, false)
    val bars = mutableListOf<MelodyMeasure>()
    var bar = start - (start - notation.downbeat * Q).mod(length)
    var number = if (bar == start) 1 else 0
    while (bar < end) {
        val from = maxOf(start, bar)
        val to = minOf(end, bar + length)
        val changes = buildList {
            var tick = from - from.mod(Q) + Q
            while (tick < to) {
                add(MelodyTempo(tick - from, grid.tempo(tick)))
                tick += Q
            }
        }
        bars += MelodyMeasure(number++, if (from == start) 0L else grid.millis(from).roundToLong(),
            if (to == full) input.durationMs else grid.millis(to).roundToLong(), to - from, grid.tempo(from),
            right.measure(from, to, bar, notation, triplets), emptyList(), to - from != length, changes,
            left.measure(from, to, bar, notation, triplets), from - bar)
        bar += length
    }
    val top = clefs(bars.map { it.events }, MelodyClef.TREBLE)
    val bottom = clefs(bars.map { it.bassEvents }, MelodyClef.BASS)
    val measures = bars.mapIndexed { i, m ->
        m.copy(upperClef = notation.upper ?: top[i], lowerClef = notation.lower ?: bottom[i])
    }
    fun pedalTick(time: Double) = grid.tick((time * 1000).roundToLong()).roundToInt().coerceIn(start, end) - start
    val pedals = if (notation.pedal) performance.pedals.mapNotNull {
        val from = pedalTick(it.start)
        val to = pedalTick(it.end)
        if (from < to) ScorePedal(from, to, it.control) else null
    } else emptyList()
    return MelodyScore(measures, meter, pianoKey(input.notes), MelodyClef.TREBLE,
        originalAudio = true, piano = true, pedals = pedals, compound = notation.compound)
}
