package com.pisces312.piscesplayer.data.chords

import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.repository.MusicRepository
import io.github.pisces312.music.score.ChordKey
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber

internal data class ChordMatch(val song: Song, val clip: ChordClip, val key: ChordKey?)

internal data class ChordMatchResults(
    val matches: List<ChordMatch>,
    val analyzed: Int,
    val total: Int,
    val analysisFailures: Int,
)

internal class ChordMatchRepository @Inject constructor(
    private val music: MusicRepository,
    private val chords: ChordRepository,
) {
    suspend fun search(
        anchor: Song,
        query: ChordClip,
        analyzeSongIds: Set<String>,
        onAnalysisProgress: (completed: Int, total: Int) -> Unit,
    ): ChordMatchResults = withContext(Dispatchers.IO) {
        val songs = music.getAllSongsOnce().filter { song ->
            song.id != anchor.id && song.contentUriString != anchor.contentUriString &&
                song.id.toLongOrNull() != null && chords.supports(song)
        }.distinctBy(Song::id)
        val matches = mutableListOf<ChordMatch>()
        val analysisTotal = songs.count { it.id in analyzeSongIds }
        var analyzed = 0
        var completed = 0
        var failures = 0

        if (analyzeSongIds.isNotEmpty()) onAnalysisProgress(completed, analysisTotal)
        for (song in songs) {
            ensureActive()
            val analyze = song.id in analyzeSongIds
            val timeline = try {
                chords.loadSavedTimeline(song) ?: if (analyze) {
                    chords.load(song, analyzeEmpty = true).versions.active?.result?.timeline
                } else null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (analyze) {
                    failures++
                    Timber.w(error, "Could not analyze song for chord matching")
                }
                null
            }
            if (analyze) onAnalysisProgress(++completed, analysisTotal)
            if (timeline == null) continue
            analyzed++
            timeline.findChordMatch(query)?.let { matches += ChordMatch(song, it, timeline.key) }
        }
        ChordMatchResults(matches.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.song.title }), analyzed, songs.size, failures)
    }
}
