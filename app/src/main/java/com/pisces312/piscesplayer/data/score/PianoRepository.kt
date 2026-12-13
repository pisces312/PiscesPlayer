package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.inference.InferenceClient
import android.content.Context
import android.net.Uri
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.analysis.AnalysisVersionStore
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.stems.StemSource
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.pisces312.inference.game.GameNote
import io.github.pisces312.inference.score.PianoEvent
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

internal data class PianoSong(val source: StemSource, val input: MelodyInput, val versions: AnalysisVersions<MelodyNotation>)

@Singleton
internal class PianoRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val separation: StemSeparation,
    baseClient: OkHttpClient,
    private val inference: InferenceClient,
) {
    private val models = PianoModels(File(context.noBackupFilesDir, "models"))
    private val downloadClient = baseClient.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    private val cache = MelodyCache(File(context.noBackupFilesDir, "piano-events"), PIANO_MODEL, originalAudio = true)
    private val versions = AnalysisVersionStore(File(context.noBackupFilesDir, "piano-versions"),
        MelodyNotation::encodePiano, ::decodePianoNotation)
    private val operation = Mutex()
    private val preferences = context.getSharedPreferences("piano-transcription", Context.MODE_PRIVATE)
    val maxCpuThreads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    var cpuThreads: Int
        get() = preferences.getInt("cpuThreads", 2).coerceIn(1, maxCpuThreads)
        set(value) { preferences.edit().putInt("cpuThreads", value.coerceIn(1, maxCpuThreads)).apply() }

    fun hasModel(): Boolean = models.hasWeights()

    suspend fun download(onDownload: (Float) -> Unit, onInstall: (Float) -> Unit) = withContext(Dispatchers.IO) {
        operation.withLock { models.download(downloadClient, context.cacheDir, onDownload, onInstall) }
    }

    suspend fun install(uri: Uri, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        operation.withLock {
            val job = currentCoroutineContext()
            requireNotNull(context.contentResolver.openInputStream(uri)).use {
                models.install(it, { job.ensureActive() }, progress)
            }
        }
    }

    suspend fun load(song: Song, cpuThreads: Int?, progress: (MelodyStage, Float?) -> Unit): PianoSong? = withContext(Dispatchers.IO) {
        operation.withLock {
            require(separation.supports(song))
            val source = separation.source(song)
            val cached = if (cpuThreads == null) cache.load(source, PIANO_MODEL)?.takeIf { it.piano != null } else null
            val input = cached ?: run {
                if (!hasModel()) throw MelodyModelMissing()
                if (cpuThreads == null) return@withLock null
                inference.requireEngine()
                val job = currentCoroutineContext()
                val check = { job.ensureActive() }
                progress(MelodyStage.MODEL_LOADING, null)
                if (!models.verified(check)) throw MelodyModelMissing()
                progress(MelodyStage.DECODING, null)
                val scratch = File.createTempFile("piano-", ".pcm", context.cacheDir)
                val result = try {
                    val pcm = RhythmPcmDecoder.decodeToFile(context, Uri.parse(source.uri), song.mimeType, scratch, check)
                    val duration = (pcm.frames * 1000.0 / pcm.sampleRate).roundToLong().coerceAtLeast(1)
                    progress(MelodyStage.BEATS, null)
                    val grid = detectOriginalBeats(pcm, duration, check)
                    progress(MelodyStage.MODEL_LOADING, null)
                    val events = inference.piano(pcm, models.folder, cpuThreads) {
                        progress(MelodyStage.INFERENCE, it)
                    }
                    pianoInput(duration, grid, events)
                } finally {
                    scratch.delete()
                }
                check()
                require(source == separation.source(song))
                cache.save(source, PIANO_MODEL, result)
                result
            }
            val catalog = versions.load(source.key, pianoNotationStamp(source))
            PianoSong(source, input, if (catalog?.active != null) catalog else {
                val initial = AnalysisVersions<MelodyNotation>().add(MelodyNotation.estimated(input))
                versions.save(source.key, pianoNotationStamp(source), initial)
                initial
            })
        }
    }

    suspend fun save(song: Song, piano: PianoSong, change: (AnalysisVersions<MelodyNotation>) -> AnalysisVersions<MelodyNotation>) =
        withContext(Dispatchers.IO) {
            operation.withLock {
                val source = separation.source(song)
                require(source == piano.source)
                val current = requireNotNull(versions.load(source.key, pianoNotationStamp(source)))
                val updated = change(current)
                versions.save(source.key, pianoNotationStamp(source), updated)
                piano.copy(versions = updated)
            }
        }

    internal suspend fun <T> withCreativeRestore(block: () -> T): T = operation.withLock { block() }
}

internal fun pianoNotationStamp(source: StemSource) =
    "$PIANO_MODEL:notation-1:${source.key}:${source.size}:${source.modified}"

internal fun pianoInput(duration: Long, grid: OriginalBeatGrid, events: List<PianoEvent>): MelodyInput {
    val seconds = duration / 1000.0
    val valid = events.filter { it.start < seconds && it.end > it.start }
    val (keys, controls) = valid.partition { it.interval.pitch > 0 }
    val notes = keys.map { GameNote(it.start, minOf(seconds, it.end), it.interval.pitch) }
    val performance = PianoPerformance(keys.map { it.velocity }, controls.map {
        PianoPedal(it.start, minOf(seconds, it.end), -it.interval.pitch)
    })
    val aligned = pianoBeats(grid, notes, duration)
    return MelodyInput(duration, aligned.beatsMs, aligned.downbeatIndex, aligned.beatsPerBar,
        notes, null, originalAudio = true, piano = performance)
}
