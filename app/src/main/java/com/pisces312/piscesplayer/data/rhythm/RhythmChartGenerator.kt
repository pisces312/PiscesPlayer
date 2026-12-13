/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work, adapted in 2026 from the author's local RhythmChartLab prototype
 * (docs/rhythm-dsp-chart-generation-plan.md §4, docs/rhythm-chart-ladder-plan.md §4.1).
 */
package com.pisces312.piscesplayer.data.rhythm

import io.github.pisces312.rhythm.DspDifficulty
import io.github.pisces312.rhythm.LaneStrategy
import io.github.pisces312.rhythm.RhythmChart
import io.github.pisces312.rhythm.RhythmChartDeriver
import io.github.pisces312.rhythm.RhythmNote
import io.github.pisces312.rhythm.RhythmRmsThreshold
import io.github.pisces312.rhythm.RhythmTimingPoint
import io.github.pisces312.rhythm.RhythmTimingVariant
import io.github.pisces312.rhythm.RhythmTimingVariantKey
import io.github.pisces312.rhythm.avoidRepeatedLane
import java.util.Arrays
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.expm1
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Raised when the audio cannot produce a playable chart. Message is user-facing. */
class RhythmGenerationException(message: String) : Exception(message)

/** Percentiles the master stores absolute loudness cutoffs for; the derive sheet offers exactly these. */
internal val RMS_PERCENTILES = listOf(25, 40)

/**
 * Result of the expensive half of the pipeline: every difficulty-independent stage, the tempo and
 * both beat grids a master stores.
 *
 * Every detected onset is kept. Loudness and density filtering now happen at derivation time, so
 * the analysis also carries what those filters need: the local RMS at each onset and the absolute
 * full-envelope cutoffs for the offered percentiles.
 */
internal class DspAnalysis(
    val onsetTimesMs: DoubleArray,
    val onsetStrength: FloatArray,
    /** Dominant frequency band per onset, 0..7. */
    val onsetBands: IntArray,
    /** Local RMS at each onset, same index as [onsetTimesMs]. */
    val onsetRms: FloatArray,
    /**
     * Low-band (0..3) share of the linear band energy at each onset frame, same index as
     * [onsetTimesMs]; the BEAT_FIRST drum gate evidence ([RhythmNote.lowRatio]).
     */
    val onsetLowRatio: FloatArray,
    /** Tracked beat grid: the anchors every derived grid snaps to. Never empty. */
    val timing: List<RhythmTimingPoint>,
    /** 0.4.3-pisces.1 single-point grid, stored alongside the tracked one. */
    val classicTiming: List<RhythmTimingPoint>,
    /** Absolute loudness cutoffs for [RMS_PERCENTILES], measured on the full-song envelope. */
    val rmsThresholds: List<RhythmRmsThreshold>,
    val beatMs: Double,
    val durationMs: Int,
    val detectedBpm: Double,
    val usedBpm: Double,
    val octaveCorrection: Double,
    val peakCount: Int,
    private val startedAtMs: Long,
) {
    fun diagnostics(noteCount: Int): DspDiagnostics = DspDiagnostics(
        detectedBpm = detectedBpm,
        usedBpm = usedBpm,
        octaveCorrection = octaveCorrection,
        timingPoints = timing.size,
        onsetCount = peakCount,
        noteCount = noteCount,
        analysisMs = System.currentTimeMillis() - startedAtMs,
    )
}

/**
 * Local DSP chart generator: one mono PCM buffer in, one 4-lane `RhythmChart` out.
 *
 * Pure Kotlin on purpose — no Android types, no third-party DSP library — so the whole
 * pipeline is JVM-testable and stays comparable with the reference Python implementation
 * (`RhythmChartLab/rhythm-lab/fourier/fourier_chartgen.py`).
 *
 * The work is split in two halves because only the last two stages depend on the difficulty:
 * [analyze] runs STFT, band whitening, spectral flux, peak picking and tempo estimation once;
 * [renderMaster] and [render] turn that analysis into notes. That split is what lets one
 * per-song master chart feed every difficulty via [RhythmChartDeriver] without decoding audio
 * again.
 *
 * The default path deliberately applies **no** loudness or NPS constraint: measurements on
 * the reference song showed grid quantization alone reaches F1 93.0 against a modern chart's
 * normal difficulty, while every extra filter reduces it.
 */
