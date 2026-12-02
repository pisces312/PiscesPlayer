/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026 for PixelPlayerOSS
 * (docs/rhythm-chart-ladder-plan.md §4.3).
 */
package com.pisces312.piscesplayer.data.rhythm

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min

internal class EmptyRhythmDerivation : Exception("No playable notes in this derivation")

/**
 * Turns the per-song master chart into one difficulty. Two derivation paths live here:
 *
 * - [derive] is v2: it snaps every note to a quantization cell. It survives for osu-style grids,
 *   the golden fixtures and the direct `RhythmChartGenerator.render` path; **it moves timestamps**.
 * - [deriveOnsetNative] is v3 and is what the app uses: it only *selects* master notes, so every
 *   derived note keeps the exact onset time the detector produced
 *   (`docs/rhythm-chart-ladder-plan.md` §17).
 *
 * The v2 rules are still described here because the legacy path is tested against the direct
 * generator note for note. Four details are load-bearing there:
 * - the cell key is the grid **index**, not the snapped timestamp, so floating point noise can
 *   not move a note into the neighbouring cell;
 * - the note is re-emitted at the cell time, not at the master's timestamp. A v2 difficulty is a
 *   quantized chart; keeping the raw onset time would leave notes off the beat grid;
 * - lane de-duplication is re-applied. Thinning a master can bring two same-lane notes next to
 *   each other;
 * - a cell may hold more than one note ([maxChord]). The onset detector runs on a single
 *   summed onset function, so a kick and a snare hitting together collapse into one peak and
 *   never become a chord on their own; recovering the second note from the other onsets that
 *   share the cell is what produces double and triple notes.
 */
internal object RhythmChartDeriver {

    /** Hard ceiling on notes per cell: lanes are only four, and three is already a lot to hit. */
    const val MAX_CHORD_NOTES = 3

    /**
     * A secondary note has to be at least this strong relative to the cell's strongest one.
     * This is a noise floor, not a musical threshold: without it a barely-detected blip next to
     * a loud kick would be promoted into a chord.
     */
    internal const val CHORD_MIN_STRENGTH_RATIO = 0.2f

    /**
     * How close two onsets have to be to count as one hit on two keys, in milliseconds.
     *
     * Without this a coarse grid would turn into a chord machine: an Easy cell spans a whole
     * beat, so every beat would become a double and Easy would stop being easier than Normal.
     * 70 ms sits between the PERFECT (60) and GREAT (90) judgement windows, i.e. close enough
     * that one press of two fingers reads as simultaneous rather than as two separate hits.
     */
    internal const val CHORD_WINDOW_MS = 70.0

    /**
     * Quiet-cell rule: a cell whose best onset's rms is below this fraction of the median cell
     * rms stays empty instead of filling the slot — a fade-out tail or a drumless outro does not
     * need a note on every beat (real-device feedback 2026-11-20). The 35% cut matches the
     * hand-tap chart: its skipped quiet cells sat at rms 0.15 against 0.53 for the tapped ones.
     * Notes without rms data (0 = unknown, legacy masters) never trigger the rule.
     */
    internal const val QUIET_CELL_RMS_FRACTION = 0.35

