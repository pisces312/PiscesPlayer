package com.pisces312.piscesplayer.data.score

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import com.pisces312.piscesplayer.data.stems.StemResult
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.stems.wavHeader
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber

private const val MODEL_ID = "basic-pitch-v0.4.0-icassp-2022-1"
private const val MODEL_URL =
    "https://api.github.com/repos/spotify/basic-pitch/contents/basic_pitch/saved_models/icassp_2022/nmp.onnx?ref=9991303bba609a3b93089d13ec80d1d495083596"
private const val MODEL_BYTES = 230_444L
private const val MODEL_SHA256 = "2c3c1d144bfa61ad236e92e169c13535c880469a12a047d4e73451f2c059a0ec"

@Singleton
internal class OriginalAudioScoreRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val separation: StemSeparation,
    private val client: OkHttpClient,
) {
    private val model = File(context.noBackupFilesDir, "$MODEL_ID.onnx")
    private val cache = MelodyCache(File(context.noBackupFilesDir, "original-audio-transcriptions"), MODEL_ID, originalAudio = true)
    private val backingCache = MelodyCache(File(context.noBackupFilesDir, "accompaniment-transcriptions"), MODEL_ID, originalAudio = true)
    private val operation = Mutex()

    private fun StemResult.durationMs() = (frames * 1_000.0 / STEM_SAMPLE_RATE).roundToLong().coerceAtLeast(1)

    suspend fun cachedAccompaniment(song: Song): MelodyInput? = withContext(Dispatchers.IO) {
        val source = separation.source(song)
        val stems = separation.observe(song).first().result ?: return@withContext null
        backingCache.load(source, requireNotNull(stems.accompaniment.parentFile).name, stems.durationMs())
            ?.copy(part = ScorePart.ACCOMPANIMENT)
    }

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

    suspend fun load(
        song: Song,
        accompaniment: Boolean = false,
        timing: MelodyInput? = null,
        progress: (MelodyStage, Float?) -> Unit,
    ): MelodyInput = withContext(Dispatchers.IO) {
        operation.withLock {
            require(separation.supports(song))
            val source = separation.source(song)
            val stems = if (accompaniment) separation.observe(song).first().result ?: throw MelodyStemsMissing() else null
            val generation = if (stems == null) MODEL_ID else requireNotNull(stems.accompaniment.parentFile).name
            val store = if (stems == null) cache else backingCache
            val part = if (stems == null) ScorePart.ORIGINAL else ScorePart.ACCOMPANIMENT
            val cached = store.load(source, generation, stems?.durationMs())
            if (cached == null && !hasModel()) throw MelodyModelMissing()
            val job = currentCoroutineContext()
            val checkCancellation = { job.ensureActive() }
            val transcription = cached ?: transcribe(song, stems, timing, part, checkCancellation, progress)
            checkCancellation()
            if (separation.source(song) != source ||
                (stems != null && separation.observe(song).first().result != stems)
            ) throw IOException("The score source changed during transcription")
            if (cached == null) runCatching { store.save(source, generation, transcription) }.onFailure {
                Timber.w(it, "Polyphonic transcription could not be cached")
            }
            transcription.copy(part = part)
        }
    }

    private suspend fun transcribe(
        song: Song, stems: StemResult?, timing: MelodyInput?, part: ScorePart,
        checkCancellation: () -> Unit, progress: (MelodyStage, Float?) -> Unit,
    ): MelodyInput {
        progress(MelodyStage.BEATS, null)
        val cachedGrid = timing?.takeIf { stems != null && it.durationMs == stems.durationMs() }
        val scratch = if (cachedGrid != null) null else File.createTempFile("score-original-", ".pcm", context.cacheDir)
        try {
            val original = scratch?.let {
                RhythmPcmDecoder.decodeToFile(context, song.contentUriString.toUri(), song.mimeType, it, checkCancellation)
            }
            val originalDuration = original?.let { (it.frames * 1_000.0 / it.sampleRate).roundToLong().coerceAtLeast(1) }
            val duration = stems?.durationMs() ?: requireNotNull(originalDuration)
            if (originalDuration != null && abs(originalDuration - duration) > 100) throw MelodyStemsMissing()

            val dataOffset: Int
            val pcm = if (stems == null) {
                dataOffset = 0
                requireNotNull(original)
            } else {
                val expectedHeader = wavHeader(stems.frames)
                RandomAccessFile(stems.accompaniment, "r").use { input ->
                    val header = ByteArray(expectedHeader.size).also(input::readFully)
                    if (!header.contentEquals(expectedHeader) || input.length() != header.size + stems.frames * 4) {
                        throw MelodyStemsMissing()
                    }
                }
                dataOffset = expectedHeader.size
                RhythmPcmFile(stems.accompaniment, STEM_SAMPLE_RATE, 2)
            }
            return withContext(Dispatchers.Default) {
                val grid = if (cachedGrid != null) {
                    OriginalBeatGrid(cachedGrid.beatsMs, cachedGrid.downbeatIndex, cachedGrid.beatsPerBar)
                } else {
                    detectOriginalBeats(requireNotNull(original), duration, checkCancellation)
                }
                val notes = inferOriginalPitches(model, pcm, checkCancellation, dataOffset) { progress(MelodyStage.INFERENCE, it) }
                MelodyInput(duration, grid.beatsMs, grid.downbeatIndex, grid.beatsPerBar, notes,
                    chords = null, originalAudio = true, part = part)
            }
        } finally {
            scratch?.delete()
        }
    }
}