internal object RhythmChartGenerator {

    const val LANE_COUNT = LaneStrategy.LANE_COUNT

    private const val N_FFT = 2048
    private const val HOP = 512
    private const val N_BANDS = 8

    private const val PEAK_LOCAL_MS = 50.0
    private const val PEAK_CONTEXT_MS = 200.0
    private const val PEAK_MAD_K = 1.5f

    private const val BPM_MIN = 60.0
    private const val BPM_MAX = 200.0
    private const val BPM_PRIOR = 130.0
    private const val BPM_PRIOR_SIGMA = 0.9

    /** Margin a non-1.0 octave must win by before it is trusted. */
    private const val OCTAVE_MIN_GAIN = 0.08

    private const val RMS_WINDOW_MS = 40.0

    // --- stages 1-7: difficulty independent -------------------------------------------------

    fun analyze(
        pcmMono: FloatArray,
        sampleRate: Int,
        durationMs: Int,
        params: RhythmAnalysisParams = RhythmAnalysisParams(),
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): DspAnalysis {
        val startedAt = System.currentTimeMillis()
        require(sampleRate > 0) { "sampleRate must be positive" }
        val totalMs = if (durationMs > 0) durationMs else pcmMono.size * 1000 / sampleRate

        // --- 1-3. STFT -> 8 log band energies -> whitening -> half-wave flux ---
        val novelty = RhythmNovelty.compute(
            pcmMono = pcmMono,
            sampleRate = sampleRate,
            bandCount = N_BANDS,
            keepBands = true,
            onProgress = { onProgress(0.80f + 0.05f * it) },
            isCancelled = isCancelled,
        )
        val frameCount = novelty.frameCount
        val fps = novelty.fps
        val hopMs = novelty.hopMs
        val band = novelty.bands
        val novn = novelty.values

        // --- 4. peak picking: local max + median/MAD threshold ---

        val localRadius = max(1, (PEAK_LOCAL_MS / hopMs).toInt())
        val contextRadius = max(1, (PEAK_CONTEXT_MS / hopMs).toInt())
        val context = FloatArray(2 * contextRadius + 1)
        val deviations = FloatArray(2 * contextRadius + 1)
        val onsetFrames = IntArray(frameCount)
        val onsetStrength = FloatArray(frameCount)
        var onsetCount = 0

        for (frame in 0 until frameCount) {
            if (isCancelled()) throw CancellationException("Chart generation cancelled")
            val localLow = max(0, frame - localRadius)
            val localHigh = min(frameCount - 1, frame + localRadius)
            var localMax = Float.NEGATIVE_INFINITY
            for (index in localLow..localHigh) {
                if (novn[index] > localMax) localMax = novn[index]
            }
            if (novn[frame] < localMax - 1e-12f) continue

            val contextLow = max(0, frame - contextRadius)
            val contextHigh = min(frameCount - 1, frame + contextRadius)
            val size = contextHigh - contextLow + 1
            novn.copyInto(context, 0, contextLow, contextHigh + 1)
            Arrays.sort(context, 0, size)
            val median = medianOfSorted(context, size)
            for (index in 0 until size) {
                deviations[index] = abs(novn[contextLow + index] - median)
            }
            Arrays.sort(deviations, 0, size)
            val mad = medianOfSorted(deviations, size) + 1e-6f
            if (novn[frame] > median + PEAK_MAD_K * mad) {
                onsetFrames[onsetCount] = frame
                onsetStrength[onsetCount] = novn[frame]
                onsetCount++
            }
        }
        onProgress(0.90f)

        if (onsetCount == 0) {
            throw RhythmGenerationException(
                "No rhythm events detected in this song; try another track or set the BPM manually",
            )
        }

        // Dominant band per onset, resolved once here so the render stage can drop the band
        // matrix. Identical to reading band[frame * N_BANDS + i] at render time.
        val onsetBands = IntArray(onsetCount)
        for (index in 0 until onsetCount) {
            val frame = onsetFrames[index]
            var dominantBand = 0
            var bandPeak = Float.NEGATIVE_INFINITY
            for (candidate in 0 until N_BANDS) {
                val value = band[frame * N_BANDS + candidate]
                if (value > bandPeak) {
                    bandPeak = value
                    dominantBand = candidate
                }
            }
            onsetBands[index] = dominantBand
        }

        // Low-band energy share per onset: expm1 of the raw log band energies recovers the
        // linear magnitude peaks, and the gate reads their share in bands 0..3. Identical to
        // the PC lab's `onset_low_ratio` (pps_core.analyze).
        val onsetLowRatio = FloatArray(onsetCount)
        for (index in 0 until onsetCount) {
            val base = onsetFrames[index] * N_BANDS
            var low = 0.0
            var total = 0.0
            for (candidate in 0 until N_BANDS) {
                val linear = expm1(novelty.rawBands[base + candidate].toDouble())
                total += linear
                if (candidate < 4) low += linear
            }
            onsetLowRatio[index] = if (total > 0.0) (low / total).toFloat() else 0f
        }

        // --- 5. tempo: autocorrelation + octave arbitration ---
        val detectedBpm = estimateBpm(novn, fps, frameCount)
        val octaveCorrection: Double
        val usedBpm: Double
        if (params.bpmOverride != null && params.bpmOverride > 0.0) {
            usedBpm = params.bpmOverride
            octaveCorrection = 1.0
        } else {
            if (!detectedBpm.isFinite() || detectedBpm <= 0.0) {
                throw RhythmGenerationException("Unable to detect the tempo; set the BPM manually")
            }
            octaveCorrection = chooseOctave(novn, frameCount, detectedBpm, fps)
            // The autocorrelation peak is broad: its parabolic fit is only good to ~0.3%, and
            // 0.3% slips a whole beat over ~100s, so the grid drifts in and out of sync with
            // the music ("sometimes right, sometimes fast"). The beat-frequency phase
            // integrates over the whole song, so refine the period against it.
            usedBpm = refineTempo(novn, frameCount, fps, detectedBpm * octaveCorrection)
        }
        onProgress(0.93f)

        val beatMs = 60_000.0 / usedBpm

        // --- 6. beat grid: both variants are produced so the master can offer either ---
        // The classic grid is cheap (comb-fold phase); the tracked grid is the expensive half.
        val classicTiming = listOf(
            classicTimingPoint(
                novn = novn,
                fps = fps,
                frameCount = frameCount,
                usedBpm = usedBpm,
                hopMs = hopMs,
                onsetFrames = onsetFrames,
                onsetStrength = onsetStrength,
                onsetCount = onsetCount,
                sampleRate = sampleRate,
                extraOffsetMs = params.extraOffsetMs,
            ),
        )
        // The peak list is the phase evidence for the grid's beat-vs-offbeat arbitration.
        val evidenceTimesMs = DoubleArray(onsetCount) { frameToMs(onsetFrames[it], sampleRate) }
        val trackedTiming = RhythmBeatTracker.estimateTiming(
            pcmMono = pcmMono,
            sampleRate = sampleRate,
            chartBpm = usedBpm,
            durationMs = totalMs,
            extraOffsetMs = params.extraOffsetMs,
            onsetTimesMs = evidenceTimesMs,
            onsetStrengths = onsetStrength.copyOf(onsetCount),
            onProgress = { onProgress(0.93f + 0.03f * it) },
            isCancelled = isCancelled,
        ).timing
        val timing = if (params.bpmOverride != null && params.bpmOverride > 0.0) {
            listOf(RhythmTimingPoint(trackedTiming.first().timeMs, beatMs))
        } else {
            trackedTiming
        }
        if (isCancelled()) throw CancellationException("Chart generation cancelled")

        // --- 7. loudness evidence for derivation ---
        // The master keeps every onset; loudness / density filtering moved to derivation
        // (`RhythmDeriveFilters`). The stored cutoffs still come from the full-song envelope,
        // not from the onset set, so a derived filter reproduces a generation-time one exactly.
        val (rmsTimes, rmsValues) = rmsEnvelope(pcmMono, sampleRate, RMS_WINDOW_MS)
        val onsetRms = FloatArray(onsetCount) { index ->
            interpolate(
                time = frameToMs(onsetFrames[index], sampleRate),
                times = rmsTimes,
                values = rmsValues,
            ).toFloat()
        }
        val rmsThresholds = RMS_PERCENTILES.map { cutoff ->
            RhythmRmsThreshold(cutoff, percentile(rmsValues, cutoff / 100.0).toFloat())
        }
        onProgress(0.97f)

        return DspAnalysis(
            onsetTimesMs = evidenceTimesMs,
            onsetStrength = onsetStrength.copyOf(onsetCount),
            onsetBands = onsetBands.copyOf(onsetCount),
            onsetRms = onsetRms,
            onsetLowRatio = onsetLowRatio.copyOf(onsetCount),
            timing = timing,
            classicTiming = classicTiming,
            rmsThresholds = rmsThresholds,
            beatMs = beatMs,
            durationMs = totalMs,
            detectedBpm = detectedBpm,
            usedBpm = usedBpm,
            octaveCorrection = octaveCorrection,
            peakCount = onsetCount,
            startedAtMs = startedAt,
        )
    }