    /**
     * @param maxChord notes allowed per cell, 1..[MAX_CHORD_NOTES]. 1 reproduces the single-note
     *   ladder exactly, which is what the golden fixture (and the Python reference) expects.
     * @param timing beat grid to snap to. The default is the master's own timing — the tracked
     *   piecewise grid for a current master; the repository passes the same list (or a
     *   [RhythmTimingRefiner] result for a legacy single-point master) so the grid follows
     *   tempo drift between anchors.
     */
    fun derive(
        master: RhythmChart,
        difficulty: DspDifficultySpec,
        laneStrategy: LaneStrategy = LaneStrategy.BAND_ORDER,
        maxChord: Int = 1,
        timing: List<RhythmTimingPoint> = master.timing,
    ): RhythmChart {
        require(master.notes.isNotEmpty()) { "master chart has no notes" }
        val points = timing.ifEmpty { listOf(RhythmTimingPoint(0, DEFAULT_BEAT_MS)) }
            .sortedBy { it.timeMs }
        require(points.all { it.beatMs > 0.0 }) {
            "invalid beat length ${points.firstOrNull { it.beatMs <= 0.0 }?.beatMs}"
        }
        val easyGrid = difficulty == DspDifficultySpec.EASY
        val adaptiveHard = difficulty == DspDifficultySpec.HARD
        val chord = if (easyGrid) 1 else maxChord.coerceIn(1, MAX_CHORD_NOTES)

        // Key by snapped millisecond so adjacent timing segments share their boundary cell.
        val cells = HashMap<Int, MutableList<RhythmNote>>(master.notes.size)
        val halfBeats = HashMap<Int, MutableList<RhythmNote>>()
        val sparseSlots = sparseBeatSlots(points, difficulty, master.durationMs)
        for (note in master.notes) {
            val index = timingIndexAt(note.timeMs, points)
            val cell = if (sparseSlots == null) {
                snapInSegment(note.timeMs, points, index, difficulty.gridDiv, difficulty.slotBeats)
            } else {
                nearestSlot(note.timeMs, sparseSlots)
            }
            cells.getOrPut(cell) { ArrayList(2) } += note
            if (adaptiveHard && points[index].beatMs > 500.0) {
                val half = snapInSegment(note.timeMs, points, index, gridDiv = 2, slotBeats = 1)
                if (half != cell && half in 0..master.durationMs &&
                    abs(note.timeMs - half) <= min(CHORD_WINDOW_MS, points[index].beatMs * 0.12)
                ) {
                    halfBeats.getOrPut(half) { ArrayList(2) } += note
                }
            }
        }

        // The quiet-cell gate compares against the median cell's own level, so a song that has
        // gone quiet keeps its slots empty while loud material is untouched.
        val cellRms = cells.values
            .map { list -> list.minWith(CANDIDATE_ORDER).rms }
            .filter { it > 0f }
            .sorted()
        val quietRmsGate = cellRms.getOrNull(cellRms.size / 2)?.times(QUIET_CELL_RMS_FRACTION)

        if (halfBeats.isNotEmpty()) {
            // Reserve a candidate for every audible whole beat before allocating extra hits.
            val beatNotes = cells.mapNotNull { (time, notes) ->
                if (time !in 0..master.durationMs) return@mapNotNull null
                notes.filter { isAudible(it, quietRmsGate) }
                    .minWithOrNull(compareBy<RhythmNote> { abs(it.timeMs - time) }.then(CANDIDATE_ORDER))
                    ?.let { time to it }
            }.toMap()
            val reserved = beatNotes.values.toHashSet()
            val eligible = halfBeats.entries.mapNotNull { (time, candidates) ->
                if (time in beatNotes) return@mapNotNull null
                val index = timingIndexAt(time, points)
                val beat = points[index].beatMs
                val before = snapTime(time - (beat / 4).toInt(), points, 1)
                val after = snapTime(time + (beat / 4).toInt(), points, 1)
                val beatStrength = maxOf(
                    beatNotes[before]?.strength ?: 0f,
                    beatNotes[after]?.strength ?: 0f,
                )
                val audible = candidates.filter { it !in reserved && isAudible(it, quietRmsGate) }
                val strongest = audible.maxOfOrNull { it.strength } ?: return@mapNotNull null
                if (strongest < beatStrength * 0.30f) return@mapNotNull null
                time to audible
            }.sortedWith(compareByDescending<Pair<Int, List<RhythmNote>>> { (_, candidates) ->
                candidates.maxOf { it.strength }
            }.thenBy { it.first })
            val chosen = RhythmDeriveFilters.selectWithinDensity(
                eligible, limit = 3.0, reservedTimes = beatNotes.keys,
            ) { it.first }
            for ((time, candidates) in chosen) {
                for (candidate in candidates) {
                    cells.getValue(snapTime(candidate.timeMs, points, gridDiv = 1)).remove(candidate)
                }
                cells[time] = candidates.toMutableList()
            }
        }

        val notes = ArrayList<RhythmNote>(master.notes.size)
        var lastLane = -1
        for (timeMs in cells.keys.sorted()) {
            // Snapping can push the last note of a song past its end; the generator drops those
            // too, so drop them here to keep both paths producing the same note list.
            if (timeMs < 0 || timeMs > master.durationMs) continue

            // Strongest first, ties to the earlier onset: that is the generator's tie-break.
            val bucket = cells.getValue(timeMs)
            val candidates = if (easyGrid || adaptiveHard) {
                bucket.filter { isAudible(it, quietRmsGate) }
            } else {
                bucket
            }.sortedWith(CANDIDATE_ORDER)
            val primary = candidates.firstOrNull() ?: continue
            if (!isAudible(primary, quietRmsGate)) continue
            val primaryLane = avoidRepeatedLane(laneOf(primary, laneStrategy), lastLane, primary.band)
            notes += RhythmNote(
                id = notes.size,
                timeMs = timeMs,
                lane = primaryLane,
                strength = primary.strength,
                band = primary.band,
            )
            lastLane = primaryLane

            if (chord == 1 || candidates.size == 1) continue
            val used = HashSet<Int>(chord)
            used += primaryLane
            val extras = ArrayList<RhythmNote>(chord - 1)
            for (index in 1 until candidates.size) {
                if (extras.size >= chord - 1) break
                val extra = candidates[index]
                // Sorted by strength, so once one is too weak every later one is as well.
                if (extra.strength < primary.strength * CHORD_MIN_STRENGTH_RATIO) break
                // One hit on two keys means the two onsets fire together; anything further
                // apart is a separate note the grid simply cannot place.
                if (abs(extra.timeMs - primary.timeMs) > CHORD_WINDOW_MS) continue
                val lane = laneOf(extra, laneStrategy)
                if (!used.add(lane)) continue
                extras += extra
            }
            // Ascending lane keeps chords canonical in the stored JSON.
            extras.sortBy { laneOf(it, laneStrategy) }
            for (extra in extras) {
                notes += RhythmNote(
                    id = notes.size,
                    timeMs = timeMs,
                    lane = laneOf(extra, laneStrategy),
                    strength = extra.strength,
                    band = extra.band,
                )
            }
        }

        if (notes.isEmpty()) throw EmptyRhythmDerivation()
        return master.copy(
            difficultyName = difficulty.label,
            timing = if (timing.isEmpty()) master.timing else points,
            notes = notes,
        )
    }

