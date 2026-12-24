package com.pisces312.piscesplayer.data.chords

import android.content.Context
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.repository.MusicRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber

internal data class MedleyClip(val song: Song, val range: MedleyRange) {
    val key get() = song.contentUriString
}

internal data class MedleySuggestion(val clip: MedleyClip, val durationDifference: Long, val keyDistance: Int)

internal data class MedleySuggestions(val clips: List<MedleyClip>, val analyzed: Int, val total: Int)

@Serializable
internal data class SavedMedleyClip(val uri: String, val startMs: Long, val endMs: Long)

@Serializable
internal data class SavedMedley(
    val id: String,
    val name: String,
    val clips: List<SavedMedleyClip>,
    val preferredMethod: ChordAnalysisMethod? = null,
)

internal class MedleyRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val music: MusicRepository,
    private val chords: ChordRepository,
) {
    private val directory = File(context.filesDir, "song-medleys")

    suspend fun songs() = music.getAllSongsOnce().filter(chords::supports)
        .distinctBy(Song::contentUriString)

    suspend fun timeline(song: Song, preferred: ChordAnalysisMethod?): ChordTimeline? =
        chords.loadSavedTimeline(song, preferred)
            ?: chords.load(song, analyzeEmpty = true).versions.timelineFor(preferred)

    suspend fun savedTimeline(song: Song, preferred: ChordAnalysisMethod?): ChordTimeline? =
        chords.loadSavedTimeline(song, preferred)

    suspend fun suggestions(
        song: Song,
        timeline: ChordTimeline,
        range: MedleyRange,
        preferred: ChordAnalysisMethod?,
    ): MedleySuggestions? = withContext(Dispatchers.IO) {
        val phrase = timeline.medleyPhrase(range) ?: return@withContext null
        val others = music.getAllSongsOnce().chordLibrarySongs(chords::supports)
            .filter { it.contentUriString != song.contentUriString }
        var analyzed = 0
        val matches = mutableListOf<MedleySuggestion>()
        for (other in others) {
            ensureActive()
            val candidate = try {
                chords.loadSavedTimeline(other, preferred)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not read cached chords for medley")
                null
            } ?: continue
            analyzed++
            val hit = candidate.findMedleyPhrase(phrase) ?: continue
            val rootDistance = kotlin.math.abs(hit.symbols.first().root - phrase.symbols.first().root)
            matches += MedleySuggestion(
                MedleyClip(other, hit.range),
                kotlin.math.abs(hit.range.durationMs - range.durationMs),
                minOf(rootDistance, 12 - rootDistance),
            )
        }
        val sorted = matches.sortedWith(compareBy<MedleySuggestion> { it.keyDistance }
            .thenBy { it.durationDifference }.thenBy { it.clip.song.title })
        MedleySuggestions(sorted.map(MedleySuggestion::clip), analyzed, others.size)
    }

    suspend fun saved(): List<SavedMedley> = withContext(Dispatchers.IO) {
        directory.listFiles { file -> file.extension == "json" }.orEmpty()
            .sortedByDescending(File::lastModified)
            .mapNotNull { file ->
                try {
                    Json.decodeFromString<SavedMedley>(file.readText()).takeIf { it.id == file.nameWithoutExtension }
                } catch (error: Exception) {
                    Timber.w(error, "Could not read saved medley")
                    null
                }
            }
    }

    suspend fun save(
        id: String?,
        name: String,
        clips: List<MedleyClip>,
        preferred: ChordAnalysisMethod?,
    ): SavedMedley = withContext(Dispatchers.IO) {
        val safeId = id?.let { UUID.fromString(it).toString() } ?: UUID.randomUUID().toString()
        val medley = SavedMedley(safeId, name, clips.map { clip ->
            SavedMedleyClip(clip.key, clip.range.startMs, clip.range.endMs)
        }, preferred)
        Files.createDirectories(directory.toPath())
        val temp = Files.createTempFile(directory.toPath(), "medley-", ".tmp")
        try {
            temp.toFile().writeText(Json.encodeToString(medley))
            ensureActive()
            Files.move(
                temp, File(directory, "$safeId.json").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            Files.deleteIfExists(temp)
        }
        medley
    }
}
