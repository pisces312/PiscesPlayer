package com.pisces312.piscesplayer.data.chords

import io.github.pisces312.rhythm.RealFft
import io.github.pisces312.music.score.ChordKey
import io.github.pisces312.music.score.ChordQuality
import io.github.pisces312.music.score.ChordSymbol
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

internal data class ChordAudio(val samples: FloatArray, val rate: Int) {
    init {
        require(samples.isNotEmpty() && rate >= 8_000)
    }

    val durationMs: Long get() = (samples.size * 1_000.0 / rate).roundToLong().coerceAtLeast(1)
}

internal object ChordAnalyzer {
    private const val NO_CHORD = 24
    private const val FREE_INTERVAL_MS = 125L
    private val triads = (0..11).flatMap { root ->
        listOf(ChordSymbol(root), ChordSymbol(root, ChordQuality.MINOR))
    }

    fun analyze(
        samples: FloatArray,
        sampleRate: Int,
        beatBoundariesMs: List<Long> = emptyList(),
        accompaniment: ChordAudio? = null,
        checkCancellation: () -> Unit = {},
        changeRate: ChordChangeRate = ChordChangeRate.STANDARD,
        useHpcp: Boolean = false,
    ): ChordTimeline {
        val audio = ChordAudio(samples, sampleRate)
        val duration = audio.durationMs
        val ends = if (beatBoundariesMs.any { it in 1 until duration }) {
            (listOf(0L) + beatBoundariesMs.filter { it in 1 until duration } + duration).distinct().sorted()
        } else {
            (0L until duration step FREE_INTERVAL_MS).toList() + duration
        }
        val original = Spectrum(audio, useHpcp, checkCancellation)
        val backing = accompaniment?.takeIf { kotlin.math.abs(it.durationMs - duration) <= 100L }
            ?.let { Spectrum(it, useHpcp, checkCancellation) }
        val evidence = Array(ends.lastIndex) { index ->
            checkCancellation()
            val start = ends[index]
            val end = ends[index + 1]
            val mix = original.estimate(start, end, checkCancellation)
            backing?.estimate(start, end, checkCancellation)?.plus(mix, 0.18f) ?: mix
        }
        val scores = Array(evidence.size) { index -> score(evidence[index]) }
        val sequence = decode(scores, ends, changeRate.cost, checkCancellation)
        val segments = mutableListOf<ChordSegment>()
        var first = 0
        while (first < sequence.size) {
            checkCancellation()
            val state = sequence[first]
            var end = first + 1
            while (end < sequence.size && sequence[end] == state) end++
            val profile = Evidence()
            var margin = 0f
            for (index in first until end) {
                profile.add(evidence[index], (ends[index + 1] - ends[index]).toFloat())
                val alternatives = scores[index]
                val secondScore = alternatives.indices.filter { it != state }.maxOf { alternatives[it] }
                margin += alternatives[state] - secondScore
            }
            val symbol = if (state == NO_CHORD) ChordSymbol.NoChord else refine(triads[state], profile.normalized())
            segments += ChordSegment(
                startMs = ends[first],
                symbol = symbol,
                uncertain = state != NO_CHORD && margin / (end - first) < 0.09f,
            )
            first = end
        }
        return ChordTimeline(duration, segments, estimateKey(segments, duration), backing != null)
    }

