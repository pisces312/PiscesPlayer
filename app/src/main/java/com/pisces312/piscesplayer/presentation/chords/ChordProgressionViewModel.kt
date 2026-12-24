package com.pisces312.piscesplayer.presentation.chords

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.chords.ChordAnalysisSettings
import com.pisces312.piscesplayer.data.chords.ChordAudioTooLong
import com.pisces312.piscesplayer.data.chords.ChordClip
import com.pisces312.piscesplayer.data.chords.ChordLibraryAnalysis
import com.pisces312.piscesplayer.data.chords.ChordMatchRepository
import com.pisces312.piscesplayer.data.chords.ChordMatchResults
import com.pisces312.piscesplayer.data.chords.ChordRepository
import com.pisces312.piscesplayer.data.chords.ChordVersionData
import com.pisces312.piscesplayer.data.chords.SongChords
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.preferences.PlaylistPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.pisces312.music.score.ChordSymbol
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

internal enum class ChordAnalysisFailure { AUDIO_TOO_LONG, ANALYSIS_FAILED }

internal sealed interface ChordProgressionState {
    data object Loading : ChordProgressionState
    data object Failed : ChordProgressionState
    data object AudioTooLong : ChordProgressionState
    data class Ready(
        val chords: SongChords,
        val draft: ChordVersionData? = null,
        val analyzing: Boolean = false,
        val saving: Boolean = false,
        val saveFailed: Boolean = false,
        val analysisFailure: ChordAnalysisFailure? = null,
    ) : ChordProgressionState {
        val result get() = draft ?: chords.versions.active?.result
    }
}

internal data class ChordSearchState(
    val query: ChordClip,
    val results: ChordMatchResults? = null,
    val selected: Set<String> = emptySet(),
    val searching: Boolean = true,
    val analysisProgress: Pair<Int, Int>? = null,
    val searchFailed: Boolean = false,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val saved: Boolean = false,
)