    // --- stage 8-9: the only difficulty-dependent half --------------------------------------

    /** Every detected onset as its own note: the densest chart this audio can produce. */
    fun renderMaster(
        analysis: DspAnalysis,
        laneStrategy: LaneStrategy = LaneStrategy.BAND_ORDER,
    ): RhythmChart {
        val notes = ArrayList<RhythmNote>(analysis.onsetTimesMs.size)
        var lastLane = -1
        for (index in analysis.onsetTimesMs.indices) {
            val timeMs = Math.round(analysis.onsetTimesMs[index]).toInt()
            if (timeMs < 0 || timeMs > analysis.durationMs) continue
            val band = analysis.onsetBands[index]
            val lane = avoidRepeatedLane(laneStrategy.laneFor(band), lastLane, band)
            notes += RhythmNote(
                id = notes.size,
                timeMs = timeMs,
                lane = lane,
                strength = analysis.onsetStrength[index],
                band = band,
                rms = analysis.onsetRms[index],
                lowRatio = analysis.onsetLowRatio[index],
            )
            lastLane = lane
        }
        if (notes.isEmpty()) {
            throw RhythmGenerationException(
                "No playable notes were produced; try another song or set the BPM manually",
            )
        }
        return RhythmChart(
            source = RhythmChart.SOURCE_DSP,
            difficultyName = "DSP Raw",
            timing = analysis.timing,
            timingVariants = listOf(
                RhythmTimingVariant(RhythmTimingVariantKey.TRACKED, analysis.timing),
                RhythmTimingVariant(RhythmTimingVariantKey.CLASSIC, analysis.classicTiming),
            ),
            rmsThresholds = analysis.rmsThresholds,
            notes = notes,
            durationMs = analysis.durationMs,
        )
    }

