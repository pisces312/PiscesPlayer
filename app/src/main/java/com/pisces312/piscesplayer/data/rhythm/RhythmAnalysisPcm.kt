package com.pisces312.piscesplayer.data.rhythm

import io.github.pisces312.inference.pcm.RhythmPcmFile
import io.github.pisces312.rhythm.RhythmAnalysisParams
import io.github.pisces312.rhythm.RhythmBeatGrid
import io.github.pisces312.rhythm.RhythmChartGenerator
import io.github.pisces312.rhythm.RhythmGenerationException
import java.io.DataInputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal class RhythmAnalysisPcm(val pcm: RhythmPcmFile, private val digest: String) {
    val durationMs = (pcm.frames * 1000.0 / pcm.sampleRate).roundToInt()
    val timingReduction = (1..(pcm.sampleRate / 8_000).coerceAtLeast(1)).firstOrNull { factor ->
        pcm.sampleRate % factor == 0 && pcm.frames <= MAX_TIMING_FRAMES * factor
    } ?: 1

    fun cacheKey(params: RhythmAnalysisParams) = RhythmBeatGridKey(
        digest, pcm.sampleRate, pcm.channels, timingReduction, params,
    )

    suspend fun computeBeatGrid(params: RhythmAnalysisParams): RhythmBeatGrid =
        try {
            computeBeatGrid(params, timingReduction)
        } catch (error: RhythmGenerationException) {
            if (timingReduction == 1) throw error
            computeBeatGrid(params, reduction = 1)
        }

    private suspend fun computeBeatGrid(params: RhythmAnalysisParams, reduction: Int): RhythmBeatGrid {
        val mono = withContext(Dispatchers.IO) { mono(reduction) { ensureActive() } }
        return withContext(Dispatchers.Default) {
            RhythmChartGenerator.analyzeBeatGrid(mono, pcm.sampleRate / reduction, durationMs, params,
                isCancelled = { !isActive })
        }
    }

    fun mono(reduction: Int = 1, checkCancellation: () -> Unit): FloatArray {
        val frames = pcm.frames
        val samples = FloatArray(((frames + reduction - 1) / reduction).toInt())
        val bytesPerFrame = pcm.channels * 2
        // Match the rhythm decoder, which keeps the first two channels of surround audio.
        val timingChannels = minOf(pcm.channels, 2)
        val buffer = ByteArray(bytesPerFrame * reduction * 1024)
        val divisor = timingChannels * 32_768f
        val scale = 1f / (divisor * reduction)
        DataInputStream(pcm.file.inputStream().buffered()).use { input ->
            var written = 0
            var remaining = frames
            while (remaining > 0L) {
                checkCancellation()
                val readFrames = minOf(remaining, (buffer.size / bytesPerFrame).toLong()).toInt()
                input.readFully(buffer, 0, readFrames * bytesPerFrame)
                for (start in 0 until readFrames step reduction) {
                    val count = minOf(reduction, readFrames - start)
                    var sum = 0
                    for (frame in start until start + count) {
                        val offset = frame * bytesPerFrame
                        for (byte in offset until offset + timingChannels * 2 step 2) {
                            sum += ((buffer[byte].toInt() and 0xff) or (buffer[byte + 1].toInt() shl 8)).toShort()
                        }
                    }
                    samples[written++] = if (count == reduction) sum * scale else sum / (divisor * count)
                }
                remaining -= readFrames
            }
        }
        return samples
    }

    private companion object {
        const val MAX_TIMING_FRAMES = 16_000_000L
    }
}