@HiltViewModel
internal class ChordProgressionViewModel @Inject constructor(
    private val repository: ChordRepository,
    private val matches: ChordMatchRepository,
    private val playlists: PlaylistPreferencesRepository,
    val libraryAnalysis: ChordLibraryAnalysis,
) : ViewModel() {
    private val mutableState = MutableStateFlow<ChordProgressionState>(ChordProgressionState.Loading)
    val state = mutableState.asStateFlow()
    private val mutableModelDownload = MutableStateFlow<Float?>(null)
    val modelDownload = mutableModelDownload.asStateFlow()
    private var task: Job? = null
    private var song: Song? = null
    private val mutableSearch = MutableStateFlow<ChordSearchState?>(null)
    val search = mutableSearch.asStateFlow()
    private var searchJob: Job? = null

    fun load(song: Song) {
        if (this.song?.contentUriString != song.contentUriString || this.song?.dateModified != song.dateModified) {
            searchJob?.cancel()
            mutableSearch.value = null
        }
        task?.cancel()
        this.song = song
        mutableState.value = ChordProgressionState.Loading
        task = viewModelScope.launch {
            try {
                mutableState.value = ChordProgressionState.Ready(repository.open(song))
            } catch (_: ChordAudioTooLong) {
                mutableState.value = ChordProgressionState.AudioTooLong
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Chord analysis failed")
                mutableState.value = ChordProgressionState.Failed
            }
        }
    }

    fun findMatches(query: ChordClip) {
        if (mutableSearch.value != null) return
        runSearch(ChordSearchState(query))
    }

    fun refreshMatches(analyzeSongIds: Set<String> = emptySet()) {
        val previous = mutableSearch.value ?: return
        if (!previous.searching && !previous.saving) runSearch(previous, analyzeSongIds)
    }

    private fun runSearch(previous: ChordSearchState, analyzeSongIds: Set<String> = emptySet()) {
        val anchor = song ?: return
        mutableSearch.value = previous.copy(searching = true, searchFailed = false, analysisProgress = null)
        searchJob = viewModelScope.launch {
            try {
                val result = matches.search(anchor, previous.query, analyzeSongIds) { completed, total ->
                    mutableSearch.update { current ->
                        if (current?.query === previous.query && current.searching) {
                            current.copy(analysisProgress = completed to total)
                        } else current
                    }
                }
                val excluded = previous.results?.matches.orEmpty().map { it.song.id }.toSet() - previous.selected
                mutableSearch.value = previous.copy(
                    results = result,
                    selected = result.matches.map { it.song.id }.toSet() - excluded,
                    searching = false,
                    searchFailed = false,
                    saveFailed = false,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Chord match search failed")
                mutableSearch.value = previous.copy(searching = false, searchFailed = true)
            }
        }
    }

    suspend fun analysisPlaylists() = playlists.userPlaylistsFlow.first()
        .filter { it.songIds.isNotEmpty() }

    fun updateMatchSelection(change: (Set<String>) -> Set<String>) {
        val current = mutableSearch.value ?: return
        if (!current.searching && !current.saving) {
            mutableSearch.value = current.copy(selected = change(current.selected), saveFailed = false)
        }
    }

    fun closeMatches() {
        if (mutableSearch.value?.saving == true) return
        searchJob?.cancel()
        mutableSearch.value = null
    }

    fun saveMatchPlaylist(name: String) {
        val current = mutableSearch.value ?: return
        if (current.searching || current.saving || current.saved || name.isBlank()) return
        val ids = current.results?.matches.orEmpty().map { it.song.id }.filter { it in current.selected }
        if (ids.isEmpty()) return
        mutableSearch.value = current.copy(saving = true, saveFailed = false)
        searchJob = viewModelScope.launch {
            try {
                playlists.createPlaylist(name = name.trim(), songIds = ids)
                mutableSearch.value = current.copy(saved = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not save chord match playlist")
                mutableSearch.value = current.copy(saveFailed = true)
            }
        }
    }

    fun hasChordMiniModel() = repository.hasChordMiniModel()

    fun refreshVersions() {
        val ready = mutableState.value as? ChordProgressionState.Ready ?: return
        val currentSong = song ?: return
        if (task?.isCompleted == false) return
        viewModelScope.launch {
            try {
                val latest = repository.open(currentSong)
                if (mutableState.value === ready && song == currentSong) {
                    mutableState.value = if (latest.source == ready.chords.source) ready.copy(chords = latest)
                        else ChordProgressionState.Ready(latest)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not refresh chord versions")
            }
        }
    }

    fun regenerate(settings: ChordAnalysisSettings, firstVersionName: String) {
        val ready = mutableState.value as? ChordProgressionState.Ready ?: return
        val song = song ?: return
        runTask(ready, analyzing = true) {
            val result = repository.generate(song, ready.chords.source, settings) {
                mutableModelDownload.value = it
            }
            if (ready.chords.versions.active == null) {
                val saved = repository.changeVersions(song, ready.chords.source) {
                    it.add(result, firstVersionName)
                }
                ChordProgressionState.Ready(saved)
            } else {
                ready.copy(draft = result, saveFailed = false, analysisFailure = null)
            }
        }
    }

    fun cancelAnalysis() {
        if ((mutableState.value as? ChordProgressionState.Ready)?.analyzing == true) task?.cancel()
    }

    fun discardDraft() {
        val ready = mutableState.value as? ChordProgressionState.Ready ?: return
        if (task?.isCompleted != false) mutableState.value = ready.copy(draft = null, saveFailed = false)
    }

    fun saveDraft(name: String) {
        val ready = mutableState.value as? ChordProgressionState.Ready ?: return
        val draft = ready.draft ?: return
        changeVersions { it.add(draft, name.trim()) }
    }

    fun correct(index: Int, startMs: Long, symbol: ChordSymbol) {
        val ready = mutableState.value as? ChordProgressionState.Ready ?: return
        val result = ready.result ?: return
        if (task?.isCompleted == false) return
        if (ready.draft != null) {
            mutableState.value = ready.copy(draft = result.copy(timeline = result.timeline.correct(index, startMs, symbol)))
        } else {
            val version = ready.chords.versions.active ?: return
            changeVersions { versions ->
                val latest = versions.entries.firstOrNull { it.id == version.id }?.result
                check(latest == result && versions.activeId == version.id)
                versions.update(version.id, result.copy(timeline = result.timeline.correct(index, startMs, symbol)))
            }
        }
    }

    fun changeVersions(change: (AnalysisVersions<ChordVersionData>) -> AnalysisVersions<ChordVersionData>) {
        val ready = mutableState.value as? ChordProgressionState.Ready ?: return
        val song = song ?: return
        runTask(ready, analyzing = false) {
            ChordProgressionState.Ready(repository.changeVersions(song, ready.chords.source, change))
        }
    }

    private fun runTask(
        ready: ChordProgressionState.Ready,
        analyzing: Boolean,
        action: suspend () -> ChordProgressionState.Ready,
    ) {
        if (task?.isCompleted == false) return
        val busy = ready.copy(analyzing = analyzing, saving = !analyzing, saveFailed = false, analysisFailure = null)
        mutableState.value = busy
        task = viewModelScope.launch {
            try {
                val result = action()
                if (mutableState.value === busy) mutableState.value = result
            } catch (cancelled: CancellationException) {
                if (mutableState.value === busy) mutableState.value = ready
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Chord version operation failed")
                if (mutableState.value === busy) {
                    mutableState.value = if (analyzing) ready.copy(
                        analysisFailure = if (error is ChordAudioTooLong) ChordAnalysisFailure.AUDIO_TOO_LONG
                        else ChordAnalysisFailure.ANALYSIS_FAILED,
                    ) else ready.copy(saveFailed = true)
                }
            }
        }
    }
}
