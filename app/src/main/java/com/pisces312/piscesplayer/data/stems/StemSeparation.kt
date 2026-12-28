package com.pisces312.piscesplayer.data.stems

import com.pisces312.piscesplayer.data.audio.mp3StorageAvailable
import com.pisces312.piscesplayer.inference.inferenceEntryPoint
import com.pisces312.piscesplayer.inference.InferenceEngineConnectionFailed
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.service.player.DualPlayerEngine
import com.pisces312.piscesplayer.di.AppScope
import com.pisces312.piscesplayer.utils.MediaItemBuilder
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.pisces312.inference.pcm.RhythmPcmFile
import io.github.pisces312.inference.stems.spleeterSegmentation
import java.io.File
import java.io.IOException
import java.io.InputStream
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

internal enum class StemStage { IMPORTING, DECODING, LOADING_MODEL, SEPARATING, SAVING, CANCELLING, FAILED }

internal data class StemTask(
    val uri: String,
    val stage: StemStage,
    val progress: Float? = null,
    val engineConnectionFailed: Boolean = false,
)

internal data class StemSongState(
    val result: StemResult? = null,
    val hasSavedTracks: Boolean = false,
    val task: StemTask? = null,
    val anotherSongRunning: Boolean = false,
    val modelInstalled: Boolean = false,
) {
    val runningTask get() = task?.takeUnless { it.stage == StemStage.FAILED }
}

internal enum class StoredStemModel(val directoryName: String) {
    SPLEETER(SPLEETER_MODEL_ID),
    LEGACY("mel-band-roformer-kj-60cb6b4"),
}

internal data class StemModelStorage(
    val bytes: Map<StoredStemModel, Long>,
    val busy: Boolean,
)

internal data class StemCompression(
    val running: Boolean,
    val total: Int = 0,
    val compressed: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
)

internal enum class StemModelInstallStage { DOWNLOADING, EXTRACTING, INSTALLING, CANCELLING }

internal sealed interface StemModelInstall {
    data object Idle : StemModelInstall
    data class Running(val stage: StemModelInstallStage, val progress: Float? = null) : StemModelInstall
    data class Failed(val failure: StemModelInstallFailure) : StemModelInstall
}

