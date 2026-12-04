package com.pisces312.piscesplayer.data.stems

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.preferences.UserPreferencesRepository
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.service.player.DualPlayerEngine
import com.pisces312.piscesplayer.di.AppScope
import com.pisces312.piscesplayer.utils.MediaItemBuilder
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

internal enum class StemStage { IMPORTING, DECODING, LOADING_MODEL, SEPARATING, SAVING, CANCELLING, FAILED }

internal data class StemTask(
    val uri: String,
    val quality: StemQuality,
    val stage: StemStage,
    val progress: Float? = null,
)

internal data class StemSongState(
    val results: Map<StemQuality, StemResult> = emptyMap(),
    val task: StemTask? = null,
    val anotherSongRunning: Boolean = false,
    val installedModels: Set<StemQuality> = emptySet(),
) {
    val runningTask get() = task?.takeUnless { it.stage == StemStage.FAILED }
}

internal data class StemModelStorage(
    val bytes: Map<StemQuality, Long>,
    val busy: Boolean,
)

@Singleton
class StemSeparation @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
    private val player: DualPlayerEngine,
    private val preferences: UserPreferencesRepository,
) {
    private data class Model(val name: String, val bytes: Long)

    private val models = mapOf(
        StemQuality.FAST to listOf(
            Model("vocals.fp16.onnx", 19_681_017),
            Model("accompaniment.fp16.onnx", 19_681_024),
        ),
        StemQuality.HIGH to listOf(Model("melband_roformer_vocals.onnx", 953_292_899)),
    )
    private val store = StemStore(File(context.noBackupFilesDir, "stems"))
    private val lock = Any()
    private val revision = MutableStateFlow(0)
    private val task = MutableStateFlow<StemTask?>(null)
    private val failedTasks = MutableStateFlow<Map<String, StemTask>>(emptyMap())
    private val lastConfirmedQuality = MutableStateFlow<StemQuality?>(null)
    private var job: Job? = null

    internal val lastQuality = combine(preferences.lastStemQualityFlow, lastConfirmedQuality) { saved, confirmed ->
        confirmed ?: saved
    }.distinctUntilChanged()

    internal val modelStorage = combine(
        revision.map {
            buildMap {
                for (quality in StemQuality.entries) {
                    val files = modelDirectory(quality).walkTopDown().filter(File::isFile).toList()
                    if (files.isNotEmpty()) put(quality, files.sumOf(File::length))
                }
            }
        }.flowOn(Dispatchers.IO),
        task,
    ) { bytes, current -> StemModelStorage(bytes, busy = current != null) }

    init {
        scope.launch {
            lastConfirmedQuality.filterNotNull().collect { quality ->
                try {
                    preferences.saveLastStemQuality(quality)
                } catch (error: IOException) {
                    Timber.w(error, "Cannot persist the selected separation quality")
                }
            }
        }
    }

    internal fun rememberQuality(quality: StemQuality) {
        lastConfirmedQuality.value = quality
    }

    internal fun supports(song: Song): Boolean {
        val uri = Uri.parse(song.contentUriString)
        return !song.isBuiltIn && uri.scheme in setOf("content", "file") &&
            song.mimeType?.contains("midi", ignoreCase = true) != true &&
            !song.path.endsWith(".mid", ignoreCase = true) && !song.path.endsWith(".midi", ignoreCase = true)
    }

    internal fun observe(song: Song): Flow<StemSongState> {
        val files = revision.map {
            val source = if (supports(song)) runCatching { source(song) }.getOrNull() else null
            val results = if (source == null) emptyMap() else buildMap {
                StemQuality.entries.forEach { quality -> store.find(source, quality)?.let { put(quality, it) } }
            }
            StemSongState(results = results, installedModels = StemQuality.entries.filterTo(mutableSetOf(), ::modelsReady))
        }.flowOn(Dispatchers.IO)
        return combine(files, task, failedTasks) { state, current, failures ->
            state.copy(
                task = current?.takeIf { it.uri == song.contentUriString } ?: failures[song.contentUriString],
                anotherSongRunning = current != null && current.uri != song.contentUriString,
            )
        }
    }

    internal fun start(song: Song, quality: StemQuality, modelFolder: Uri? = null): Boolean = synchronized(lock) {
        if (!supports(song) || job != null) return false
        val installed = modelsReady(quality)
        if (!installed && modelFolder == null) return false
        val uri = song.contentUriString
        val work = scope.launch(start = CoroutineStart.LAZY) {
            var output: StemOutput? = null
            var published = false
            var failed = false
            val coroutine = currentCoroutineContext()
            val checkCancellation = { coroutine.ensureActive() }
            val started = TimeSource.Monotonic.markNow()
            try {
                val source = source(song)
                // A just-replaced generation remains selectable until the new result reaches the UI.
                prune(source)
                if (!installed) {
                    importModels(quality, requireNotNull(modelFolder), checkCancellation) { progress ->
                        updateProgress(StemStage.IMPORTING, progress)
                    }
                    revision.update { it + 1 }
                }
                updateProgress(StemStage.DECODING)
                output = store.createOutput(source, quality)
                val decodedFile = File(output.directory, "input.pcm")
                val pcm = RhythmPcmDecoder.decodeToFile(
                    context, MediaItemBuilder.playbackUri(song), song.mimeType, decodedFile, checkCancellation,
                )
                updateProgress(StemStage.LOADING_MODEL)
                val modelFiles = models.getValue(quality).map { File(modelDirectory(quality), it.name) }
                val onModelLoaded = { updateProgress(StemStage.SEPARATING) }
                val onProgress: (Float) -> Unit = { progress ->
                    if (progress >= 1f) updateProgress(StemStage.SAVING)
                    else updateProgress(StemStage.SEPARATING, progress)
                }
                val frames = when (quality) {
                    StemQuality.FAST -> separateStems(
                        pcm, modelFiles[0], modelFiles[1], output.vocals, output.accompaniment,
                        checkCancellation, onProgress, onModelLoaded,
                    )
                    StemQuality.HIGH -> separateRoFormerStems(
                        pcm, modelFiles.single(), output.vocals, output.accompaniment,
                        checkCancellation, onProgress, onModelLoaded,
                    )
                }
                if (!decodedFile.delete()) throw IOException("Cannot remove intermediate PCM")
                check(source == source(song)) { "The source audio changed during separation" }
                synchronized(lock) {
                    checkCancellation()
                    store.publish(source, output, frames, quality)
                    published = true
                }
                val segmentation = when (quality) {
                    StemQuality.FAST -> spleeterSegmentation
                    StemQuality.HIGH -> roFormerSegmentation
                }
                Timber.d("Separated %s with %s on CPU in %s (%d frames, %s)",
                    quality, quality.modelId, started.elapsedNow(), frames, segmentation)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failed = true
                Timber.w(error, "Stem separation failed: %s", quality.modelId)
            } finally {
                if (!published) output?.directory?.deleteRecursively()
                revision.update { it + 1 }
                synchronized(lock) {
                    if (failed) {
                        failedTasks.update { it + (uri to StemTask(uri, quality, StemStage.FAILED)) }
                    }
                }
            }
        }
        job = work
        failedTasks.update { it - uri }
        task.value = StemTask(uri, quality, if (installed) StemStage.DECODING else StemStage.IMPORTING)
        work.invokeOnCompletion {
            synchronized(lock) {
                if (job == work) {
                    job = null
                    task.value = null
                }
            }
        }
        work.start()
        true
    }

    internal fun cancel(song: Song) {
        synchronized(lock) {
            val running = task.value ?: return
            if (running.uri != song.contentUriString) return
            task.value = running.copy(stage = StemStage.CANCELLING, progress = null)
            job?.cancel()
        }
    }

    internal suspend fun removeModel(quality: StemQuality): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (job != null) return@synchronized false
            val removed = modelDirectory(quality).deleteRecursively()
            revision.update { it + 1 }
            removed
        }
    }

    internal suspend fun remove(song: Song): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (job != null && task.value?.uri == song.contentUriString) return@synchronized false
            val removed = runCatching { store.remove(source(song)) }.getOrDefault(false)
            if (removed) {
                failedTasks.update { it - song.contentUriString }
                revision.update { it + 1 }
            }
            removed
        }
    }

    private fun updateProgress(stage: StemStage, progress: Float? = null) {
        task.update { current ->
            if (current?.stage == StemStage.CANCELLING) current else current?.copy(stage = stage, progress = progress)
        }
    }

    private fun source(song: Song): StemSource {
        val uri = Uri.parse(song.contentUriString)
        val local = song.path.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.canRead() && it.isFile }
        val name = (local?.name ?: song.path.substringAfterLast('/').ifBlank { song.title }).substringBeforeLast('.')
        if (local != null) return StemSource(song.contentUriString, name, local.length(), local.lastModified())
        if (uri.authority == MediaStore.AUTHORITY) {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED),
                null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && cursor.getLong(0) > 0) {
                    return StemSource(song.contentUriString, name, cursor.getLong(0), cursor.getLong(1))
                }
            }
        }
        val bytes = context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1
        if (bytes <= 0) throw IOException("Cannot identify the source file")
        return StemSource(song.contentUriString, name, bytes, song.dateModified)
    }

    private fun modelDirectory(quality: StemQuality) = File(context.noBackupFilesDir, "models/${quality.modelId}")

    private fun modelsReady(quality: StemQuality) = models.getValue(quality).all {
        File(modelDirectory(quality), it.name).length() == it.bytes
    }

    private fun prune(source: StemSource) {
        val playingDirectory = player.activeStemUri.value?.path?.let(::File)?.parentFile
        store.prune(source, playingDirectory)
    }

    private fun importModels(quality: StemQuality, folder: Uri, checkCancellation: () -> Unit, onProgress: (Float) -> Unit) {
        val models = models.getValue(quality)
        val modelDirectory = modelDirectory(quality)
        val files = requireNotNull(DocumentFile.fromTreeUri(context, folder)).listFiles().associateBy { it.name }
        check(modelDirectory.isDirectory || modelDirectory.mkdirs())
        val staging = Files.createTempDirectory(modelDirectory.toPath(), "import-").toFile()
        try {
            val total = models.sumOf { it.bytes }
            var copied = 0L
            for ((model, expectedHash) in models.zip(quality.weightsSha256)) {
                val doc = requireNotNull(files[model.name]) { "Missing ${model.name}" }
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                requireNotNull(context.contentResolver.openInputStream(doc.uri)).use { input ->
                    File(staging, model.name).outputStream().buffered().use { output ->
                        val buffer = ByteArray(65_536)
                        while (true) {
                            checkCancellation()
                            val count = input.read(buffer)
                            if (count == -1) break
                            size += count
                            check(size <= model.bytes) { "Unexpected model size: ${model.name}" }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            copied += count
                            onProgress(copied.toFloat() / total)
                        }
                    }
                }
                check(size == model.bytes && digest.digest().stemHex() == expectedHash) {
                    "Unexpected model: ${model.name}"
                }
            }
            checkCancellation()
            for (model in models) {
                Files.move(File(staging, model.name).toPath(), File(modelDirectory, model.name).toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            staging.deleteRecursively()
        }
    }
}
