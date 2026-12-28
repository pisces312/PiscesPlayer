package com.pisces312.piscesplayer.data.lyrics

import android.content.Context
import android.net.Uri
import com.pisces312.piscesplayer.data.database.LYRICS_REVIEW_SOURCE
import com.pisces312.piscesplayer.data.database.LyricsDao
import com.pisces312.piscesplayer.data.database.LyricsEntity
import com.pisces312.piscesplayer.data.model.Lyrics
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.repository.LyricsRepository
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.di.AppScope
import com.pisces312.piscesplayer.inference.InferenceClient
import com.pisces312.piscesplayer.utils.LyricsUtils
import com.pisces312.piscesplayer.utils.MediaItemBuilder
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber

internal enum class LyricReviewStage {
    DOWNLOAD_ASR, IMPORT_ASR, DECODING, DOWNLOAD_STEMS, SEPARATING, RECOGNIZING,
    READY, NO_LYRICS, FAILED, MODEL_IMPORT_FAILED,
}

internal data class LyricReviewWork(val id: String, val stage: LyricReviewStage, val progress: Float? = null) {
    val running: Boolean get() = stage < LyricReviewStage.READY
}

@Serializable
internal data class LyricRevision(val content: String, val synced: Boolean, val source: String?) {
    fun entity(id: Long) = LyricsEntity(id, content, synced, source)
}

@Serializable
internal data class LyricReviewDraft(
    val uri: String,
    val size: Long,
    val modified: Long,
    val offsetMs: Int,
    val before: LyricRevision?,
    val original: List<LyricDraftLine>,
    val generated: List<LyricDraftLine>,
    val applied: LyricRevision? = null,
)