    internal fun beatHarmonicChanges(
        audio: ChordAudio,
        timesMs: List<Long>,
        radiusMs: Long,
        checkCancellation: () -> Unit,
    ): DoubleArray {
        val spectrum = Spectrum(audio)
        return DoubleArray(timesMs.size) { index ->
            checkCancellation()
            val time = timesMs[index]
            if (time <= radiusMs || time + radiusMs >= audio.durationMs) {
                0.0
            } else {
                val before = spectrum.estimate(time - radiusMs, time, checkCancellation)
                val after = spectrum.estimate(time, time + radiusMs, checkCancellation)
                before.chroma.indices.sumOf { pitch ->
                    0.3 * kotlin.math.abs(before.chroma[pitch] - after.chroma[pitch]) +
                        0.2 * kotlin.math.abs(before.bass[pitch] - after.bass[pitch])
                }
            }
        }
    }
    private fun score(evidence: Evidence): FloatArray {
        val (chroma, bass) = evidence
        if (chroma.sum() < 0.01f) return FloatArray(NO_CHORD + 1) { if (it == NO_CHORD) 0.9f else 0f }
        return FloatArray(NO_CHORD + 1) { state ->
            if (state == NO_CHORD) {
                0.26f
            } else {
                val chord = triads[state]
                val root = chord.root
                val third = (root + chord.quality.intervals[1]) % 12
                val fifth = (root + 7) % 12
                val support = chroma[root] + chroma[third] + chroma[fifth]
                support - 0.25f * (1f - support) + 0.32f * chroma[third] +
                    0.25f * minOf(chroma[root], chroma[third]) +
                    0.23f * bass[root] + 0.06f * maxOf(bass[third], bass[fifth])
            }
        }
    }

    private fun decode(
        scores: Array<FloatArray>,
        edges: List<Long>,
        changeCost: Float,
        checkCancellation: () -> Unit,
    ): IntArray {
        val previous = FloatArray(NO_CHORD + 1)
        val back = Array(scores.size) { IntArray(NO_CHORD + 1) }
        for (index in scores.indices) {
            checkCancellation()
            val scale = ((edges[index + 1] - edges[index]) / FREE_INTERVAL_MS.toFloat()).coerceIn(0.5f, 3f)
            val current = FloatArray(previous.size) { state ->
                var last = state
                var best = previous[state]
                for (other in previous.indices) {
                    if (other == state) continue
                    val cost = if (state != NO_CHORD && other != NO_CHORD && state / 2 == other / 2) {
                        changeCost + 0.16f
                    } else {
                        changeCost
                    }
                    val candidate = previous[other] - cost
                    if (candidate > best) {
                        best = candidate
                        last = other
                    }
                }
                back[index][state] = last
                best + scores[index][state] * scale
            }
            val maximum = current.max()
            for (state in current.indices) previous[state] = current[state] - maximum
        }
        val result = IntArray(scores.size)
        var state = previous.indices.maxBy { previous[it] }
        for (index in result.indices.reversed()) {
            result[index] = state
            state = back[index][state]
        }
        return result
    }

    private fun refine(triad: ChordSymbol, evidence: Evidence): ChordSymbol {
        val root = triad.root
        val (chroma, low) = evidence
        val third = chroma[(root + triad.quality.intervals[1]) % 12]
        val minorSeventh = chroma[(root + 10) % 12]
        val majorSeventh = chroma[(root + 11) % 12]
        val minimum = maxOf(0.11f, third * 0.68f)
        val quality = when {
            triad.quality == ChordQuality.MAJOR && majorSeventh > maxOf(minimum, minorSeventh * 1.4f) ->
                ChordQuality.MAJOR_SEVENTH
            minorSeventh > maxOf(minimum, majorSeventh * 1.4f) ->
                if (triad.quality == ChordQuality.MINOR) ChordQuality.MINOR_SEVENTH else ChordQuality.DOMINANT_SEVENTH
            else -> triad.quality
        }
        val lowPitch = low.indices.maxBy { low[it] }
        val bassNote = lowPitch.takeIf {
            it != root && low[it] >= 0.54f && low[it] > low[root] * 2.0f &&
                (it - root).mod(12) in quality.intervals
        }
        return ChordSymbol(root, quality, bassNote)
    }