    // Multi-beat slots carry their phase through the timing anchors, which can be an odd
    // number of beats apart. Include the nearest slots outside the song for endpoint snapping.
    private fun sparseBeatSlots(
        points: List<RhythmTimingPoint>,
        difficulty: DspDifficultySpec,
        durationMs: Int,
    ): List<Int>? {
        val span = difficulty.slotBeats
        if (span == 1 || difficulty.gridDiv != 1 || points.size == 1) return null
        return buildList {
            val first = points.first()
            val slotMs = first.beatMs * span
            for (slot in floor(-first.timeMs / slotMs).toInt() until 0) {
                add(Math.round(first.timeMs + slot * slotMs).toInt())
            }
            var phase = 0
            for ((index, point) in points.withIndex()) {
                val next = points.getOrNull(index + 1)
                val beatCount = if (next == null) {
                    ceil((durationMs - point.timeMs).coerceAtLeast(0) / point.beatMs).toInt() + span
                } else {
                    Math.round((next.timeMs - point.timeMs) / point.beatMs).toInt().coerceAtLeast(1)
                }
                for (beat in (span - phase) % span until beatCount step span) {
                    val time = Math.round(point.timeMs + beat * point.beatMs).toInt()
                    if (next == null || time < next.timeMs) add(time)
                }
                phase = (phase + beatCount) % span
            }
        }
    }

    private fun nearestSlot(timeMs: Int, slots: List<Int>): Int {
        val found = slots.binarySearch(timeMs)
        if (found >= 0) return slots[found]
        val next = -found - 1
        val before = slots.getOrNull(next - 1) ?: return slots.first()
        val after = slots.getOrNull(next) ?: return slots.last()
        return if (timeMs - before < after - timeMs) before else after
    }

    private fun isAudible(note: RhythmNote, quietRmsGate: Double?): Boolean =
        quietRmsGate == null || note.rms == 0f || note.rms >= quietRmsGate

    /**
     * Snap [timeMs] to the local grid of the timing segment that contains it. Anchors are beat
     * lines, so the grid stays continuous: the boundary beat is both the last cell of one segment
     * and the first cell of the next, and both map to the same millisecond.
     *
     * The anchors are integers while `beatMs` is not, so a segment's own last grid line rounds to
     * within a millisecond of the next anchor. Emitting both would split one beat into two cells
     * a millisecond apart, so the last cell of a segment snaps to the anchor itself.
     *
     * Shared with [RhythmChartGenerator.render] so the direct render and a derivation of the
     * master land on identical cells.
     */
    internal fun snapTime(
        timeMs: Int,
        points: List<RhythmTimingPoint>,
        gridDiv: Int,
        slotBeats: Int = 1,
    ): Int = snapInSegment(timeMs, points, timingIndexAt(timeMs, points), gridDiv, slotBeats)

