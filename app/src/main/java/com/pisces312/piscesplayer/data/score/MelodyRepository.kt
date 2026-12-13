package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.inference.InferenceClient
import com.pisces312.piscesplayer.data.audio.materializePcm
import com.pisces312.piscesplayer.data.stems.retainStemFiles
import android.content.Context
import android.net.Uri
import com.pisces312.piscesplayer.data.analysis.analysisSourceStamp
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.analysis.AnalysisVersionStore
import com.pisces312.piscesplayer.data.chords.ChordRepository
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.data.game.GAME_SAMPLE_RATE
import com.pisces312.piscesplayer.data.game.VocalNoteProfile
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.stems.StemSource
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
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
import timber.log.Timber

internal enum class MelodyStage { DECODING, BEATS, MODEL_LOADING, INFERENCE }

internal class MelodyStemsMissing : IOException("Spleeter stems are not available")
internal class MelodyAudioTooLong : IOException("The vocal WAV exceeds GAME's supported frame range")

@Singleton
internal class MelodyRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val separation: StemSeparation,
    private val chords: ChordRepository,
    baseClient: OkHttpClient,
    private val inference: InferenceClient,
) {
    private val models = MelodyModels(context)
    private val downloadClient = baseClient.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    private val legacy = MelodyCache(File(context.noBackupFilesDir, "melody-transcriptions"))
    private val store = AnalysisVersionStore(File(context.noBackupFilesDir, "melody-versions"),
        MelodyVersionData::encode, MelodyVersionData::decode)
    private val operation = Mutex()

    internal suspend fun <T> withCreativeRestore(block: () -> T): T = operation.withLock { block() }

    fun hasModel(): Boolean = models.isInstalled()

    suspend fun installModel(tree: Uri, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        operation.withLock {
            val job = currentCoroutineContext()
            models.install(tree, { job.ensureActive() }, onProgress)
        }
    }

    suspend fun downloadModel(onDownload: (Float) -> Unit, onInstall: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            operation.withLock { models.download(downloadClient, onDownload, onInstall) }
        }

    suspend fun open(song: Song): SongMelody? = withContext(Dispatchers.IO) {
        operation.withLock {
            val source = separation.source(song)
            loadVersions(source)?.let { SongMelody(source, it) }
        }
    }

    suspend fun generate(
        song: Song,
        previous: MelodyVersionData?,
        profile: VocalNoteProfile,
        onProgress: (MelodyStage, Float?) -> Unit,
    ): Pair<StemSource, MelodyVersionData> = withContext(Dispatchers.IO) {
        operation.withLock {
            val job = currentCoroutineContext()
            val checkCancellation = { job.ensureActive() }
            val source = separation.source(song)
            val stems = separation.observe(song).first().result ?: throw MelodyStemsMissing()
            retainStemFiles(stems.vocals, stems.accompaniment).use {
                if (stems.frames > Int.MAX_VALUE) throw MelodyAudioTooLong()
                if (!hasModel()) throw MelodyModelMissing()
                inference.requireEngine()
                val duration = (stems.frames * 1_000.0 / GAME_SAMPLE_RATE).roundToLong().coerceAtLeast(1)
                val generation = requireNotNull(stems.vocals.parentFile).name
                val oldInput = previous?.input?.takeIf { it.durationMs == duration }
                onProgress(MelodyStage.BEATS, null)
                val grid = if (oldInput == null) detectGrid(song, duration, checkCancellation) else
                    OriginalBeatGrid(oldInput.beatsMs, oldInput.downbeatIndex, oldInput.beatsPerBar)
                onProgress(MelodyStage.INFERENCE, null)
                val temporary = if (stems.vocals.extension == "mp3") {
                    File.createTempFile("melody-vocals-", ".wav", context.cacheDir)
                } else null
                val transcription = try {
                    val input = temporary?.let { materializePcm(stems.vocals, it, stems.frames, 2, true, checkCancellation) }
                        ?: stems.vocals
                    inference.game(models.directory, input, profile) { done, total ->
                        onProgress(MelodyStage.INFERENCE, done.toFloat() / total)
                    }
                } finally {
                    temporary?.delete()
                }
                checkCancellation()
                if (separation.source(song) != source ||
                    separation.observe(song).first().result?.vocals != stems.vocals
                ) throw MelodyStemsMissing()
                val input = MelodyInput(duration, grid.beatsMs, grid.downbeatIndex, grid.beatsPerBar, transcription.notes, chords = null)
                source to MelodyVersionData(input, previous?.notation ?: MelodyNotation.estimated(input), profile, generation)
            }
        }
    }

    suspend fun changeVersions(
        song: Song,
        expected: StemSource,
        change: (AnalysisVersions<MelodyVersionData>) -> AnalysisVersions<MelodyVersionData>,
    ): SongMelody = withContext(Dispatchers.IO) {
        operation.withLock {
            val source = separation.source(song)
            check(source == expected)
            val next = change(loadVersions(source) ?: AnalysisVersions())
            currentCoroutineContext().ensureActive()
            store.save(source.key + ".json", source.stamp(), next)
            SongMelody(source, next)
        }
    }

    private fun StemSource.stamp(): String = analysisSourceStamp(uri, size, modified)

    private fun loadVersions(source: StemSource): AnalysisVersions<MelodyVersionData>? =
        store.load(source.key + ".json", source.stamp()) ?: legacy.load(source, generation = null)?.let { input ->
            AnalysisVersions<MelodyVersionData>().add(MelodyVersionData(input)).also {
                store.save(source.key + ".json", source.stamp(), it)
            }
        }

    suspend fun loadChords(song: Song, durationMs: Long): ChordTimeline? {
        return try {
            chords.load(song).versions.active?.result?.timeline?.takeIf { abs(it.durationMs - durationMs) <= 120 }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "Chord analysis not available for the melody")
            null
        }
    }

    private suspend fun detectGrid(song: Song, durationMs: Long, checkCancellation: () -> Unit): OriginalBeatGrid {
        val scratch = File.createTempFile("melody-original-", ".pcm", context.cacheDir)
        try {
            val pcm = RhythmPcmDecoder.decodeToFile(context, Uri.parse(song.contentUriString), song.mimeType, scratch, checkCancellation)
            val duration = (pcm.frames * 1_000.0 / pcm.sampleRate).roundToLong()
            if (abs(duration - durationMs) > 100L) throw MelodyStemsMissing()
            return withContext(Dispatchers.Default) { detectOriginalBeats(pcm, durationMs, checkCancellation) }
        } finally {
            scratch.delete()
        }
    }
}