    internal fun estimateKey(segments: List<ChordSegment>, duration: Long): ChordKey? {
        val chords = segments.filter { !it.uncertain && it.symbol != ChordSymbol.NoChord }
        if (chords.map { it.symbol.root }.distinct().size < 3) return null
        val profile = FloatArray(12)
        segments.forEachIndexed { index, segment ->
            if (segment.uncertain || segment.symbol == ChordSymbol.NoChord) return@forEachIndexed
            val length = (segments.getOrNull(index + 1)?.startMs ?: duration) - segment.startMs
            segment.symbol.quality.intervals.forEach { interval ->
                profile[(segment.symbol.root + interval) % 12] += length.toFloat() * if (interval == 0) 1.45f else 1f
            }
        }
        val major = floatArrayOf(6.35f, 2.23f, 3.48f, 2.33f, 4.38f, 4.09f, 2.52f, 5.19f, 2.39f, 3.66f, 2.29f, 2.88f)
        val minor = floatArrayOf(6.33f, 2.68f, 3.52f, 5.38f, 2.60f, 3.53f, 2.54f, 4.75f, 3.98f, 2.69f, 3.34f, 3.17f)
        val candidates = (0..11).flatMap { tonic ->
            listOf(ChordKey(tonic, false) to major, ChordKey(tonic, true) to minor)
        }.map { (key, weights) ->
            val numerator = weights.indices.sumOf { (weights[it] * profile[(key.tonic + it) % 12]).toDouble() }
            key to numerator / sqrt(weights.sumOf { (it * it).toDouble() })
        }.sortedByDescending { it.second }
        return candidates[0].first.takeIf { candidates[0].second > candidates[1].second * 1.025 }
    }

    private data class Evidence(val chroma: FloatArray = FloatArray(12), val bass: FloatArray = FloatArray(12)) {
        fun add(other: Evidence, weight: Float = 1f) {
            for (i in chroma.indices) {
                chroma[i] += other.chroma[i] * weight
                bass[i] += other.bass[i] * weight
            }
        }

        fun plus(other: Evidence, weight: Float): Evidence {
            if (chroma.all { it == 0f }) return other
            add(other, weight)
            return normalized()
        }

        fun normalized(): Evidence {
            normalize(chroma)
            normalize(bass)
            return this
        }

        private fun normalize(values: FloatArray) {
            val sum = values.sum()
            if (sum > 0f) for (index in values.indices) values[index] /= sum
        }
    }