    private fun timingIndexAt(timeMs: Int, points: List<RhythmTimingPoint>): Int {
        var low = 0
        var high = points.lastIndex
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (points[middle].timeMs <= timeMs) low = middle else high = middle - 1
        }
        return low
    }

    private fun snapInSegment(
        timeMs: Int,
        points: List<RhythmTimingPoint>,
        index: Int,
        gridDiv: Int,
        slotBeats: Int,
    ): Int {
        val point = points[index]
        val grid = point.beatMs * slotBeats / gridDiv
        val cell = Math.round((timeMs - point.timeMs) / grid).toInt()
        val next = points.getOrNull(index + 1)
        if (next != null) {
            val boundaryCell = Math.round((next.timeMs - point.timeMs) / grid).toInt()
            if (boundaryCell >= 1 && cell >= boundaryCell) return next.timeMs
        }
        return Math.round(point.timeMs + cell * grid).toInt()
    }

    /**
     * v3 derivation: select a difficulty out of the master without moving a single timestamp.
     *
     * Snapping to a grid was the only remaining source of chart/audio mismatch once the playback
     * clock was ruled out (`docs/rhythm-clock-drift-diagnostics.md` §6-§7). Here `timeMs` is
     * copied straight from the master; a difficulty becomes a density budget
     * ([DspDeriveProfile]) plus the beat prior below.
     *
     * 1. Group onsets that lie within [CHORD_WINDOW_MS] of the group's first onset. Chords keep
     *    up to [maxChord] notes in distinct lanes.
     * 2. Pick groups with a weighted interval DP, so the gap between one hit's last note and the
     *    next hit's first note is at least `minGapMs` and the kept score is maximal.
     * 3. Trim whole groups until no 1 s window holds more than `maxNotesPerSecond` notes, then
     *    until `maxNotes` (when set) is respected. A chord costs one slot per note.
     * 4. Re-lane and re-apply lane avoidance, because thinning can bring two same-lane notes
     *    next to each other.
     */
    fun deriveOnsetNative(
        master: RhythmChart,
        difficulty: DspDifficultySpec,
        laneStrategy: LaneStrategy = LaneStrategy.BAND_ORDER,
        maxChord: Int = 1,
        profile: DspDeriveProfile = difficulty.profile,
        selection: OnsetSelection = OnsetSelection.BALANCED,
        /** Beat grid for the accent prior; the derive sheet passes the selected timing variant. */
        timing: List<RhythmTimingPoint> = master.timing,
    ): RhythmChart {
        require(master.notes.isNotEmpty()) { "master chart has no notes" }
        val chord = maxChord.coerceIn(
            1, minOf(MAX_CHORD_NOTES, profile.maxNotesPerSecond.toInt().coerceAtLeast(1), profile.maxNotes ?: MAX_CHORD_NOTES),
        )
        val gridTiming = timing.ifEmpty { listOf(RhythmTimingPoint(0, DEFAULT_BEAT_MS)) }

        val selected = when (selection) {
            OnsetSelection.BALANCED ->
                selectGroups(groupOnsets(master.notes, laneStrategy, chord, gridTiming), profile)
            OnsetSelection.MELODY_FIRST -> {
                // Two pools with their own slot budgets: drum onsets cannot eat the melody's
                // slots. Chord grouping is per pool, so a chord straddling both becomes two hits
                // (measured trade-off in tools/rhythm-lab/docs/2026-11-03-melody-selection-comparison.md).
                val melody = master.notes.filter { it.band in MELODY_BANDS }
                val perc = master.notes.filterNot { it.band in MELODY_BANDS }
                val melodyGroups = selectGroups(
                    groupOnsets(melody, laneStrategy, chord.coerceAtMost(profile.melodySlots), gridTiming),
                    profile.copy(maxNotesPerSecond = min(profile.maxNotesPerSecond, profile.melodySlots.toDouble())),
                )
                val percGroups = groupOnsets(perc, laneStrategy, chord.coerceAtMost(profile.percSlots), gridTiming)
                fillWithPercussion(melodyGroups, percGroups, profile)
            }
        }
        val notes = emitNotes(selected, laneStrategy)
        if (notes.isEmpty()) throw EmptyRhythmDerivation()
        return master.copy(difficultyName = difficulty.label, notes = notes)
    }

    /** Built-in ladder convenience: identical to passing [DspDifficulty.spec]. */
    fun derive(
        master: RhythmChart,
        difficulty: DspDifficulty,
        laneStrategy: LaneStrategy = LaneStrategy.BAND_ORDER,
        maxChord: Int = 1,
        timing: List<RhythmTimingPoint> = master.timing,
    ): RhythmChart = derive(master, difficulty.spec, laneStrategy, maxChord, timing)

    /** Built-in ladder convenience: identical to passing [DspDifficulty.spec]. */
    fun deriveOnsetNative(
        master: RhythmChart,
        difficulty: DspDifficulty,
        laneStrategy: LaneStrategy = LaneStrategy.BAND_ORDER,
        maxChord: Int = 1,
        profile: DspDeriveProfile = difficulty.deriveProfile,
        selection: OnsetSelection = OnsetSelection.BALANCED,
        timing: List<RhythmTimingPoint> = master.timing,
    ): RhythmChart = deriveOnsetNative(
        master, difficulty.spec, laneStrategy, maxChord, profile, selection, timing,
    )

    /**
     * BEAT_FIRST derivation: the beat grid is the skeleton, and each beat cell earns its note.
     *
     * Based on the PC lab beat-first derivation from the hand-tap fit.
     *
     * 1. Snap every onset onto the grid cells ([snapTime], [difficulty] gridDiv) and rank the
     *    cell's onsets by drum score (strength x band weight; low bands count more).
     * 2. A cell is kept only when its primary passes the drum gate ([RhythmBeatFirstParams.drumGate])
     *    and the rest test (its drum score is not below `restThreshold` x the local p90 score).
     * 3. Chord extras come from the same cell: at least 20% of the primary's strength, within
     *    [CHORD_WINDOW_MS], in a free lane. Weak candidates are skipped, not cut off.
     * 4. [RhythmBeatFirstParams.densityCap] admits the strongest cells within a sliding 1 s
     *    hit budget. Emitted times are the snapped cell times, and the
     *    [RhythmNote.lowRatio] evidence rides along to the chart.
     */
    fun deriveBeatFirst(
        master: RhythmChart,
        difficulty: DspDifficultySpec,
        laneStrategy: LaneStrategy = LaneStrategy.BAND_ORDER,
        maxChord: Int = 1,
        timing: List<RhythmTimingPoint> = master.timing,
        params: RhythmBeatFirstParams = RhythmBeatFirstParams(),
    ): RhythmChart {
        require(master.notes.isNotEmpty()) { "master chart has no notes" }
        val chord = maxChord.coerceIn(1, MAX_CHORD_NOTES)
        val points = timing.ifEmpty { listOf(RhythmTimingPoint(0, DEFAULT_BEAT_MS)) }
            .sortedBy { it.timeMs }
        require(points.all { it.beatMs > 0.0 }) {
            "invalid beat length ${points.firstOrNull { it.beatMs <= 0.0 }?.beatMs}"
        }

        val cells = HashMap<Int, MutableList<RhythmNote>>(master.notes.size)
        val sparseSlots = sparseBeatSlots(points, difficulty, master.durationMs)
        for (note in master.notes) {
            val cell = if (sparseSlots == null) {
                snapTime(note.timeMs, points, difficulty.gridDiv, difficulty.slotBeats)
            } else {
                nearestSlot(note.timeMs, sparseSlots)
            }
            cells.getOrPut(cell) { ArrayList(2) } += note
        }

        val orderedTimes = cells.keys.filter { it in 0..master.durationMs }.sorted()
        val candidates = orderedTimes.map { timeMs ->
            val ranked = cells.getValue(timeMs).sortedWith(DRUM_CANDIDATE_ORDER)
            BeatCell(timeMs = timeMs, members = ranked, score = drumScore(ranked.first()))
        }
        val scores = candidates.map { it.score }

        val kept = ArrayList<BeatCell>(candidates.size)
        for (candidate in candidates) {
            val primary = candidate.members.first()
            if (!passesDrumGate(primary, params)) continue
            if (params.restThreshold > 0.0) {
                val p90 = localP90(orderedTimes, scores, candidate.timeMs)
                if (p90 > 0.0 && candidate.score < params.restThreshold * p90) continue
            }
            val floor = primary.strength * CHORD_MIN_STRENGTH_RATIO
            val members = ArrayList<RhythmNote>(chord)
            members += primary
            val used = HashSet<Int>(chord)
            used += laneOf(primary, laneStrategy)
            for (other in candidate.members.drop(1)) {
                if (members.size >= chord) break
                // Ranked by drum score, so a weak candidate does not end the loop.
                if (other.strength < floor) continue
                if (abs(other.timeMs - primary.timeMs) > CHORD_WINDOW_MS) continue
                val lane = laneOf(other, laneStrategy)
                if (!used.add(lane)) continue
                members += other
            }
            kept += BeatCell(timeMs = candidate.timeMs, members = members, score = candidate.score)
        }

        val capped = applyBeatDensityCap(kept, params.densityCap)

        val notes = ArrayList<RhythmNote>(capped.sumOf { it.members.size })
        var lastLane = -1
        for (cell in capped) {
            val primary = cell.members.first()
            val originalLane = laneOf(primary, laneStrategy)
            val preferredLane = avoidRepeatedLane(originalLane, lastLane, primary.band)
            val extraLanes = cell.members.drop(1).map { laneOf(it, laneStrategy) }
            val primaryLane = if (preferredLane !in extraLanes) {
                preferredLane
            } else {
                (0 until LaneStrategy.LANE_COUNT).firstOrNull { it != lastLane && it !in extraLanes }
                    ?: originalLane
            }
            lastLane = primaryLane
            notes += RhythmNote(
                id = notes.size,
                timeMs = cell.timeMs,
                lane = primaryLane,
                strength = primary.strength,
                band = primary.band,
                lowRatio = primary.lowRatio,
            )
            val extras = cell.members.drop(1).sortedBy { laneOf(it, laneStrategy) }
            for (extra in extras) {
                notes += RhythmNote(
                    id = notes.size,
                    timeMs = cell.timeMs,
                    lane = laneOf(extra, laneStrategy),
                    strength = extra.strength,
                    band = extra.band,
                    lowRatio = extra.lowRatio,
                )
            }
        }

        if (notes.isEmpty()) throw EmptyRhythmDerivation()
        return master.copy(
            difficultyName = difficulty.label,
            timing = if (timing.isEmpty()) master.timing else points,
            notes = notes,
        )
    }

    /** Built-in ladder convenience: identical to passing [DspDifficulty.spec]. */
    fun deriveBeatFirst(
        master: RhythmChart,
        difficulty: DspDifficulty,
        laneStrategy: LaneStrategy = LaneStrategy.BAND_ORDER,
        maxChord: Int = 1,
        timing: List<RhythmTimingPoint> = master.timing,
        params: RhythmBeatFirstParams = RhythmBeatFirstParams(),
    ): RhythmChart = deriveBeatFirst(master, difficulty.spec, laneStrategy, maxChord, timing, params)

    /** One beat cell: the ranked onsets that snapped onto it, and the primary's drum score. */
    private class BeatCell(
        val timeMs: Int,
        val members: List<RhythmNote>,
        val score: Float,
    )

    /** Strength x band weight: low bands (kick / snare) count more than hi-hat. */
    private fun drumScore(note: RhythmNote): Float {
        val weight = DRUM_BAND_WEIGHTS.getOrElse(note.band) { 1.0f }
        return note.strength * weight
    }

    private fun passesDrumGate(note: RhythmNote, params: RhythmBeatFirstParams): Boolean =
        when (params.drumGate) {
            BeatDrumGate.OFF -> true
            // Unknown lowRatio (legacy masters) falls through to the band gate, same as the PC lab.
            BeatDrumGate.LOW_RATIO ->
                if (note.lowRatio > 0f) note.lowRatio >= params.lowRatioMin else bandGatePasses(note)
            BeatDrumGate.BAND -> bandGatePasses(note)
        }

    /** Unknown bands (old charts, `band < 0`) are not blocked; the rest test decides for them. */
    private fun bandGatePasses(note: RhythmNote): Boolean = note.band < 0 || note.band <= DRUM_BAND_MAX

    /** p90 of the drum scores inside a centred [REST_WINDOW_MS] window, numpy-linear. */
    private fun localP90(times: List<Int>, scores: List<Float>, timeMs: Int): Double {
        val low = times.binarySearch(timeMs - REST_WINDOW_MS.toInt()).let { if (it >= 0) it else -it - 1 }
        val high = times.binarySearch(timeMs + REST_WINDOW_MS.toInt()).let { if (it >= 0) it + 1 else -it - 1 }
        if (high <= low) return 0.0
        return percentile(scores.subList(low, high).map { it.toDouble() }, 0.9)
    }

    /** numpy's default linear-interpolation percentile. */
    private fun percentile(values: List<Double>, fraction: Double): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val position = (sorted.size - 1) * fraction.coerceIn(0.0, 1.0)
        val low = position.toInt()
        val high = minOf(low + 1, sorted.size - 1)
        val weight = position - low
        return sorted[low] * (1.0 - weight) + sorted[high] * weight
    }

    /** Whole-cell removal, weakest first: no centred 1 s window may hold more than [cap] hits. */
    private fun applyBeatDensityCap(cells: List<BeatCell>, cap: Double?): List<BeatCell> {
        if (cap == null || cells.size <= 1) return cells
        val strongestFirst = cells.sortedWith(
            compareByDescending<BeatCell> { it.score }.thenBy { it.timeMs },
        )
        return RhythmDeriveFilters.selectWithinDensity(strongestFirst, cap) { it.timeMs }
            .sortedBy { it.timeMs }
    }

    /**
     * One hit: a primary onset plus the chord notes played with it. A hit spans [startMs]..[endMs]
     * (at most [CHORD_WINDOW_MS]); the gap constraint is measured between hits, not between two
     * primaries, so a chord note can not sneak into the previous hit's min-gap.
     */
    private class OnsetGroup(
        val startMs: Int,
        val endMs: Int,
        /** Primary first (the strongest onset), then the chord extras. */
        val notes: List<RhythmNote>,
        val score: Double,
    )

    private fun groupOnsets(
        notes: List<RhythmNote>,
        laneStrategy: LaneStrategy,
        maxChord: Int,
        timing: List<RhythmTimingPoint>,
    ): List<OnsetGroup> {
        val ordered = notes.sortedWith(compareBy({ it.timeMs }, { it.id }))
        val groups = ArrayList<OnsetGroup>(ordered.size)
        var index = 0
        while (index < ordered.size) {
            val first = ordered[index]
            index++
            // A fixed window from the group's first onset. Clustering "within 70 ms of the
            // previous note" would chain a whole 32nd-note run into one endless chord.
            val candidates = ArrayList<RhythmNote>(maxChord + 1)
            candidates += first
            while (index < ordered.size && ordered[index].timeMs - first.timeMs <= CHORD_WINDOW_MS) {
                candidates += ordered[index]
                index++
            }
            candidates.sortWith(CANDIDATE_ORDER)
            val primary = candidates.first()
            val members = ArrayList<RhythmNote>(maxChord)
            val lanes = HashSet<Int>(maxChord)
            members += primary
            lanes += laneOf(primary, laneStrategy)
            for (candidate in candidates.drop(1)) {
                if (members.size >= maxChord) break
                // Sorted by strength, so the first candidate below the floor ends the loop.
                if (candidate.strength < primary.strength * CHORD_MIN_STRENGTH_RATIO) break
                if (!lanes.add(laneOf(candidate, laneStrategy))) continue
                members += candidate
            }
            groups += OnsetGroup(
                startMs = members.minOf { it.timeMs },
                endMs = members.maxOf { it.timeMs },
                notes = members,
                score = members.sumOf { note ->
                    (BASE_NOTE_SCORE + note.strength.toDouble()) *
                        beatWeight(note.timeMs, timing)
                },
            )
        }
        return groups
    }

    /**
     * Soft accent prior: a note on the beat is up to 25% more valuable than one exactly halfway
     * between beats. It never overrides a clearly stronger onset, it only breaks near-ties, and
     * the BPM it reads never touches a timestamp.
     */
    private fun beatWeight(timeMs: Int, timing: List<RhythmTimingPoint>): Double {
        val point = timing.lastOrNull { it.timeMs <= timeMs } ?: timing.firstOrNull() ?: return 1.0
        if (point.beatMs <= 0.0) return 1.0
        val beats = (timeMs - point.timeMs) / point.beatMs
        val fraction = beats - floor(beats)
        return 1.0 + BEAT_PRIOR_AMPLITUDE * cos(2.0 * PI * fraction)
    }

    private fun selectGroups(
        groups: List<OnsetGroup>,
        profile: DspDeriveProfile,
    ): List<OnsetGroup> {
        if (groups.isEmpty()) return emptyList()
        return enforceDensity(minGapSelection(groups, profile.minGapMs), profile)
    }

    // Place the melody first, then let percussion use the remaining budget on the final chart.
    private fun fillWithPercussion(
        melody: List<OnsetGroup>,
        percussion: List<OnsetGroup>,
        profile: DspDeriveProfile,
    ): List<OnsetGroup> {
        val result = melody.toMutableList()
        val melodySet = melody.toHashSet()
        val perWindow = profile.maxNotesPerSecond.toInt().coerceAtLeast(1)
        val maxNotes = profile.maxNotes ?: Int.MAX_VALUE
        var count = result.sumOf { it.notes.size }
        for (group in percussion.sortedWith(compareByDescending<OnsetGroup> { it.score }.thenBy { it.startMs })) {
            if (group.notes.size > maxNotes - count) continue
            val found = result.binarySearchBy(group.startMs) { it.startMs }
            val index = if (found < 0) -found - 1 else found
            val before = result.getOrNull(index - 1)
            val after = result.getOrNull(index)
            if (before != null && group.startMs - before.endMs < profile.minGapMs) continue
            if (after != null && after.startMs - group.endMs < profile.minGapMs) continue

            // Only accepted hits within a second of the new group can share its window.
            var first = index
            while (first > 0 && result[first - 1].endMs > group.startMs - NPS_WINDOW_MS) first--
            val nearby = arrayListOf(group)
            for (i in first until result.size) {
                if (result[i].startMs >= group.endMs + NPS_WINDOW_MS) break
                nearby += result[i]
            }
            if (exceedsDensity(nearby, perWindow) ||
                exceedsDensity(nearby.filterNot { it in melodySet }, profile.percSlots)
            ) continue
            result.add(index, group)
            count += group.notes.size
        }
        return result
    }

    private fun exceedsDensity(groups: List<OnsetGroup>, budget: Int): Boolean {
        val times = groups.flatMap { group -> group.notes.map { it.timeMs } }.sorted()
        return (budget until times.size).any { times[it] - times[it - budget] < NPS_WINDOW_MS }
    }

    /**
     * Weighted interval scheduling: the highest-scoring subset whose hits are separated by at
     * least [minGapMs], measured end-to-start. Equal scores prefer more notes, then the later
     * candidate (the `include` branch wins the tie).
     */
    private fun minGapSelection(groups: List<OnsetGroup>, minGapMs: Double): List<OnsetGroup> {
        val n = groups.size
        val bestScore = DoubleArray(n + 1)
        val bestCount = IntArray(n + 1)
        val take = BooleanArray(n + 1)
        val previous = IntArray(n + 1)
        for (i in 1..n) {
            val group = groups[i - 1]
            val eligible = eligibleBefore(groups, group.startMs - minGapMs, i - 1)
            val includeScore = group.score + bestScore[eligible]
            val includeCount = group.notes.size + bestCount[eligible]
            val skipScore = bestScore[i - 1]
            val skipCount = bestCount[i - 1]
            val include = if (abs(includeScore - skipScore) <= SCORE_EPSILON) {
                includeCount >= skipCount
            } else {
                includeScore > skipScore
            }
            if (include) {
                bestScore[i] = includeScore
                bestCount[i] = includeCount
                take[i] = true
                previous[i] = eligible
            } else {
                bestScore[i] = skipScore
                bestCount[i] = skipCount
                previous[i] = i - 1
            }
        }
        val selected = ArrayList<OnsetGroup>(n)
        var i = n
        while (i > 0) {
            if (take[i]) {
                selected += groups[i - 1]
                i = previous[i]
            } else {
                i -= 1
            }
        }
        selected.reverse()
        return selected
    }

    /**
     * Number of leading hits ending at or before [limit], capped at [upperBound].
     * The input is ordered by hit end time.
     */
    private fun eligibleBefore(groups: List<OnsetGroup>, limit: Double, upperBound: Int): Int {
        var low = 0
        var high = upperBound
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (groups[mid - 1].endMs <= limit) low = mid else high = mid - 1
        }
        return low
    }

    /**
     * Apply the two density caps in chronological order. A hit is admitted only if every one of
     * its notes fits the 1 s window; a rejected hit never displaces one that is already in the
     * chart. [DspDeriveProfile.maxNotes] is the only step that removes hits, so neither cap
     * (nor minGap) can be broken after the fact.
     *
     * Admission instead of "remove the weakest in the window" is what keeps the delivered
     * density close to the cap: on the 20 s fixture, weak-first removal left EASY at 21 notes
     * (the 1 s window kept eating notes it had already accepted) where admission keeps 29,
     * essentially the exact-search optimum (~30) under the same cap.
     */
    private fun enforceDensity(
        groups: List<OnsetGroup>,
        profile: DspDeriveProfile,
    ): List<OnsetGroup> {
        if (groups.isEmpty()) return groups
        val kept = BooleanArray(groups.size) { true }
        // Fractional caps round down: 2.5 NPS means at most 2 notes in any 1 s window.
        val perWindow = profile.maxNotesPerSecond.toInt().coerceAtLeast(1)

        class TimedNote(val timeMs: Int)
        val window = ArrayList<TimedNote>()
        var head = 0

        for (groupIndex in groups.indices) {
            val times = groups[groupIndex].notes.map { it.timeMs }.sorted()
            var fits = true
            for (timeMs in times) {
                // Expiry only moves forward, so a rejected hit can leave the window ahead of
                // the next candidate without losing a note that candidate would still count.
                while (head < window.size && window[head].timeMs <= timeMs - NPS_WINDOW_MS) {
                    head++
                }
                val accepted = window.size - head
                val pending = times.count { it > timeMs - NPS_WINDOW_MS && it <= timeMs }
                if (accepted + pending > perWindow) {
                    fits = false
                    break
                }
            }
            if (!fits) {
                kept[groupIndex] = false
                continue
            }
            for (timeMs in times) window += TimedNote(timeMs)
        }

        val maxNotes = profile.maxNotes
        if (maxNotes != null) {
            var total = groups.indices.filter { kept[it] }.sumOf { groups[it].notes.size }
            if (total > maxNotes) {
                val weakestFirst = groups.indices
                    .filter { kept[it] }
                    .sortedWith(compareBy({ groups[it].score }, { groups[it].startMs }))
                for (groupIndex in weakestFirst) {
                    if (total <= maxNotes) break
                    kept[groupIndex] = false
                    total -= groups[groupIndex].notes.size
                }
            }
        }

        return groups.indices.filter { kept[it] }.map { groups[it] }
    }

    private fun emitNotes(groups: List<OnsetGroup>, laneStrategy: LaneStrategy): List<RhythmNote> {
        val emitted = ArrayList<RhythmNote>(groups.sumOf { it.notes.size })
        var lastLane = -1
        for (group in groups) {
            val primary = group.notes.first()
            val primaryLane = avoidRepeatedLane(
                laneOf(primary, laneStrategy),
                lastLane,
                primary.band,
            )
            lastLane = primaryLane
            val used = HashSet<Int>(group.notes.size)
            used += primaryLane
            val lanes = ArrayList<Pair<RhythmNote, Int>>(group.notes.size)
            lanes += primary to primaryLane
            for (index in 1 until group.notes.size) {
                val note = group.notes[index]
                val lane = laneOf(note, laneStrategy)
                if (!used.add(lane)) continue
                lanes += note to lane
            }
            // Canonical order: time, then lane. Chord notes may be up to 70 ms apart.
            lanes.sortWith(compareBy({ it.first.timeMs }, { it.second }))
            for ((note, lane) in lanes) {
                emitted += RhythmNote(
                    id = emitted.size,
                    timeMs = note.timeMs,
                    lane = lane,
                    strength = note.strength,
                    band = note.band,
                )
            }
        }
        return emitted
    }

    /**
     * Re-lane from the stored frequency band when available, which lets one master feed several
     * lane strategies. Charts without band data (osu imports, charts stored before the ladder)
     * keep whatever lane they already had.
     */
    private fun laneOf(note: RhythmNote, strategy: LaneStrategy): Int =
        if (note.band >= 0) strategy.laneFor(note.band) else note.lane

    private val CANDIDATE_ORDER =
        compareByDescending<RhythmNote> { it.strength }.thenBy { it.id }

    /** BEAT_FIRST ranks a cell's onsets by drum score; ties break like [CANDIDATE_ORDER]. */
    private val DRUM_CANDIDATE_ORDER =
        compareByDescending<RhythmNote> { drumScore(it) }
            .thenByDescending { it.strength }
            .thenBy { it.id }

    /** BEAT_FIRST band weights: low bands (kick / snare) count most, hi-hat least. */
    private val DRUM_BAND_WEIGHTS =
        floatArrayOf(1.25f, 1.25f, 1.25f, 1.25f, 1.0f, 1.0f, 1.0f, 0.75f)

    /** [BeatDrumGate.BAND] keeps bands 0..3 (kick / snare / toms / bass). */
    private const val DRUM_BAND_MAX = 3

    /** Half-window of the BEAT_FIRST rest test's local p90 statistic. */
    private const val REST_WINDOW_MS = 4000.0

    /** Window length behind [DspDeriveProfile.maxNotesPerSecond]. */
    private const val NPS_WINDOW_MS = 1000

    /** Onset bands 2..5 (108 Hz..2.4 kHz): vocals, bass lines and leads. */
    private val MELODY_BANDS = 2..5

    /** Keeps the score strictly positive even for a zero-strength onset. */
    private const val BASE_NOTE_SCORE = 0.05

    /** ±25% around 1.0: the beat only decides between onsets whose strengths are close. */
    private const val BEAT_PRIOR_AMPLITUDE = 0.25

    private const val SCORE_EPSILON = 1e-9

    /** 120 BPM, only used when a chart somehow carries no timing point. */
    private const val DEFAULT_BEAT_MS = 500.0
}