    /**
     * Grid-snapped difficulty: one note per cell, keep the strongest candidate.
     *
     * [maxChord] lets a cell carry up to that many notes in distinct lanes. The detector runs on
     * one summed onset function, so instruments that hit together become a single peak; the
     * second and third note come from the other onsets sharing the cell. Must stay identical to
     * [RhythmChartDeriver.derive] — the golden test asserts both paths agree note for note.
     */
    fun render(
        analysis: DspAnalysis,
        difficulty: DspDifficulty,
        laneStrategy: LaneStrategy = LaneStrategy.BAND_ORDER,
        maxChord: Int = 1,
    ): RhythmChart {
        val chord = maxChord.coerceIn(1, RhythmChartDeriver.MAX_CHORD_NOTES)
        val cellOnsets = HashMap<Int, MutableList<Int>>(analysis.onsetTimesMs.size * 2)

        for (index in analysis.onsetTimesMs.indices) {
            // Round to whole milliseconds before snapping. The master chart stores integer
            // times, and a difficulty derived from it must land in the same cells; without
            // this, an onset within 0.5 ms of a cell boundary can flip cells between the two
            // paths and change which note wins.
            val onsetMs = Math.round(analysis.onsetTimesMs[index]).toInt()
            // Drop out-of-range onsets *before* grouping, exactly like the master does.
            // Filtering after "strongest wins a cell" would let a note past the end of the
            // song win a cell that a valid note also occupies, and then discard the whole cell.
            if (onsetMs < 0 || onsetMs > analysis.durationMs) continue
            val cell = RhythmChartDeriver.snapTime(onsetMs, analysis.timing, difficulty.gridDiv)
            cellOnsets.getOrPut(cell) { ArrayList(2) } += index
        }

        // Same quiet-cell rule as RhythmChartDeriver.derive (the two paths must stay in lock
        // step): a cell whose best onset sits far below the song's own level — a fade-out tail
        // or a drumless outro — stays empty instead of filling the slot.
        val cellRms = cellOnsets.values
            .map { list ->
                val primary = list.sortedWith(
                    compareByDescending<Int> { analysis.onsetStrength[it] }.thenBy { it }
                ).first()
                analysis.onsetRms[primary]
            }
            .filter { it > 0f }
            .sorted()
        val quietRmsGate =
            cellRms.getOrNull(cellRms.size / 2)?.toDouble()?.times(RhythmChartDeriver.QUIET_CELL_RMS_FRACTION)

        val notes = ArrayList<RhythmNote>(cellOnsets.size)
        var lastLane = -1
        for (timeMs in cellOnsets.keys.sorted()) {
            if (timeMs < 0 || timeMs > analysis.durationMs) continue

            // Strongest first, ties to the earlier onset — same order the deriver uses.
            val candidates = cellOnsets.getValue(timeMs).sortedWith(
                compareByDescending<Int> { analysis.onsetStrength[it] }.thenBy { it }
            )
            val primary = candidates.first()
            if (quietRmsGate != null &&
                analysis.onsetRms[primary] > 0f &&
                analysis.onsetRms[primary] < quietRmsGate
            ) {
                continue
            }
            val primaryBand = analysis.onsetBands[primary]
            var lane = avoidRepeatedLane(
                laneStrategy.laneFor(primaryBand),
                lastLane,
                primaryBand,
            )

            val previous = notes.lastOrNull()
            if (previous != null && previous.timeMs == timeMs && previous.lane == lane) {
                lane = (lane + 1) % LANE_COUNT
            }
            notes += RhythmNote(
                id = notes.size,
                timeMs = timeMs,
                lane = lane,
                strength = analysis.onsetStrength[primary],
                band = primaryBand,
            )
            lastLane = lane

            if (chord == 1 || candidates.size == 1) continue
            val used = HashSet<Int>(chord)
            used += lane
            val extras = ArrayList<Int>(chord - 1)
            for (index in 1 until candidates.size) {
                if (extras.size >= chord - 1) break
                val candidate = candidates[index]
                if (analysis.onsetStrength[candidate] <
                    analysis.onsetStrength[primary] * RhythmChartDeriver.CHORD_MIN_STRENGTH_RATIO
                ) {
                    break
                }
                // Same window the deriver uses; see RhythmChartDeriver.CHORD_WINDOW_MS.
                val gap = abs(
                    Math.round(analysis.onsetTimesMs[candidate]) -
                        Math.round(analysis.onsetTimesMs[primary])
                )
                if (gap > RhythmChartDeriver.CHORD_WINDOW_MS) continue
                if (!used.add(laneStrategy.laneFor(analysis.onsetBands[candidate]))) continue
                extras += candidate
            }
            extras.sortBy { laneStrategy.laneFor(analysis.onsetBands[it]) }
            for (extra in extras) {
                notes += RhythmNote(
                    id = notes.size,
                    timeMs = timeMs,
                    lane = laneStrategy.laneFor(analysis.onsetBands[extra]),
                    strength = analysis.onsetStrength[extra],
                    band = analysis.onsetBands[extra],
                )
            }
        }

        if (notes.isEmpty()) {
            throw RhythmGenerationException(
                "No playable notes were produced; try another song or set the BPM manually",
            )
        }

        return RhythmChart(
            source = RhythmChart.SOURCE_DSP,
            difficultyName = "DSP ${difficulty.label}",
            timing = analysis.timing,
            notes = notes,
            durationMs = analysis.durationMs,
        )
    }

