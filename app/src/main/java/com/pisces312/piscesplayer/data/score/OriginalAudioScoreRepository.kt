package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.inference.InferenceClient
import android.content.Context
import android.net.Uri
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.stems.StemSeparation
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber

internal const val ORIGINAL_AUDIO_MODEL_ID = "basic-pitch-v0.4.0-icassp-2022-1"
internal const val BASIC_PITCH_MODEL_DOWNLOAD_URL =
    "https://raw.githubusercontent.com/spotify/basic-pitch/9991303bba609a3b93089d13ec80d1d495083596/basic_pitch/saved_models/icassp_2022/nmp.onnx"
private const val MODEL_URL =
    "https://api.github.com/repos/spotify/basic-pitch/contents/basic_pitch/saved_models/icassp_2022/nmp.onnx?ref=9991303bba609a3b93089d13ec80d1d495083596"
private const val MODEL_BYTES = 230_444L
private const val MODEL_SHA256 = "2c3c1d144bfa61ad236e92e169c13535c880469a12a047d4e73451f2c059a0ec"

@Singleton
internal class OriginalAudioScoreRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val inference: InferenceClient,
    private val separation: StemSeparation,
    private val client: OkHttpClient,
) {
    private val model = File(context.noBackupFilesDir, "$ORIGINAL_AUDIO_MODEL_ID.onnx")
    private val cache = MelodyCache(File(context.noBackupFilesDir, "original-audio-transcriptions"), ORIGINAL_AUDIO_MODEL_ID, originalAudio = true)
    private val operation = Mutex()

    private val modes by lazy { context.getSharedPreferences("original-score-mode", Context.MODE_PRIVATE) }

    suspend fun pianoMode(song: Song, selection: Boolean?): Boolean? = withContext(Dispatchers.IO) {
        val source = separation.source(song)
        val key = source.key
        if (selection != null) modes.edit().putBoolean(key, selection).apply()
        when {
            modes.contains(key) -> modes.getBoolean(key, false)
            cache.load(source, ORIGINAL_AUDIO_MODEL_ID) != null -> false
            else -> null
        }
    }

    internal fun savedPianoMode(key: String): Boolean? =
        if (modes.contains(key)) modes.getBoolean(key, false) else null

    internal fun restorePianoMode(key: String, selection: Boolean) {
        if (!modes.contains(key)) modes.edit().putBoolean(key, selection).apply()
    }

    internal suspend fun <T> withCreativeRestore(block: suspend () -> T): T = operation.withLock { block() }

    fun hasModel(): Boolean = model.isFile && model.length() == MODEL_BYTES

    suspend fun installModel(uri: Uri, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        operation.withLock {
            val job = currentCoroutineContext()
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Could not open the Basic Pitch model")
            input.use { install(it, { job.ensureActive() }, progress) }
        }
    }

    suspend fun downloadModel(progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        operation.withLock {
            coroutineScope {
                val request = Request.Builder().url(MODEL_URL).header("Accept", "application/vnd.github.raw+json").build()
                val call = client.newCall(request)
                val cancelCall = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
                try {
                    call.execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code} downloading the Basic Pitch model")
                        install(response.body.byteStream(), { ensureActive() }, progress)
                    }
                } catch (error: IOException) {
                    ensureActive()
                    throw error
                } finally {
                    cancelCall.cancel()
                }
            }
        }
    }

    private fun install(input: InputStream, checkCancellation: () -> Unit, progress: (Float) -> Unit) {
        val staging = Files.createTempFile(context.noBackupFilesDir.toPath(), "original-audio-model-", ".tmp")
        try {
            staging.toFile().outputStream().buffered().use {
                copyVerifiedScoreModel(input, it, MODEL_BYTES, MODEL_SHA256, checkCancellation, progress)
            }
            checkCancellation()
            Files.move(staging, model.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(staging)
        }
    }

    suspend fun load(song: Song, progress: (MelodyStage, Float?) -> Unit): MelodyInput = withContext(Dispatchers.IO) {
        operation.withLock {
            require(separation.supports(song))
            val source = separation.source(song)
            val cached = cache.load(source, ORIGINAL_AUDIO_MODEL_ID)
            if (cached != null) return@withLock cached
            if (!hasModel()) throw MelodyModelMissing()
            val job = currentCoroutineContext()
            val checkCancellation = { job.ensureActive() }
            progress(MelodyStage.BEATS, null)
            val scratch = File.createTempFile("original-score-", ".pcm", context.cacheDir)
            val transcription = try {
                val pcm = RhythmPcmDecoder.decodeToFile(context, Uri.parse(song.contentUriString), song.mimeType, scratch, checkCancellation)
                val duration = (pcm.frames * 1_000.0 / pcm.sampleRate).roundToLong().coerceAtLeast(1)
                withContext(Dispatchers.Default) {
                    val grid = detectOriginalBeats(pcm, duration, checkCancellation)
                    val notes = inference.basicPitch(pcm, model) { progress(MelodyStage.INFERENCE, it) }
                    MelodyInput(duration, grid.beatsMs, grid.downbeatIndex, grid.beatsPerBar, notes, chords = null, originalAudio = true)
                }
            } finally {
                scratch.delete()
            }
            checkCancellation()
            if (separation.source(song) != source) throw IOException("The original audio changed during transcription")
            runCatching { cache.save(source, ORIGINAL_AUDIO_MODEL_ID, transcription) }.onFailure {
                Timber.w(it, "Original audio transcription could not be cached")
            }
            transcription
        }
    }
}
