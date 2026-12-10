package com.pisces312.piscesplayer.data.chords

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.math.roundToInt
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class ChordEightBarsBenchmarkTest {
    @Test
    fun `eight bars compare the original and Spleeter against the desktop root candidates`() {
        val inputDirectory = System.getenv("PISCES_CHORD_BENCHMARK")
        assumeTrue(!inputDirectory.isNullOrBlank(), "Set PISCES_CHORD_BENCHMARK to the local audio2score out folder")
        val root = File(requireNotNull(inputDirectory))
        val review = File(root, "benchmarks/yingzhefeng-8bar")
        val stem = File(root, "piscesplayer-game-android-2026-12-03/spleeter-windows/full-song/accompaniment.wav")
        val fullOriginalFile = File(System.getenv("PISCES_CHORD_BENCHMARK_MIX") ?: "../build/rhythm-lab/baseline.wav")
        val bars = File(review, "bars.csv").readLines().drop(1).map { it.split(',') }
        val originMs = bars.first()[3].toLong()
        val lengthMs = bars.last()[2].toLong()
        val original = readBenchmarkWav(File(review, "mix.wav"), 0L, lengthMs)
        val accompaniment = readBenchmarkWav(stem, originMs, lengthMs)
        val boundaries = bars.flatMap { row ->
            val start = row[1].toLong()
            val end = row[2].toLong()
            (0L..7).map { beat -> start + ((end - start) * beat + 4) / 8 }
        } + lengthMs

        val fullOriginal = readBenchmarkWav(fullOriginalFile)
        val fullAccompaniment = readBenchmarkWav(stem)
        assertThat(fullOriginal.durationMs).isEqualTo(172_875L)
        assertThat(fullAccompaniment.durationMs).isEqualTo(fullOriginal.durationMs)
        val automaticGrid = estimateChordBeats(fullOriginal)
        assertThat(automaticGrid.size).isGreaterThan(100)

        val candidates = listOf(
            Triple("original", ChordAnalyzer.analyze(original.samples, original.rate, boundaries), originMs),
            Triple("with-accompaniment", ChordAnalyzer.analyze(original.samples, original.rate, boundaries, accompaniment), originMs),
            Triple("whole-track-automatic-grid",
                ChordAnalyzer.analyze(fullOriginal.samples, fullOriginal.rate, automaticGrid, fullAccompaniment), 0L),
        )
        // Prior desktop CQT baseline: D-flat, F, A-flat, E-flat, repeated.
        val expectedRoots = listOf(1, 5, 8, 3, 1, 5, 8, 3)
        for ((name, result, timeOffset) in candidates) {
            assertThat(result.durationMs).isEqualTo(if (timeOffset == 0L) fullOriginal.durationMs else lengthMs)
            assertThat(result.indexAt(result.durationMs)).isEqualTo(-1)
            val midpointChords = bars.map {
                val midpoint = (it[3].toLong() + it[4].toLong()) / 2 - timeOffset
                result.segments[result.indexAt(midpoint)].symbol
            }
            val match = midpointChords.map { it.root }.zip(expectedRoots).count { (actual, expected) -> actual == expected }
            println("$name: $match/8 desktop roots; ${midpointChords.joinToString(" ") { it.displayName }}")
            val from = result.indexAt(originMs - timeOffset)
            val through = result.indexAt(originMs + lengthMs - 1 - timeOffset)
            println(result.segments.subList(from, through + 1).joinToString(" ") {
                "${timeOffset + it.startMs}:${it.symbol.displayName}${if (it.uncertain) "?" else ""}"
            })
            assertThat(match).isAtLeast(6)
        }
        assertThat(candidates[0].second.fromAccompaniment).isFalse()
        assertThat(candidates[1].second.fromAccompaniment).isTrue()
        assertThat(candidates[2].second.fromAccompaniment).isTrue()
    }

    private fun readBenchmarkWav(file: File, originMs: Long = 0L, durationMs: Long? = null): ChordAudio =
        AudioSystem.getAudioInputStream(file).use { stream ->
            val format = stream.format
            val rate = format.sampleRate.roundToInt()
            check(format.channels in 1..2 && rate == 44_100 && !format.isBigEndian)
            val offsetBytes = originMs * rate / 1_000 * format.frameSize
            if (offsetBytes > 0) check(stream.skip(offsetBytes) == offsetBytes)
            val frames = durationMs?.let { (it * rate / 1_000).toInt() } ?: stream.frameLength.toInt()
            val bytes = stream.readNBytes(frames * format.frameSize)
            check(bytes.size == frames * format.frameSize)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val floatPcm = format.encoding == AudioFormat.Encoding.PCM_FLOAT && format.sampleSizeInBits == 32
            check(floatPcm || (format.encoding == AudioFormat.Encoding.PCM_SIGNED && format.sampleSizeInBits == 16))
            val factor = chordDownsamplingFactor(rate, frames.toLong(), maxSamples = 6_000_000)
            val samples = FloatArray((frames + factor - 1) / factor) { index ->
                val count = minOf(factor, frames - index * factor) * format.channels
                var sum = 0f
                repeat(count) { sum += if (floatPcm) buffer.float else buffer.short / 32_768f }
                sum / count
            }
            ChordAudio(samples, rate / factor)
        }
}
