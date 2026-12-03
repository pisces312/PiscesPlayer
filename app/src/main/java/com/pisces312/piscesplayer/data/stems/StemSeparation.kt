package com.pisces312.piscesplayer.data.stems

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
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

internal enum class StemStage { IMPORTING, DECODING, SEPARATING, SAVING, CANCELLING, FAILED }

internal data class StemTask(val uri: String, val stage: StemStage, val progress: Float? = null)

internal data class StemSongState(
    val result: StemResult? = null,
    val task: StemTask? = null,
    val anotherSongRunning: Boolean = false,
    val modelsReady: Boolean = false,
)

@Singleton
class StemSeparation @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
    private val player: DualPlayerEngine,
) {
    private data class Model(val name: String, val bytes: Long, val sha256: String)

    private val models = listOf(
        Model("vocals.fp16.onnx", 19_681_017, "24cef84aedcd1fe87c0b743ef3370ad34dc1fabf6c9014d6128a75a538c7b668"),
        Model("accompaniment.fp16.onnx", 19_681_024, "d14cea55793cc531a5875f5f4da08207d1c5ab9292e8e0099a104eecb014fcc0"),
    )
    private val modelDirectory = File(context.noBackupFilesDir, "models/$STEM_MODEL_VERSION")
    private val store = StemStore(File(context.noBackupFilesDir, "stems"))
    private val lock = Any()
    private val revision = MutableStateFlow(0)
    private val task = MutableStateFlow<StemTask?>(null)
    private var job: Job? = null

    internal fun supports(song: Song): Boolean {
        val uri = Uri.parse(song.contentUriString)
        return !song.isBuiltIn && uri.scheme in setOf("content", "file") &&
            song.mimeType?.contains("midi", ignoreCase = true) != true &&
            !song.path.endsWith(".mid", ignoreCase = true) && !song.path.endsWith(".midi", ignoreCase = true)
    }

    internal fun observe(song: Song): Flow<StemSongState> {
        val files = revision.map {
            val result = if (supports(song)) runCatching { store.find(source(song)) }.getOrNull() else null
            StemSongState(result = result, modelsReady = modelsReady())
        }.flowOn(Dispatchers.IO)
        return combine(files, task) { state, current ->
            state.copy(
                task = current?.takeIf { it.uri == song.contentUriString },
                anotherSongRunning = current != null && current.uri != song.contentUriString && current.stage != StemStage.FAILED,
            )
        }
    }

    internal fun start(song: Song, modelFolder: Uri? = null): Boolean = synchronized(lock) {
        if (!supports(song) || job != null) return false
        val uri = song.contentUriString
        val work = scope.launch(start = CoroutineStart.LAZY) {
            var output: StemOutput? = null
            var published = false
            var failed = false
            val coroutine = currentCoroutineContext()
            val checkCancellation = { coroutine.ensureActive() }
            try {
                val source = source(song)
                prune(source)
                if (!modelsReady()) {
                    importModels(requireNotNull(modelFolder), checkCancellation) { progress ->
                        updateProgress(uri, StemStage.IMPORTING, progress)
                    }
                    revision.update { it + 1 }
                }
                updateProgress(uri, StemStage.DECODING)
                output = store.createOutput(source)
                val decodedFile = File(output.directory, "input.pcm")
                val pcm = RhythmPcmDecoder.decodeToFile(
                    context, MediaItemBuilder.playbackUri(song), song.mimeType, decodedFile, checkCancellation,
                )
                updateProgress(uri, StemStage.SEPARATING, 0f)
                val frames = separateStems(
                    pcm = pcm,
                    vocalsModel = File(modelDirectory, models[0].name),
                    accompanimentModel = File(modelDirectory, models[1].name),
                    vocalsWav = output.vocals,
                    accompanimentWav = output.accompaniment,
                    checkCancellation = checkCancellation,
                    onProgress = { progress ->
                        if (progress >= 1f) updateProgress(uri, StemStage.SAVING)
                        else updateProgress(uri, StemStage.SEPARATING, progress)
                    },
                )
                if (!decodedFile.delete()) throw IOException("Cannot remove intermediate PCM")
                check(source == source(song)) { "The source audio changed during separation" }
                synchronized(lock) {
                    checkCancellation()
                    store.publish(source, output, frames)
                    published = true
                    task.value = null
                }
                prune(source)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failed = true
                Timber.w(error, "Stem separation failed")
            } finally {
                if (!published) output?.directory?.deleteRecursively()
                revision.update { it + 1 }
                synchronized(lock) {
                    task.value = if (failed) StemTask(uri, StemStage.FAILED) else null
                }
            }
        }
        job = work
        task.value = StemTask(uri, if (modelsReady()) StemStage.DECODING else StemStage.IMPORTING)
        work.invokeOnCompletion {
            synchronized(lock) {
                if (job == work) {
                    job = null
                    if (task.value?.stage != StemStage.FAILED) task.value = null
                }
            }
        }
        work.start()
        true
    }

    internal fun cancel(song: Song) {
        synchronized(lock) {
            val running = task.value ?: return
            if (running.uri != song.contentUriString || running.stage == StemStage.FAILED) return
            task.value = running.copy(stage = StemStage.CANCELLING)
            job?.cancel()
        }
    }

    internal suspend fun remove(song: Song): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (job != null && task.value?.uri == song.contentUriString) return@synchronized false
            val removed = runCatching { store.remove(source(song)) }.getOrDefault(false)
            if (removed) revision.update { it + 1 }
            removed
        }
    }

    private fun updateProgress(uri: String, stage: StemStage, progress: Float? = null) {
        task.update { current ->
            if (current?.stage == StemStage.CANCELLING) current else StemTask(uri, stage, progress)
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

    private fun modelsReady() = models.all { File(modelDirectory, it.name).length() == it.bytes }

    private fun prune(source: StemSource) {
        val playingDirectory = player.activeStemUri.value?.path?.let(::File)?.parentFile
        store.prune(source, playingDirectory)
    }

    private fun importModels(folder: Uri, checkCancellation: () -> Unit, onProgress: (Float) -> Unit) {
        val files = requireNotNull(DocumentFile.fromTreeUri(context, folder)).listFiles().associateBy { it.name }
        check(modelDirectory.isDirectory || modelDirectory.mkdirs())
        val staging = Files.createTempDirectory(modelDirectory.toPath(), "import-").toFile()
        try {
            val total = models.sumOf { it.bytes }
            var copied = 0L
            for (model in models) {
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
                check(size == model.bytes && digest.digest().stemHex() == model.sha256) {
                    "Unexpected Spleeter model: ${model.name}"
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