    /** Single-difficulty convenience entry point; equivalent to analyze + render. */
    fun generate(
        pcmMono: FloatArray,
        sampleRate: Int,
        durationMs: Int,
        params: RhythmChartGenParams = RhythmChartGenParams(),
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): GeneratedChart {
        val analysis = analyze(pcmMono, sampleRate, durationMs, params.analysis, onProgress, isCancelled)
        val chart = render(analysis, params.difficulty, params.laneStrategy)
        onProgress(1f)
        return GeneratedChart(chart = chart, diagnostics = analysis.diagnostics(chart.noteCount()))
    }

    // --- helpers ---------------------------------------------------------------------------

    private fun frameToMs(frame: Int, sampleRate: Int): Double =
        (frame.toDouble() * HOP + N_FFT - HOP / 2.0) * 1000.0 / sampleRate

    /**
     * FROZEN REPLICA of the 0.4.3-pisces.1 single-point timing (commit 8250c1bb): comb-fold
     * phase + median offset of the strongest onsets. Do not "improve" or share with the live
     * tracker — the stored `classic` variant keeps master export hashes and old-chart
     * compatibility stable. Derivation never selects it (RhythmChartLab docs/experiments/
     * 2026-11-20 hand-tap baselines + half-beat verdict).
     */
    private fun classicTimingPoint(
        novn: FloatArray,
        fps: Double,
        frameCount: Int,
        usedBpm: Double,
        hopMs: Double,
        onsetFrames: IntArray,
        onsetStrength: FloatArray,
        onsetCount: Int,
        sampleRate: Int,
        extraOffsetMs: Int,
    ): RhythmTimingPoint {
        val beatMs = 60_000.0 / usedBpm
        val periodFrames = fps * 60.0 / usedBpm
        val phasePeriod = max(1, Math.round(periodFrames).toInt())
        val comb = DoubleArray(phasePeriod)
        for (frame in 0 until frameCount) {
            comb[frame % phasePeriod] += novn[frame].toDouble()
        }
        var phaseFrame = 0
        for (index in 1 until phasePeriod) {
            if (comb[index] > comb[phaseFrame]) phaseFrame = index
        }
        val strongest = (0 until onsetCount).sortedByDescending { onsetStrength[it] }
        val offsetSamples = max(1, onsetCount / 10)
        val offsets = DoubleArray(offsetSamples)
        for (index in 0 until offsetSamples) {
            val time = frameToMs(onsetFrames[strongest[index]], sampleRate)
            val shifted = time - phaseFrame * hopMs
            offsets[index] = ((shifted % beatMs) + beatMs) % beatMs
        }
        offsets.sort()
        val beatOffsetMs = median(offsets) + extraOffsetMs
        return RhythmTimingPoint(Math.round(beatOffsetMs).toInt(), beatMs)
    }

