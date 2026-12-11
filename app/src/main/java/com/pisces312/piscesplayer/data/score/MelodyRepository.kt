package com.pisces312.piscesplayer.data.score

import android.content.Context
import android.net.Uri
import com.pisces312.piscesplayer.data.chords.ChordRepository
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.data.game.GAME_SAMPLE_RATE
import com.pisces312.piscesplayer.data.game.inferVocalGame
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.stems.StemSeparation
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

internal enum class MelodyStage { BEATS, INFERENCE }

internal class MelodyStemsMissing : IOException("Spleeter stems are not available")
internal class MelodyAudioTooLong : IOException("The vocal WAV exceeds GAME's supported frame range")

@Singleton
internal class MelodyRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val separation: StemSeparation,
    private val chords: ChordRepository,
    baseClient: OkHttpClient,
) {
    private val models = MelodyModels(context)
    private val downloadClient = baseClient.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    private val cache = MelodyCache(File(context.noBackupFilesDir, "melody-transcriptions"))
    private val operation = Mutex()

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

    suspend fun hasCached(song: Song): Boolean = withContext(Dispatchers.IO) {
        val source = separation.source(song)
        val stems = separation.observe(song).first().result ?: return@withContext false
        val duration = (stems.frames * 1_000.0 / GAME_SAMPLE_RATE).roundToLong().coerceAtLeast(1)
        cache.load(source, requireNotNull(stems.vocals.parentFile).name, duration) != null
    }

    suspend fun load(song: Song, onProgress: (MelodyStage, Float?) -> Unit): MelodyInput =
        withContext(Dispatchers.IO) {
            operation.withLock {
                val job = currentCoroutineContext()
                val checkCancellation = { job.ensureActive() }
                val source = separation.source(song)
                val stems = separation.observe(song).first().result ?: throw MelodyStemsMissing()
                if (stems.frames > Int.MAX_VALUE) throw MelodyAudioTooLong()
                val duration = (stems.frames * 1_000.0 / GAME_SAMPLE_RATE).roundToLong().coerceAtLeast(1)
                val generation = requireNotNull(stems.vocals.parentFile).name
                val cached = cache.load(source, generation, duration)
                if (cached == null && !hasModel()) throw MelodyModelMissing()

                onProgress(MelodyStage.BEATS, null)
                val harmony = loadChords(song, duration)
                val result = cached ?: run {
                    val grid = detectGrid(song, duration, checkCancellation)
                    onProgress(MelodyStage.INFERENCE, null)
                    val inference = inferVocalGame(models.directory, stems.vocals, checkCancellation) { done, total ->
                        onProgress(MelodyStage.INFERENCE, done.toFloat() / total)
                    }
                    MelodyInput(duration, grid.beatsMs, grid.downbeatIndex, grid.beatsPerBar, inference.notes, chords = null)
                }

                checkCancellation()
                if (separation.source(song) != source ||
                    separation.observe(song).first().result?.vocals != stems.vocals
                ) throw MelodyStemsMissing()
                if (cached == null) {
                    runCatching { cache.save(source, generation, result) }.onFailure {
                        Timber.w(it, "Melody transcription could not be cached")
                    }
                }
                result.copy(chords = harmony)
            }
        }

    private suspend fun loadChords(song: Song, durationMs: Long): ChordTimeline? {
        return try {
            chords.load(song).timeline.takeIf { abs(it.durationMs - durationMs) <= 100 }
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