@Singleton
class StemSeparation @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
    private val player: DualPlayerEngine,
    private val installer: StemModelInstaller,
) {
    private data class Model(val name: String, val bytes: Long)

    private val models = listOf(
        Model("vocals.fp16.onnx", 19_681_017),
        Model("accompaniment.fp16.onnx", 19_681_024),
    )
    private val store = StemStore(File(context.noBackupFilesDir, "stems"))
    private val lock = Any()
    private val revision = MutableStateFlow(0)
    private val task = MutableStateFlow<StemTask?>(null)
    private val failedTasks = MutableStateFlow<Map<String, StemTask>>(emptyMap())
    private var job: Job? = null
    private var compressionJob: Job? = null
    private val compression = MutableStateFlow<StemCompression?>(null)
    internal val compressionState = compression.asStateFlow()

    private val install = MutableStateFlow<StemModelInstall>(StemModelInstall.Idle)
    private var installJob: Job? = null

    internal val modelInstall: StateFlow<StemModelInstall> = install.asStateFlow()

    internal val modelStorage = combine(
        revision.map {
            buildMap {
                for (model in StoredStemModel.entries) {
                    val files = modelDirectory(model).walkTopDown().filter(File::isFile).toList()
                    if (files.isNotEmpty()) put(model, files.sumOf(File::length))
                }
            }
        }.flowOn(Dispatchers.IO),
        task,
        install,
    ) { bytes, current, installing ->
        StemModelStorage(bytes, busy = current != null || installing is StemModelInstall.Running)
    }

    internal fun supports(song: Song): Boolean {
        val uri = Uri.parse(song.contentUriString)
        return !song.isBuiltIn && uri.scheme in setOf("content", "file") &&
            song.mimeType?.contains("midi", ignoreCase = true) != true &&
            !song.path.endsWith(".mid", ignoreCase = true) && !song.path.endsWith(".midi", ignoreCase = true)
    }

    internal fun observe(song: Song): Flow<StemSongState> {
        val files = revision.map {
            val supported = supports(song)
            val result = if (supported) runCatching { source(song) }.getOrNull()?.let(store::find) else null
            StemSongState(
                result = result,
                hasSavedTracks = supported && (result != null || store.hasSavedTracks(song.contentUriString)),
                modelInstalled = modelsReady(),
            )
        }.flowOn(Dispatchers.IO)
        return combine(files, task, failedTasks) { state, current, failures ->
            state.copy(
                task = current?.takeIf { it.uri == song.contentUriString } ?: failures[song.contentUriString],
                anotherSongRunning = current != null && current.uri != song.contentUriString,
            )
        }
    }

    internal fun observeSongsWithVocals(songs: List<Song>): Flow<List<Song>> = revision.map {
        songs.distinctBy(Song::id).filter { song ->
            currentCoroutineContext().ensureActive()
            supports(song) && store.hasSavedTracks(song.contentUriString) &&
                runCatching { source(song) }.getOrNull()?.let(store::find) != null
        }
    }.flowOn(Dispatchers.IO)

    internal suspend fun <T> withSavedVocals(song: Song, read: suspend (File) -> T): T = withContext(Dispatchers.IO) {
        val source = source(song)
        val (vocals, lease) = synchronized(stemWriteLock) {
            val file = store.find(source)?.vocals ?: throw IOException("Saved vocals are unavailable")
            file to retainStemFiles(file)
        }
        lease.use { read(vocals) }
    }

    internal fun start(song: Song, modelFolder: Uri? = null): Boolean = synchronized(lock) {
        if (!supports(song) || job != null || compressionJob?.isActive == true || installJob?.isActive == true) return false
        val installed = modelsReady()
        if (!installed && modelFolder == null) return false
        val uri = song.contentUriString
        val work = scope.launch(start = CoroutineStart.LAZY) {
            var output: StemOutput? = null
            var published = false
            var failure: StemTask? = null
            val coroutine = currentCoroutineContext()
            val checkCancellation = { coroutine.ensureActive() }
            val started = TimeSource.Monotonic.markNow()
            try {
                val source = source(song)
                // A just-replaced generation remains selectable until the new result reaches the UI.
                prune(source)
                if (!installed) {
                    importModels(requireNotNull(modelFolder), checkCancellation) { progress ->
                        updateProgress(StemStage.IMPORTING, progress)
                    }
                    revision.update { it + 1 }
                }
                updateProgress(StemStage.DECODING)
                output = store.createOutput(source)
                val decodedFile = File(output.directory, "input.pcm")
                val pcm = RhythmPcmDecoder.decodeToFile(
                    context, MediaItemBuilder.playbackUri(song), song.mimeType, decodedFile, checkCancellation,
                )
                updateProgress(StemStage.LOADING_MODEL)
                val modelFiles = models.map { File(modelDirectory(), it.name) }
                val onModelLoaded = { updateProgress(StemStage.SEPARATING) }
                val onProgress: (Float) -> Unit = { progress ->
                    if (progress >= 1f) updateProgress(StemStage.SAVING)
                    else updateProgress(StemStage.SEPARATING, progress)
                }
                val frames = inference.separate(pcm, modelFiles, output.vocals, output.accompaniment, onProgress, onModelLoaded)
                if (!decodedFile.delete()) throw IOException("Cannot remove intermediate PCM")
                check(source == source(song)) { "The source audio changed during separation" }
                val packed = if (mp3StorageAvailable) {
                    try {
                        compressStemPair(StemResult(output.vocals, output.accompaniment, frames), output.directory, checkCancellation)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        output.directory.listFiles { file -> file.extension == "mp3" }?.forEach(File::delete)
                        Timber.w(error, "Could not compress stems. Keeping WAV files")
                        null
                    }
                } else null
                synchronized(lock) {
                    checkCancellation()
                    store.publish(source, packed?.output ?: output, frames, packed?.originalHashes.orEmpty())
                    published = true
                    if (packed != null) {
                        output.vocals.delete()
                        output.accompaniment.delete()
                    }
                }
                Timber.d("Separated with %s on CPU in %s (%d frames, %s)",
                    SPLEETER_MODEL_ID, started.elapsedNow(), frames, spleeterSegmentation)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failure = StemTask(uri, StemStage.FAILED,
                    engineConnectionFailed = error is InferenceEngineConnectionFailed)
                Timber.w(error, "Stem separation failed: %s", SPLEETER_MODEL_ID)
            } finally {
                if (!published) output?.directory?.deleteRecursively()
                revision.update { it + 1 }
                synchronized(lock) {
                    failure?.let { failed -> failedTasks.update { it + (uri to failed) } }
                }
            }
        }
        job = work
        failedTasks.update { it - uri }
        task.value = StemTask(uri, if (installed) StemStage.DECODING else StemStage.IMPORTING)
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

    internal fun compressSavedTracks(): Boolean = synchronized(lock) {
        if (job != null || compressionJob?.isActive == true || !mp3StorageAvailable) return false
        compression.value = StemCompression(running = true)
        compressionJob = scope.launch(Dispatchers.IO) {
            val job = currentCoroutineContext()
            var progress = StemCompression(running = true)
            try {
                val manifests = store.savedWaveManifests()
                progress = progress.copy(total = manifests.size)
                compression.value = progress
                for (manifest in manifests) {
                    job.ensureActive()
                    progress = try {
                        val changed = store.compressSaved(manifest, ::playingStemDirectory, job::ensureActive)
                        if (changed) {
                            revision.update { it + 1 }
                            progress.copy(compressed = progress.compressed + 1)
                        } else progress.copy(skipped = progress.skipped + 1)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Timber.w(error, "Could not compress saved stem generation")
                        progress.copy(failed = progress.failed + 1)
                    }
                    compression.value = progress
                }
            } finally {
                compression.value = progress.copy(running = false)
            }
        }
        true
    }

    internal fun cancelCompression() {
        synchronized(lock) { compressionJob?.cancel() }
    }

    internal fun isModelInstalled(): Boolean = modelsReady()

    private val inference by lazy { inferenceEntryPoint(context).inferenceClient() }

    internal suspend fun <T> withLyricVocalWav(
        source: StemSource,
        original: RhythmPcmFile,
        scratch: File,
        onDownload: (Float?) -> Unit,
        onSeparation: (Float?) -> Unit,
        action: suspend (File) -> T,
    ): T {
        val cached = synchronized(stemWriteLock) {
            store.find(source)?.vocals?.takeIf { it.extension == "wav" }?.let { it to retainStemFiles(it) }
        }
        if (cached != null) return cached.second.use { action(cached.first) }

        if (!modelsReady()) {
            val ownsDownload = downloadModel()
            check(ownsDownload || modelInstall.value is StemModelInstall.Running || modelsReady()) {
                "Spleeter is in use"
            }
            try {
                modelInstall.first { state ->
                    if (state is StemModelInstall.Running) onDownload(state.progress)
                    state !is StemModelInstall.Running
                }
                check(modelsReady()) { "Spleeter installation failed" }
            } catch (cancelled: CancellationException) {
                if (ownsDownload) cancelModelDownload()
                throw cancelled
            }
        }
        // Use the frame-exact WAV when the saved generation has lossy compression.
        val vocals = File(scratch, "vocals.wav")
        val backing = File(scratch, "backing.wav")
        val weights = models.map { File(modelDirectory(), it.name) }
        onSeparation(null)
        inference.separate(original, weights, vocals, backing, onSeparation, {})
        backing.delete()
        return action(vocals)
    }

    /**
     * Downloads and installs the Spleeter weights into app storage. Refused while a separation
     * or another install is running; cancelling removes every temporary file.
     */
    internal fun downloadModel(): Boolean = synchronized(lock) {
        if (job != null || installJob?.isActive == true) return false
        val work = scope.launch(start = CoroutineStart.LAZY) {
            var extracted: File? = null
            val coroutine = currentCoroutineContext()
            val checkCancellation = { coroutine.ensureActive() }
            try {
                updateInstall(StemModelInstallStage.DOWNLOADING, 0f)
                installer.requireFreeSpace()
                extracted = installer.fetchModels(
                    names = models.map { it.name },
                    expectedBytes = models.map { it.bytes },
                    checkCancellation = checkCancellation,
                    onDownload = { progress -> updateInstall(StemModelInstallStage.DOWNLOADING, progress) },
                    onExtract = { progress -> updateInstall(StemModelInstallStage.EXTRACTING, progress) },
                )
                val source = requireNotNull(extracted)
                updateInstall(StemModelInstallStage.INSTALLING)
                installModels(
                    openModel = { name -> File(source, name).takeIf(File::isFile)?.inputStream() },
                    checkCancellation = checkCancellation,
                ) { progress -> updateInstall(StemModelInstallStage.INSTALLING, progress) }
                revision.update { it + 1 }
                synchronized(lock) { if (installJob === coroutine[Job]) installJob = null }
                install.value = StemModelInstall.Idle
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                coroutine.ensureActive()
                val failure = when (error) {
                    is StemModelInstallException -> error.failure
                    is IllegalStateException -> StemModelInstallFailure.MISMATCH
                    else -> StemModelInstallFailure.UNKNOWN
                }
                Timber.w(error, "Stem model download failed: %s", failure)
                synchronized(lock) { if (installJob === coroutine[Job]) installJob = null }
                install.value = StemModelInstall.Failed(failure)
            } finally {
                extracted?.deleteRecursively()
            }
        }
        installJob = work
        work.invokeOnCompletion {
            synchronized(lock) {
                if (installJob === work) {
                    installJob = null
                    install.value = StemModelInstall.Idle
                }
            }
        }
        work.start()
        true
    }

    internal fun cancelModelDownload() {
        synchronized(lock) {
            val running = installJob ?: return
            if (!running.isActive) return
            val current = install.value
            if (current is StemModelInstall.Running) {
                install.value = current.copy(stage = StemModelInstallStage.CANCELLING, progress = null)
            }
            installer.cancel()
            running.cancel()
        }
    }

    /** Clears a previous failure so a reopened dialog starts from a clean state. */
    internal fun resetModelInstall() {
        synchronized(lock) {
            if (installJob?.isActive == true) return
            install.value = StemModelInstall.Idle
        }
    }

    private fun updateInstall(stage: StemModelInstallStage, progress: Float? = null) {
        install.update { current ->
            if (current is StemModelInstall.Running && current.stage == StemModelInstallStage.CANCELLING) {
                current
            } else {
                StemModelInstall.Running(stage, progress)
            }
        }
    }

    internal suspend fun removeModel(model: StoredStemModel): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (job != null || installJob?.isActive == true) return@synchronized false
            val removed = modelDirectory(model).deleteRecursively()
            revision.update { it + 1 }
            removed
        }
    }

    internal suspend fun remove(song: Song): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (job != null && task.value?.uri == song.contentUriString) return@synchronized false
            val removed = runCatching { store.remove(song.contentUriString) }.getOrDefault(false)
            if (removed) failedTasks.update { it - song.contentUriString }
            revision.update { it + 1 }
            removed
        }
    }

    private fun updateProgress(stage: StemStage, progress: Float? = null) {
        task.update { current ->
            if (current?.stage == StemStage.CANCELLING) current else current?.copy(stage = stage, progress = progress)
        }
    }

    internal fun source(song: Song): StemSource {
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

    private fun modelDirectory(model: StoredStemModel = StoredStemModel.SPLEETER) =
        File(context.noBackupFilesDir, "models/${model.directoryName}")

    private fun modelsReady() = models.all {
        File(modelDirectory(), it.name).length() == it.bytes
    }

    private fun prune(source: StemSource) {
        store.prune(source, playingStemDirectory())
    }

    private fun playingStemDirectory() = player.activeStemUri.value?.path?.let(::File)?.parentFile

    private fun importModels(folder: Uri, checkCancellation: () -> Unit, onProgress: (Float) -> Unit) {
        val files = requireNotNull(DocumentFile.fromTreeUri(context, folder)).listFiles().associateBy { it.name }
        installModels(
            openModel = { name -> files[name]?.let { context.contentResolver.openInputStream(it.uri) } },
            checkCancellation = checkCancellation,
            onProgress = onProgress,
        )
    }

    /**
     * Single verification and installation path for both sources: the folder the user picks and
     * the archive this app downloads. [openModel] only supplies bytes for one weight by name.
     */
    private fun installModels(
        openModel: (String) -> InputStream?,
        checkCancellation: () -> Unit,
        onProgress: (Float) -> Unit,
    ) {
        val modelDirectory = modelDirectory()
        check(modelDirectory.isDirectory || modelDirectory.mkdirs())
        val staging = Files.createTempDirectory(modelDirectory.toPath(), "import-").toFile()
        try {
            val total = models.sumOf { it.bytes }
            var copied = 0L
            for ((model, expectedHash) in models.zip(spleeterWeightsSha256)) {
                val input = requireNotNull(openModel(model.name)) { "Missing ${model.name}" }
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                input.use { stream ->
                    File(staging, model.name).outputStream().buffered().use { output ->
                        val buffer = ByteArray(65_536)
                        while (true) {
                            checkCancellation()
                            val count = stream.read(buffer)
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