@Singleton
class LyricReview @Inject internal constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
    private val models: LyricModels,
    private val stems: StemSeparation,
    private val inference: InferenceClient,
    private val lyrics: LyricsRepository,
    private val dao: LyricsDao,
) {
    private val lock = Any()
    private var task: Job? = null
    private val storage = Mutex()
    private val drafts = File(context.noBackupFilesDir, "lyrics-review")
    private val _work = MutableStateFlow<LyricReviewWork?>(null)
    internal val work = _work.asStateFlow()

    internal fun supports(song: Song) = song.id.toLongOrNull() != null && stems.supports(song)
    internal fun needsModel() = !models.isInstalled()

    internal fun start(
        song: Song,
        shown: Lyrics?,
        offsetMs: Int,
        language: String,
        modelFolder: Uri? = null,
    ): Boolean = synchronized(lock) {
        if (!supports(song) || task?.isCompleted == false) return false
        val id = song.id.toLong()
        val preparation = if (modelFolder == null) LyricReviewStage.DOWNLOAD_ASR else LyricReviewStage.IMPORT_ASR
        val initialStage = if (needsModel()) preparation else LyricReviewStage.DECODING
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            fun progress(stage: LyricReviewStage, value: Float? = null) {
                _work.value = LyricReviewWork(song.id, stage, value)
            }
            var scratch: File? = null
            try {
                models.install(modelFolder) { progress(preparation, it) }
                progress(LyricReviewStage.DECODING)
                val source = stems.source(song)
                val stored = lyrics.getStoredLyrics(song)
                val before = dao.getLyrics(id)?.revision()
                val original = (before?.let { LyricsUtils.parseLyrics(it.content) } ?: stored?.first ?: shown)
                    .toReviewLines(offsetMs)
                val directory = Files.createTempDirectory(context.cacheDir.toPath(), "lyrics-review-").toFile()
                scratch = directory
                val pcm = RhythmPcmDecoder.decodeToFile(context, MediaItemBuilder.playbackUri(song), song.mimeType,
                    File(directory, "original.pcm"), checkCancellation = { ensureActive() })
                val lines = stems.withLyricVocalWav(source, pcm, directory,
                    onDownload = { progress(LyricReviewStage.DOWNLOAD_STEMS, it) },
                    onSeparation = { progress(LyricReviewStage.SEPARATING, it) },
                ) { vocals ->
                    progress(LyricReviewStage.RECOGNIZING)
                    inference.lyrics(pcm, vocals, language) { progress(LyricReviewStage.RECOGNIZING, it) }
                }
                val generated = lines.filter { (it.timeMs ?: -1) in 0L..song.duration }
                check(stems.source(song) == source) { "Lyrics audio source changed" }
                if (generated.isEmpty()) {
                    progress(LyricReviewStage.NO_LYRICS)
                } else {
                    storage.withLock {
                        ensureActive()
                        write(id, LyricReviewDraft(source.uri, source.size, source.modified, offsetMs, before, original, generated))
                    }
                    progress(LyricReviewStage.READY)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Offline lyrics generation failed")
                progress(if (_work.value?.stage == LyricReviewStage.IMPORT_ASR) LyricReviewStage.MODEL_IMPORT_FAILED
                    else LyricReviewStage.FAILED)
            } finally {
                scratch?.deleteRecursively()
            }
        }
        task = job
        _work.value = LyricReviewWork(song.id, initialStage)
        job.invokeOnCompletion { failure ->
            synchronized(lock) {
                if (task === job && failure is CancellationException) _work.value = null
            }
        }
        job.start()
        true
    }

    internal fun cancel(song: Song) = synchronized(lock) {
        if (_work.value?.id == song.id && _work.value?.running == true) task?.cancel()
    }

    internal suspend fun load(song: Song): LyricReviewDraft? = withContext(Dispatchers.IO) {
        storage.withLock {
            val id = song.id.toLongOrNull() ?: return@withLock null
            val draft = read(id) ?: return@withLock null
            if (!matches(song, draft)) return@withLock null
            val stored = dao.getLyrics(id)?.revision()
            if (draft.applied != null && stored == draft.before) {
                // Recover an interrupted apply or restore.
                draft.copy(applied = null).also { write(id, it) }
            } else draft
        }
    }

    internal suspend fun apply(song: Song, draft: LyricReviewDraft, lines: List<LyricDraftLine>, offsetMs: Int): Boolean =
        withContext(Dispatchers.IO) {
            storage.withLock {
                val id = song.id.toLong()
                if (read(id) != draft || draft.applied != null || offsetMs != draft.offsetMs || !matches(song, draft)) {
                    return@withLock false
                }
                val content = encodeLyricReview(lines, offsetMs) ?: return@withLock false
                val revision = LyricRevision(content, lines.all { it.timeMs != null }, LYRICS_REVIEW_SOURCE)
                withContext(NonCancellable) {
                    write(id, draft.copy(applied = revision))
                    if (!dao.replaceReviewedLyrics(id, draft.before?.entity(id), revision.entity(id))) {
                        write(id, draft)
                        false
                    } else {
                        lyrics.clearCache()
                        true
                    }
                }
            }
        }

    internal suspend fun restore(song: Song, draft: LyricReviewDraft): Boolean = withContext(Dispatchers.IO) {
        storage.withLock {
            val id = song.id.toLong()
            val applied = draft.applied ?: return@withLock false
            if (read(id) != draft || !matches(song, draft)) return@withLock false
            withContext(NonCancellable) {
                if (!dao.replaceReviewedLyrics(id, applied.entity(id), draft.before?.entity(id))) false
                else {
                    write(id, draft.copy(applied = null))
                    lyrics.clearCache()
                    true
                }
            }
        }
    }

    private fun matches(song: Song, draft: LyricReviewDraft): Boolean {
        val source = stems.source(song)
        return source.uri == draft.uri && source.size == draft.size && source.modified == draft.modified
    }

    private fun read(id: Long): LyricReviewDraft? {
        val file = File(drafts, "$id.json")
        return if (file.isFile) Json.decodeFromString<LyricReviewDraft>(file.readText()) else null
    }

    private fun write(id: Long, draft: LyricReviewDraft) {
        Files.createDirectories(drafts.toPath())
        val temp = Files.createTempFile(drafts.toPath(), "$id-", ".part").toFile()
        try {
            temp.writeText(Json.encodeToString(LyricReviewDraft.serializer(), draft))
            Files.move(temp.toPath(), File(drafts, "$id.json").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}

private fun LyricsEntity.revision() = LyricRevision(content, isSynced, source)

internal fun encodeLyricReview(lines: List<LyricDraftLine>, offsetMs: Int): String? {
    if (lines.none { it.text.isNotBlank() } || lines.any { '\n' in it.text || '\r' in it.text }) return null
    if (lines.none { it.timeMs != null }) return lines.joinToString("\n") { it.text }
    if (lines.any { it.timeMs == null }) return null
    val timed = lines.map { line -> (requireNotNull(line.timeMs).toLong() + offsetMs) to line.text }
    if (timed.any { (ms, _) -> ms !in 0 until 6_000_000L }) return null
    return timed.sortedBy { it.first }.joinToString("\n") { (ms, text) ->
        String.format(Locale.ROOT, "[%02d:%02d.%03d]%s", ms / 60_000, ms / 1000 % 60, ms % 1000, text)
    }
}