    private class Spectrum(
        private val audio: ChordAudio,
        private val useHpcp: Boolean = false,
        checkCancellation: () -> Unit = {},
    ) {
        private val size = Integer.highestOneBit((audio.rate * 0.32).roundToInt() - 1) * 2
        private val fft = RealFft(size)
        private val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
        private val input = FloatArray(size)
        private val magnitudes = FloatArray(size / 2 + 1)
        private val pitches = FloatArray(96)
        private val lowestBin = maxOf(2, (37.0 * size / audio.rate).roundToInt())
        private val highestBin = minOf(magnitudes.lastIndex - 3, (2_200.0 * size / audio.rate).roundToInt())

        private var tuningReal = 0.0
        private var tuningImag = 0.0
        private var tuningWeight = 0.0
        private var collectingTuning = false
        private val tuning = if (useHpcp) estimateTuning(checkCancellation) else 0.0

        private fun estimateTuning(checkCancellation: () -> Unit): Double {
            collectingTuning = true
            val count = (audio.durationMs / 750).toInt().coerceIn(1, 192)
            repeat(count) { index ->
                checkCancellation()
                chromaAt(((index + 0.5) * audio.samples.size / count).roundToInt())
            }
            collectingTuning = false
            return if (kotlin.math.hypot(tuningReal, tuningImag) >= tuningWeight * 0.15) {
                kotlin.math.atan2(tuningImag, tuningReal) / (2 * PI)
            } else 0.0
        }

        fun estimate(startMs: Long, endMs: Long, checkCancellation: () -> Unit): Evidence {
            val out = Evidence()
            val intervalMs = if (useHpcp) 105 else 52
            val count = ((endMs - startMs) / intervalMs).toInt().coerceAtLeast(1)
            repeat(count) { frame ->
                checkCancellation()
                val timeMs = startMs + (endMs - startMs) * (frame + 0.5) / count
                out.add(chromaAt((timeMs * audio.rate / 1_000).roundToInt()))
            }
            return out.normalized()
        }

        private fun chromaAt(center: Int): Evidence {
            val start = center - size / 2
            val from = maxOf(0, start)
            val to = minOf(audio.samples.size, start + size)
            val out = Evidence()
            val rmsWindow = audio.rate / 40
            val rmsStart = maxOf(0, center - rmsWindow)
            val rmsEnd = minOf(audio.samples.size, center + rmsWindow)
            var power = 0.0
            for (i in rmsStart until rmsEnd) power += audio.samples[i] * audio.samples[i]
            if (rmsEnd <= rmsStart || power / (rmsEnd - rmsStart) < 0.00000225) return out

            input.fill(0f, 0, from - start)
            audio.samples.copyInto(input, from - start, from, to)
            input.fill(0f, to - start)
            fft.magnitude(input, 0, window, magnitudes)
            pitches.fill(0f)
            for (bin in lowestBin..highestBin) {
                val peak = magnitudes[bin]
                if (peak <= magnitudes[bin - 1] || peak < magnitudes[bin + 1] || peak < size * 0.00007f) continue
                val left = ln(magnitudes[bin - 1].coerceAtLeast(1e-9f))
                val right = ln(magnitudes[bin + 1].coerceAtLeast(1e-9f))
                val curve = left + right - 2 * ln(peak)
                val fraction = if (curve < 0f) (0.5f * (left - right) / curve).coerceIn(-0.5f, 0.5f) else 0f
                val frequency = (bin + fraction) * audio.rate / size
                val pitch = 69 + 12 * log2(frequency / 440)
                val midi = pitch.roundToInt()
                if (midi !in 26 until pitches.size) continue
                val prominence = peak - (magnitudes[bin - 2] + magnitudes[bin + 2]) * 0.5f
                if (prominence > peak * 0.30f) {
                    val weight = sqrt(prominence)
                    if (useHpcp) {
                        addTunedPeak(pitch, midi, frequency, weight)
                    } else {
                        val proximity = 1f - 0.65f * kotlin.math.abs(pitch - midi)
                        pitches[midi] = maxOf(pitches[midi], weight * proximity)
                    }
                }
            }
            if (collectingTuning) return out
            // Downweight upper partials of a strong lower note, while retaining upper voices.
            for (midi in 26 until pitches.size) {
                val value = pitches[midi]
                if (value == 0f) continue
                val harmonic = maxOf(pitches.getOrElse(midi - 12) { 0f } * 0.27f,
                    pitches.getOrElse(midi - 19) { 0f } * 0.62f, pitches.getOrElse(midi - 28) { 0f } * 0.48f)
                val chroma = (value - harmonic).coerceAtLeast(0f)
                val pc = midi % 12
                out.chroma[pc] = maxOf(out.chroma[pc], chroma * if (midi < 45) 0.78f else 1f)
                if (midi < 53) out.bass[pc] = maxOf(out.bass[pc], chroma * (69 - midi) / 36f)
            }
            return out.normalized()
        }

        private fun addTunedPeak(pitch: Float, midi: Int, frequency: Float, weight: Float) {
            if (collectingTuning) {
                if (frequency in 100f..1800f) {
                    val phase = 2 * PI * (pitch - midi)
                    tuningReal += weight * cos(phase)
                    tuningImag += weight * kotlin.math.sin(phase)
                    tuningWeight += weight
                }
                return
            }
            val tuned = pitch - tuning
            val nearest = tuned.roundToInt()
            for (note in maxOf(26, nearest - 1)..minOf(pitches.lastIndex, nearest + 1)) {
                val distance = kotlin.math.abs(tuned - note)
                if (distance < 0.75) {
                    val kernel = cos(PI * distance / 1.5).toFloat()
                    pitches[note] = maxOf(pitches[note], weight * kernel * kernel)
                }
            }
        }
    }
}
