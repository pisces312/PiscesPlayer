package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.chords.ChordAnalyzer
import com.pisces312.piscesplayer.data.chords.ChordAudio
import com.pisces312.piscesplayer.data.rhythm.DspAnalysis
import com.pisces312.piscesplayer.data.rhythm.RhythmChartGenerator
import com.pisces312.piscesplayer.data.rhythm.RhythmGenerationException
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal data class OriginalBeatGrid(val beatsMs: List<Long>, val downbeatIndex: Int, val beatsPerBar: Int)

private const val MAX_WINDOW_SAMPLES = 5_500_000L
private const val CONTEXT_SECONDS = 10
private const val BEAT_ANALYSIS_RATE = 22_050

/**
 * Converts the existing rhythm tracker's fitted beat anchors to quarter notes. Harmonic changes and
 * attacks help choose the musical-beat phase and the bar phase, with 4/4 as the meter prior.
 */
internal fun detectOriginalBeats(
    pcm: RhythmPcmFile,
    durationMs: Long,
    checkCancellation: () -> Unit = {},
): OriginalBeatGrid {
    val frameCount = pcm.frames
    require(frameCount > 0 && durationMs > 0)
    val factor = maxOf(1, (pcm.sampleRate.toDouble() / BEAT_ANALYSIS_RATE).roundToInt())
    val rate = (pcm.sampleRate.toDouble() / factor).roundToInt()
    val budget = minOf(MAX_WINDOW_SAMPLES, Runtime.getRuntime().maxMemory() / 32)
    val context = rate.toLong() * CONTEXT_SECONDS
    val totalSamples = (frameCount + factor - 1) / factor
    val coreSamples = if (totalSamples <= budget) totalSamples else (budget - 2 * context).coerceAtLeast(context)
    val beats = mutableListOf<Long>()
    val accents = mutableListOf<Double>()
    RandomAccessFile(pcm.file, "r").use { input ->
        var coreStart = 0L
        while (coreStart < totalSamples) {
            checkCancellation()
            val coreEnd = minOf(coreStart + coreSamples, totalSamples)
            val windowStart = (coreStart - context).coerceAtLeast(0)
            val windowEnd = minOf(coreEnd + context, totalSamples)
            val samples = readBeatSamples(input, pcm, frameCount, factor, windowStart, windowEnd, checkCancellation)
            val origin = (windowStart * factor * 1_000.0 / pcm.sampleRate).roundToLong()
            val from = (coreStart * factor * 1_000.0 / pcm.sampleRate).roundToLong()
            val through = minOf(durationMs, (coreEnd * factor * 1_000.0 / pcm.sampleRate).roundToLong())
            val local = estimateQuarterBeats(samples, rate, beats.lastOrNull()?.minus(origin), checkCancellation)
            val previousPeriod = if (beats.size >= 2) beats.last() - beats[beats.lastIndex - 1] else 0L
            for (beat in local) {
                val absolute = origin + beat.timeMs
                if (absolute !in from until through) continue
                if (beats.isNotEmpty() && absolute - beats.last() < previousPeriod * 0.48) continue
                beats += absolute
                accents += beat.accent
            }
            coreStart = coreEnd
        }
    }
    if (beats.isEmpty()) beats += 0
    if (beats.size == 1) beats += beats.first() + 500
    val meter = inferMeter(accents)
    return OriginalBeatGrid(beats, meter.first, meter.second)
}

private data class BeatAccent(val timeMs: Long, val accent: Double)

private fun estimateQuarterBeats(
    samples: FloatArray, rate: Int, anchorMs: Long?, checkCancellation: () -> Unit,
): List<BeatAccent> {
    val durationMs = (samples.size * 1_000.0 / rate).roundToInt()
    val analysis = try {
        if (durationMs < 2_000 || rate < 8_000) null else RhythmChartGenerator.analyze(
            samples, rate, durationMs, isCancelled = { checkCancellation(); false },
        )
    } catch (_: RhythmGenerationException) {
        null
    }

    if (analysis == null) return (0L until durationMs step 500L).map { BeatAccent(it, 0.0) }
    val timing = analysis.timing
    val first = timing.first()
    val subdivisions = mutableListOf<Long>()
    var time = first.timeMs.toDouble()
    if (time >= 0) time -= first.beatMs * (time / first.beatMs).toLong()
    timing.forEachIndexed { index, point ->
        val next = timing.getOrNull(index + 1)
        val spanEnd = next?.timeMs?.toDouble() ?: durationMs.toDouble()
        val origin = if (index == 0) time else point.timeMs.toDouble()
        val count = ((spanEnd - origin) / point.beatMs).roundToInt().coerceAtLeast(1)
        val period = if (next == null) point.beatMs else (spanEnd - origin) / count
        var value = origin
        while (value < spanEnd - 10 && period >= 60) {
            checkCancellation()
            if (value >= 0) subdivisions += value.roundToLong()
            value += period
        }
    }
    if (subdivisions.isEmpty()) return listOf(BeatAccent(0, 0.0))

    val halfPeriod = timing.map { it.beatMs }.sorted().let { it[it.size / 2] }
    val useEverySubdivision = halfPeriod >= 455.0
    val quarterPeriod = if (useEverySubdivision) halfPeriod else halfPeriod * 2
    val harmonic = ChordAnalyzer.beatHarmonicChanges(
        ChordAudio(samples, rate), subdivisions, (quarterPeriod * 0.19).roundToLong(), checkCancellation,
    )
    val windowMs = (quarterPeriod * 0.13).coerceIn(38.0, 95.0)
    val onsets = subdivisions.map { onsetAccent(analysis, it, windowMs) }
    val scale = onsets.sorted().let { it[(it.lastIndex * 0.85).toInt()] }.coerceAtLeast(0.01)
    val accents = subdivisions.indices.map { i -> harmonic[i] + 0.30 * (onsets[i] / scale).coerceAtMost(2.0) }
    val phase = if (useEverySubdivision) 0 else chooseQuarterPhase(subdivisions, accents, anchorMs, quarterPeriod)
    val step = if (useEverySubdivision) 1 else 2
    return (phase until subdivisions.size step step).map { BeatAccent(subdivisions[it], accents[it]) }
}

