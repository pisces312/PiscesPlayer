package com.pisces312.piscesplayer.data.chords

import com.pisces312.piscesplayer.data.audio.decodeStoredMp3
import com.pisces312.piscesplayer.inference.InferenceClient
import com.pisces312.piscesplayer.data.stems.retainStemFiles
import android.content.Context
import android.net.Uri
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.analysis.AnalysisVersionStore
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.preferences.UserPreferencesRepository
import com.pisces312.piscesplayer.data.rhythm.RhythmAnalysisPcm
import io.github.pisces312.inference.pcm.RhythmPcmFile
import io.github.pisces312.rhythm.RhythmAnalysisParams
import io.github.pisces312.rhythm.RhythmTimingPoint
import io.github.pisces312.rhythm.RhythmChartGenerator
import io.github.pisces312.rhythm.RhythmGenerationException
import com.pisces312.piscesplayer.data.rhythm.RhythmBeatGridCache
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

internal class ChordAudioTooLong : IOException("Audio exceeds the chord analysis buffer budget")

internal enum class ChordCacheStatus { AVAILABLE, MISSING, REMOVED }

internal data class ChordCacheEntry(val source: ChordSource, val status: ChordCacheStatus)

@Singleton
internal class ChordRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val separation: StemSeparation,
    private val inference: InferenceClient,
    client: OkHttpClient,
    preferences: UserPreferencesRepository,
) {
    private val legacy = ChordStore(File(context.noBackupFilesDir, "chord-progressions"))
    private val versionDirectory = File(context.noBackupFilesDir, "chord-versions")
    private val store = AnalysisVersionStore(versionDirectory,
        ChordVersionData::encode, ChordVersionData::decode)
    private val operation = Mutex()
    private val beatGridCache by lazy { RhythmBeatGridCache(context) }
    private val chordMiniModel = ChordMiniModelFile(context.noBackupFilesDir, client, preferences)

    fun hasChordMiniModel() = chordMiniModel.isInstalled()

    internal suspend fun <T> withCreativeRestore(block: () -> T): T = operation.withLock { block() }
    private val sampleBudget = minOf(6_000_000L, Runtime.getRuntime().maxMemory() / (10 * Float.SIZE_BYTES))

    fun supports(song: Song): Boolean = separation.supports(song)

    suspend fun loadSavedTimeline(song: Song): ChordTimeline? = withContext(Dispatchers.IO) {
        val fileName = chordSourceFileName(song.contentUriString)
        if (!File(versionDirectory, fileName).isFile && !legacy.contains(fileName)) return@withContext null
        // The stores replace files atomically, so matching can read while another song is analyzed.
        val source = source(song)
        val versions = store.load(fileName, source.stamp())
        if (versions != null) versions.active?.result?.timeline else legacy.load(source)
    }

    suspend fun inspectCache(song: Song): ChordCacheEntry = withContext(Dispatchers.IO) {
        operation.withLock {
            val source = source(song)
            val versions = store.load(source.fileName, source.stamp())
            val status = when {
                versions?.active != null -> ChordCacheStatus.AVAILABLE
                versions != null -> ChordCacheStatus.REMOVED
                legacy.load(source) != null -> ChordCacheStatus.AVAILABLE
                else -> ChordCacheStatus.MISSING
            }
            ChordCacheEntry(source, status)
        }
    }

    suspend fun open(song: Song): SongChords = withContext(Dispatchers.IO) {
        operation.withLock {
            val source = source(song)
            SongChords(source, loadVersions(source) ?: AnalysisVersions())
        }
    }

    suspend fun load(song: Song, analyzeEmpty: Boolean = false): SongChords = withContext(Dispatchers.IO) {
        operation.withLock {
            val source = source(song)
            val saved = loadVersions(source)
            val versions = if (saved == null || (analyzeEmpty && saved.active == null)) {
                AnalysisVersions<ChordVersionData>().add(analyze(song, source, ChordAnalysisSettings()))
                    .also { store.save(source.fileName, source.stamp(), it) }
            } else saved
            SongChords(source, versions)
        }
    }

    suspend fun generate(
        song: Song,
        source: ChordSource,
        settings: ChordAnalysisSettings,
        onModelDownload: (Float?) -> Unit,
    ): ChordVersionData = withContext(Dispatchers.IO) {
        operation.withLock {
            check(source(song) == source)
            if (settings.method == ChordAnalysisMethod.CHORD_MINI) {
                analyzeChordMini(song, source, onModelDownload)
            } else {
                analyze(song, source, settings)
            }
        }
    }

    private suspend fun analyzeChordMini(
        song: Song,
        expected: ChordSource,
        onModelDownload: (Float?) -> Unit,
    ): ChordVersionData {
        if (song.duration > CHORD_MINI_MAX_DURATION_MS) throw ChordAudioTooLong()
        val model = chordMiniModel.getOrDownload(onModelDownload)
        val pcmFile = File.createTempFile("chord-mini-", ".pcm", context.cacheDir)
        try {
            val job = currentCoroutineContext()
            val pcm = RhythmPcmDecoder.decodeToFile(context, Uri.parse(song.contentUriString), song.mimeType, pcmFile) {
                job.ensureActive()
            }
            if (pcm.frames > pcm.sampleRate * CHORD_MINI_MAX_DURATION_MS / 1000) throw ChordAudioTooLong()
            val result = inference.chordMini(pcm, model)
            job.ensureActive()
            check(source(song) == expected)
            return ChordVersionData(result, ChordAnalysisSettings(
                source = ChordAnalysisSource.MIX, method = ChordAnalysisMethod.CHORD_MINI,
            ))
        } finally {
            pcmFile.delete()
        }
    }

    suspend fun changeVersions(
        song: Song,
        expected: ChordSource,
        change: (AnalysisVersions<ChordVersionData>) -> AnalysisVersions<ChordVersionData>,
    ): SongChords = withContext(Dispatchers.IO) {
        operation.withLock {
            val source = source(song)
            check(source == expected)
            val next = change(loadVersions(source) ?: AnalysisVersions())
            currentCoroutineContext().ensureActive()
            store.save(source.fileName, source.stamp(), next)
            SongChords(source, next)
        }
    }

    private fun source(song: Song): ChordSource {
        val original = runCatching { separation.source(song) }.getOrNull()
        return ChordSource(song.contentUriString, original?.size ?: -1L, original?.modified ?: song.dateModified)
    }

    private fun loadVersions(source: ChordSource): AnalysisVersions<ChordVersionData>? =
        store.load(source.fileName, source.stamp()) ?: legacy.load(source)?.let { timeline ->
            AnalysisVersions<ChordVersionData>().add(ChordVersionData(timeline)).also {
                store.save(source.fileName, source.stamp(), it)
            }
        }

    private suspend fun analyze(song: Song, expected: ChordSource, settings: ChordAnalysisSettings): ChordVersionData {
        val job = currentCoroutineContext()
        val checkCancellation = { job.ensureActive() }
        if (song.duration > 0 && song.duration / 1_000 > sampleBudget / 8_000) throw ChordAudioTooLong()
        val stems = if (settings.source == ChordAnalysisSource.AUTO) {
            separation.observe(song).first().result
        } else null
        val backingFile = stems?.accompaniment
        return (backingFile?.let { retainStemFiles(it) }).use {
            RhythmPcmDecoder.withAnalysisPcm(context, Uri.parse(song.contentUriString), song.mimeType) { original ->
                val mix = readChordPcm(original.pcm, sampleBudget, checkCancellation)
                val beats = estimateSharedChordBeats(original, mix, beatGridCache, checkCancellation)
                val accompaniment = backingFile?.let {
                    try {
                        if (it.extension == "mp3") {
                            val pcm = File.createTempFile("chord-stem-", ".pcm", context.cacheDir)
                            try {
                                pcm.outputStream().buffered().use { output ->
                                    decodeStoredMp3(it, requireNotNull(stems).frames, 2, output, checkCancellation)
                                }
                                readChordPcm(RhythmPcmFile(pcm, 44_100, 2), sampleBudget, checkCancellation)
                            } finally {
                                pcm.delete()
                            }
                        } else decode(Uri.fromFile(it), "audio/wav", checkCancellation)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                }
                val result = withContext(Dispatchers.Default) {
                    ChordAnalyzer.analyze(
                        mix.samples, mix.rate, beats, accompaniment, checkCancellation, settings.changeRate,
                        useHpcp = settings.method == ChordAnalysisMethod.HPCP,
                    )
                }
                checkCancellation()
                check(source(song) == expected)
                if (result.fromAccompaniment) {
                    check(separation.observe(song).first().result?.accompaniment == backingFile)
                }
                ChordVersionData(result, settings, backingFile?.parentFile?.name?.takeIf { result.fromAccompaniment })
            }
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

internal suspend fun estimateSharedChordBeats(
    original: RhythmAnalysisPcm,
    mix: ChordAudio,
    cache: RhythmBeatGridCache,
    checkCancellation: () -> Unit,
): List<Long> {
    val params = RhythmAnalysisParams()
    return try {
        val grid = cache.reuse(
            original.cacheKey(params),
            onAnalyze = { it ?: original.computeBeatGrid(params) },
            beatGrid = { it },
        )
        chordBeatBoundaries(grid.timing, mix.durationMs, checkCancellation)
    } catch (_: RhythmGenerationException) {
        withContext(Dispatchers.Default) { estimateChordBeats(mix, checkCancellation) }
    }
}

internal fun estimateChordBeats(audio: ChordAudio, checkCancellation: () -> Unit = {}): List<Long> {
    val timing = try {
        RhythmChartGenerator.analyzeTiming(
            audio.samples, audio.rate, audio.durationMs.toInt(),
            isCancelled = { checkCancellation(); false },
        )
    } catch (_: RhythmGenerationException) {
        return emptyList()
    }

    return chordBeatBoundaries(timing, audio.durationMs, checkCancellation)
}

private fun chordBeatBoundaries(
    timing: List<RhythmTimingPoint>,
    durationMs: Long,
    checkCancellation: () -> Unit,
): List<Long> {
    val starts = mutableListOf<Long>()
    timing.forEachIndexed { index, point ->
        val spacing = point.beatMs / if (point.beatMs > 450.0) 2 else 1
        if (!spacing.isFinite() || spacing < 90.0) return@forEachIndexed
        val anchor = point.timeMs.toDouble()
        var next = if (index == 0) ((anchor % spacing) + spacing) % spacing else anchor
        val end = timing.getOrNull(index + 1)?.timeMs?.toDouble()?.minus(spacing * 0.40) ?: durationMs.toDouble()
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

internal fun readChordPcm(pcm: RhythmPcmFile, maxSamples: Long, checkCancellation: () -> Unit): ChordAudio {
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