    /**
     * Autocorrelation over a narrow lag window, then a harmonic search that uses longer
     * lags for better frequency resolution. Returns NaN when the novelty curve is flat.
     */
    private fun estimateBpm(novn: FloatArray, fps: Double, frameCount: Int): Double {
        var mean = 0.0
        for (value in novn) mean += value
        mean /= frameCount
        val centered = DoubleArray(frameCount) { novn[it] - mean }
        var energy = 0.0
        for (value in centered) energy += value * value
        if (energy <= 0.0) return Double.NaN

        val lagMin = max(1, (fps * 60.0 / BPM_MAX).toInt())
        val lagMax = (fps * 60.0 / BPM_MIN).toInt()
        val acLimit = min(frameCount - 2, lagMax * 4 + 2)
        if (acLimit <= lagMin) return Double.NaN

        val ac = DoubleArray(acLimit + 1)
        for (lag in max(1, lagMin - 1)..acLimit) {
            var sum = 0.0
            val limit = frameCount - lag
            var index = 0
            while (index < limit) {
                sum += centered[index] * centered[index + lag]
                index++
            }
            ac[lag] = sum / energy
        }

        var bestLag = lagMin
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in lagMin..min(lagMax, acLimit)) {
            val ratio = log2((fps * 60.0) / lag / BPM_PRIOR) / BPM_PRIOR_SIGMA
            val prior = exp(-0.5 * ratio * ratio)
            val score = ac[lag] * prior
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }

        var best = bestLag
        var bestValue = Double.NEGATIVE_INFINITY
        for (multiple in 1..4) {
            val center = bestLag * multiple
            if (center + 1 >= frameCount || center + 1 > acLimit) break
            val from = max(1, center - 2)
            val to = min(acLimit, center + 2)
            var localBest = from
            var localValue = Double.NEGATIVE_INFINITY
            for (index in from..to) {
                if (ac[index] > localValue) {
                    localValue = ac[index]
                    localBest = index
                }
            }
            if (ac[localBest] > bestValue) {
                best = localBest
                bestValue = ac[localBest]
            }
        }

        val safeBest = best.coerceIn(1, acLimit - 1)
        val y0 = ac[safeBest - 1]
        val y1 = ac[safeBest]
        val y2 = ac[safeBest + 1]
        val denominator = y0 - 2 * y1 + y2
        val delta = if (abs(denominator) > 1e-12) 0.5 * (y0 - y2) / denominator else 0.0
        val multiple = max(1, Math.round(safeBest.toDouble() / bestLag).toInt())
        val periodFrames = (safeBest + delta) / multiple
        if (periodFrames <= 0.0) return Double.NaN
        return 60.0 * fps / periodFrames
    }

    /**
     * Phase-coherence refinement of the autocorrelation period.
     *
     * [estimateBpm]'s peak is a few frames wide, so its parabolic fit lands within ~0.3% of the
     * true period. That is small per beat but not per song: 0.3% is a whole beat of slip every
     * ~100 s, so the chart drifts in and out of sync with the music instead of staying locked.
     * The magnitude of the whole-song complex demodulation at the beat frequency has a much
     * sharper maximum (width ~1/T, a fraction of a BPM over a multi-minute song), so scanning
     * ±1% around the coarse estimate and interpolating the peak pins the period far tighter.
     */
    private fun refineTempo(
        novn: FloatArray,
        frameCount: Int,
        fps: Double,
        coarseBpm: Double,
    ): Double {
        if (!coarseBpm.isFinite() || coarseBpm <= 0.0 || frameCount < 16) return coarseBpm
        val window = DoubleArray(frameCount) { index ->
            val hann = 0.5 - 0.5 * cos(2.0 * PI * index / (frameCount - 1))
            hann * novn[index]
        }
        val searchFraction = 0.01
        val halfSteps = 40
        val stepBpm = coarseBpm * searchFraction / halfSteps
        var bestBpm = coarseBpm
        var bestMagnitude = Double.NEGATIVE_INFINITY
        for (index in -halfSteps..halfSteps) {
            val bpm = coarseBpm * (1.0 + searchFraction * index / halfSteps)
            val magnitude = demodulateMagnitude(window, fps, bpm)
            if (magnitude > bestMagnitude) {
                bestMagnitude = magnitude
                bestBpm = bpm
            }
        }
        val y0 = demodulateMagnitude(window, fps, bestBpm - stepBpm)
        val y1 = demodulateMagnitude(window, fps, bestBpm)
        val y2 = demodulateMagnitude(window, fps, bestBpm + stepBpm)
        val denominator = y0 - 2 * y1 + y2
        if (abs(denominator) < 1e-12) return bestBpm
        val delta = (0.5 * (y0 - y2) / denominator).coerceIn(-1.0, 1.0)
        return bestBpm + delta * stepBpm
    }

    /** |Σ weighted[frame] · exp(-i·ω·frame/fps)| for a candidate beat frequency. */
    private fun demodulateMagnitude(weighted: DoubleArray, fps: Double, bpm: Double): Double {
        val omega = 2.0 * PI * (bpm / 60.0) / fps
        val cosStep = cos(omega)
        val sinStep = sin(omega)
        var cosValue = 1.0
        var sinValue = 0.0
        var re = 0.0
        var im = 0.0
        for (index in weighted.indices) {
            val value = weighted[index]
            re += value * cosValue
            im -= value * sinValue
            val nextCos = cosValue * cosStep - sinValue * sinStep
            sinValue = cosValue * sinStep + sinValue * cosStep
            cosValue = nextCos
        }
        return re * re + im * im
    }

    /**
     * The reference song's raw estimate lands on 2.008x the real tempo; an uncorrected
     * octave error doubles every difficulty and drifts 57 s by the end of the track.
     *
     * Each candidate is scored by the **mean** novelty on its best beat phase. Summing
     * would reward denser grids, while the mean drops for a double-time grid because half
     * of its beats land on empty off-beats.
     */
    private fun chooseOctave(novn: FloatArray, frameCount: Int, bpm: Double, fps: Double): Double {
        val candidates = doubleArrayOf(0.5, 1.0, 2.0)
        var bestGain = 1.0
        var bestScore = Double.NEGATIVE_INFINITY
        var runnerUp = Double.NEGATIVE_INFINITY

        for (gain in candidates) {
            val candidate = bpm * gain
            if (candidate < BPM_MIN || candidate > BPM_MAX) continue
            val score = meanBeatStrength(novn, frameCount, candidate, fps)
            if (score > bestScore) {
                runnerUp = bestScore
                bestScore = score
                bestGain = gain
            } else if (score > runnerUp) {
                runnerUp = score
            }
        }

        if (bestGain == 1.0 || runnerUp <= 0.0) return 1.0
        val margin = (bestScore - runnerUp) / runnerUp
        return if (margin >= OCTAVE_MIN_GAIN) bestGain else 1.0
    }

    private fun meanBeatStrength(
        novn: FloatArray,
        frameCount: Int,
        bpm: Double,
        fps: Double,
    ): Double {
        val period = max(1, Math.round(fps * 60.0 / bpm).toInt())
        if (period <= 1 || period > frameCount) return 0.0
        var best = 0.0
        for (phase in 0 until period) {
            var sum = 0.0
            var count = 0
            var index = phase
            while (index < frameCount) {
                sum += novn[index]
                count++
                index += period
            }
            if (count > 0) {
                val average = sum / count
                if (average > best) best = average
            }
        }
        return best
    }

    private fun rmsEnvelope(
        pcm: FloatArray,
        sampleRate: Int,
        windowMs: Double,
    ): Pair<DoubleArray, DoubleArray> {
        val window = max(1, (sampleRate * windowMs / 1000.0).toInt())
        val count = pcm.size / window
        if (count <= 0) return Pair(DoubleArray(0), DoubleArray(0))
        val times = DoubleArray(count)
        val values = DoubleArray(count)
        for (index in 0 until count) {
            var sum = 0.0
            val start = index * window
            for (offset in 0 until window) {
                val sample = pcm[start + offset].toDouble()
                sum += sample * sample
            }
            times[index] = (start + window / 2.0) * 1000.0 / sampleRate
            values[index] = sqrt(sum / window)
        }
        return Pair(times, values)
    }

    private fun interpolate(time: Double, times: DoubleArray, values: DoubleArray): Double {
        if (times.isEmpty()) return 0.0
        if (time <= times.first()) return values.first()
        if (time >= times.last()) return values.last()
        var low = 0
        var high = times.size - 1
        while (high - low > 1) {
            val middle = (low + high) ushr 1
            if (times[middle] <= time) low = middle else high = middle
        }
        val span = times[high] - times[low]
        if (span <= 0.0) return values[low]
        val fraction = (time - times[low]) / span
        return values[low] + (values[high] - values[low]) * fraction
    }

    /** numpy's default linear interpolation, kept identical so fixtures stay comparable. */
    private fun percentile(values: DoubleArray, fraction: Double): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.copyOf()
        Arrays.sort(sorted)
        val position = (sorted.size - 1) * fraction.coerceIn(0.0, 1.0)
        val low = position.toInt()
        val high = min(low + 1, sorted.size - 1)
        val weight = position - low
        return sorted[low] * (1.0 - weight) + sorted[high] * weight
    }

    private fun medianOfSorted(sorted: FloatArray, size: Int): Float =
        if (size % 2 == 1) {
            sorted[size / 2]
        } else {
            (sorted[size / 2 - 1] + sorted[size / 2]) * 0.5f
        }

    private fun median(sorted: DoubleArray): Double =
        if (sorted.size % 2 == 1) {
            sorted[sorted.size / 2]
        } else {
            (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) * 0.5
        }
}