internal fun chooseQuarterPhase(
    subdivisions: List<Long>, accents: List<Double>, anchorMs: Long?, quarterPeriod: Double,
): Int {
    if (anchorMs != null && anchorMs in subdivisions.first()..subdivisions.last()) {
        val nearest = subdivisions.indices.minBy { abs(subdivisions[it] - anchorMs) }
        if (abs(subdivisions[nearest] - anchorMs) <= quarterPeriod * 0.18) return nearest % 2
    }
    return if (phaseMean(accents, 1, 2) > phaseMean(accents, 0, 2)) 1 else 0
}

private fun onsetAccent(analysis: DspAnalysis, timeMs: Long, window: Double): Double {
    val times = analysis.onsetTimesMs
    val search = times.binarySearch(timeMs - window)
    var index = if (search >= 0) search else -search - 1
    var strength = 0.0
    while (index < times.size && times[index] < timeMs + window) {
        val proximity = 1.0 - abs(times[index] - timeMs) / window
        val lowEnd = 0.5 + 0.5 * analysis.onsetLowRatio[index]
        strength = maxOf(strength, proximity * lowEnd * analysis.onsetStrength[index])
        index++
    }
    return strength
}

internal fun inferMeter(accents: List<Double>): Pair<Int, Int> {
    if (accents.size < 12) return 0 to 4
    val mean = accents.average()
    val four = (0 until 4).maxBy { phaseMean(accents, it, 4) }
    val three = (0 until 3).maxBy { phaseMean(accents, it, 3) }
    val dupleAccent = phaseMean(accents, four, 4) - mean
    val tripleAccent = phaseMean(accents, three, 3) - mean
    return if (tripleAccent > dupleAccent * 1.35 && tripleAccent > 0.05) three to 3 else four to 4
}

private fun phaseMean(values: List<Double>, phase: Int, period: Int): Double {
    var sum = 0.0
    var count = 0
    for (index in phase until values.size step period) {
        sum += values[index]
        count++
    }
    return if (count == 0) 0.0 else sum / count
}

private fun readBeatSamples(
    input: RandomAccessFile,
    pcm: RhythmPcmFile,
    frameCount: Long,
    factor: Int,
    firstGroup: Long,
    lastGroup: Long,
    checkCancellation: () -> Unit,
): FloatArray {
    val firstFrame = firstGroup * factor
    val lastFrame = minOf(lastGroup * factor, frameCount)
    val frameBytes = pcm.channels * 2
    input.seek(firstFrame * frameBytes)
    val result = FloatArray((lastGroup - firstGroup).toInt())
    val groupsPerRead = maxOf(1, 32_768 / (factor * frameBytes))
    val buffer = ByteBuffer.allocate(groupsPerRead * factor * frameBytes).order(ByteOrder.LITTLE_ENDIAN)
    var left = lastFrame - firstFrame
    for (start in result.indices step groupsPerRead) {
        checkCancellation()
        val count = minOf(groupsPerRead, result.size - start)
        val frames = minOf(left, count.toLong() * factor).toInt()
        input.readFully(buffer.array(), 0, frames * frameBytes)
        buffer.rewind()
        var available = frames
        repeat(count) { index ->
            val groupFrames = minOf(factor, available)
            var sum = 0f
            val samples = groupFrames * pcm.channels
            repeat(samples) { sum += buffer.short }
            result[start + index] = sum / (samples * 32768f)
            available -= groupFrames
        }
        left -= frames
    }
    return result
}
