package com.pisces312.piscesplayer.data.chords

import android.content.Context
import android.net.Uri
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmChartGenerator
import com.pisces312.piscesplayer.data.rhythm.RhythmGenerationException
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import com.pisces312.piscesplayer.data.stems.StemSeparation
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class SongChords(val source: ChordSource, val timeline: ChordTimeline)

internal class ChordAudioTooLong : IOException("Audio exceeds the chord analysis buffer budget")

@Singleton
internal class ChordRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val separation: StemSeparation,
) {
    private val store = ChordStore(File(context.noBackupFilesDir, "chord-progressions"))
    private val operation = Mutex()
    private val sampleBudget = minOf(6_000_000L, Runtime.getRuntime().maxMemory() / (10 * Float.SIZE_BYTES))

    suspend fun load(song: Song): SongChords = withContext(Dispatchers.IO) {
        operation.withLock {
            val original = runCatching { separation.source(song) }.getOrNull()
            val source = ChordSource(song.contentUriString, original?.size ?: -1L, original?.modified ?: song.dateModified)
            val cached = store.load(source)
            if (cached != null && (cached.fromAccompaniment || cached.segments.any { it.edited })) {
                return@withLock SongChords(source, cached)
            }
            val backingFile = separation.observe(song).first().result?.accompaniment
            if (cached != null && backingFile == null) return@withLock SongChords(source, cached)
            val job = currentCoroutineContext()
            val checkCancellation = { job.ensureActive() }
            if (song.duration > 0 && song.duration / 1_000 > sampleBudget / 8_000) throw ChordAudioTooLong()
            val mix = decode(Uri.parse(song.contentUriString), song.mimeType, checkCancellation)
            val accompaniment = backingFile?.let {
                try {
                    decode(Uri.fromFile(it), "audio/wav", checkCancellation)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
            if (cached != null && accompaniment == null) return@withLock SongChords(source, cached)
            val beats = withContext(Dispatchers.Default) { estimateChordBeats(mix, checkCancellation) }
            val result = withContext(Dispatchers.Default) {
                ChordAnalyzer.analyze(mix.samples, mix.rate, beats, accompaniment, checkCancellation)
            }
            checkCancellation()
            store.save(source, result)
            SongChords(source, result)
        }
    }

    suspend fun saveCorrection(songChords: SongChords, index: Int, startMs: Long, symbol: ChordSymbol): SongChords =
        withContext(Dispatchers.IO + NonCancellable) {
            operation.withLock {
                val latest = store.load(songChords.source) ?: songChords.timeline
                val segment = songChords.timeline.segments[index]
                check(latest.segments.getOrNull(index) == segment)
                val edited = latest.correct(index, startMs, symbol)
                store.save(songChords.source, edited)
                songChords.copy(timeline = edited)
            }
        }

    private fun decode(uri: Uri, mimeType: String?, checkCancellation: () -> Unit): ChordAudio {
        val file = File.createTempFile("chord-audio-", ".pcm", context.cacheDir)
        try {
            val pcm = RhythmPcmDecoder.decodeToFile(context, uri, mimeType, file, checkCancellation)
            return readChordPcm(pcm, sampleBudget, checkCancellation)
        } finally {
            file.delete()
        }
    }
}

internal fun estimateChordBeats(audio: ChordAudio, checkCancellation: () -> Unit = {}): List<Long> {
    val timing = try {
        RhythmChartGenerator.analyze(
            audio.samples, audio.rate, audio.durationMs.toInt(),
            isCancelled = { checkCancellation(); false },
        ).timing
    } catch (_: RhythmGenerationException) {
        return emptyList()
    }

    val starts = mutableListOf<Long>()
    timing.forEachIndexed { index, point ->
        val spacing = point.beatMs / if (point.beatMs > 450.0) 2 else 1
        if (!spacing.isFinite() || spacing < 90.0) return@forEachIndexed
        val anchor = point.timeMs.toDouble()
        var next = if (index == 0) ((anchor % spacing) + spacing) % spacing else anchor
        val end = timing.getOrNull(index + 1)?.timeMs?.toDouble()?.minus(spacing * 0.40) ?: audio.durationMs.toDouble()
        while (next < end) {
            checkCancellation()
            val rounded = next.roundToLong()
            if (rounded > 0 && (starts.lastOrNull() ?: 0L) + 75L <= rounded) starts += rounded
            next += spacing
        }
    }
    return starts
}

internal fun chordDownsamplingFactor(sampleRate: Int, frames: Long, maxSamples: Long): Int {
    val base = (minOf(8, sampleRate / 16_000) downTo 2).firstOrNull { sampleRate % it == 0 } ?: 1
    val maximum = maxOf(base, minOf(24, sampleRate / 10_000))
    return (base..maximum).firstOrNull { factor ->
        sampleRate % factor == 0 && (frames + factor - 1) / factor <= maxSamples
    } ?: throw ChordAudioTooLong()
}

private fun readChordPcm(pcm: RhythmPcmFile, maxSamples: Long, checkCancellation: () -> Unit): ChordAudio {
    val factor = chordDownsamplingFactor(pcm.sampleRate, pcm.frames, maxSamples)
    val groups = (pcm.frames + factor - 1) / factor
    val samples = FloatArray(groups.toInt())
    val frame = ByteArray(pcm.channels * 2)
    var remaining = pcm.frames
    DataInputStream(pcm.file.inputStream().buffered()).use { input ->
        for (index in samples.indices) {
            if (index % 4_096 == 0) checkCancellation()
            val frames = minOf(factor.toLong(), remaining).toInt()
            var sum = 0f
            repeat(frames) {
                input.readFully(frame)
                for (byte in frame.indices step 2) {
                    sum += ((frame[byte].toInt() and 0xff) or (frame[byte + 1].toInt() shl 8)).toShort()
                }
            }
            samples[index] = sum / (frames * pcm.channels * 32_768f)
            remaining -= frames
        }
    }
    return ChordAudio(samples, pcm.sampleRate / factor)
}
