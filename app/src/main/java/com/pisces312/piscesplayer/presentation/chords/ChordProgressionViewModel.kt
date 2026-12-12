package com.pisces312.piscesplayer.presentation.chords

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.chords.ChordAnalysisSettings
import com.pisces312.piscesplayer.data.chords.ChordAudioTooLong
import com.pisces312.piscesplayer.data.chords.ChordRepository
import com.pisces312.piscesplayer.data.chords.ChordSymbol
import com.pisces312.piscesplayer.data.chords.ChordVersionData
import com.pisces312.piscesplayer.data.chords.SongChords
import com.pisces312.piscesplayer.data.model.Song
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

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
    ) : ChordProgressionState {
        val result get() = draft ?: chords.versions.active?.result
    }
}

@HiltViewModel
internal class ChordProgressionViewModel @Inject constructor(
    private val repository: ChordRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow<ChordProgressionState>(ChordProgressionState.Loading)
    val state = mutableState.asStateFlow()
    private var task: Job? = null
    private var song: Song? = null

    fun load(song: Song) {
        task?.cancel()
        this.song = song
        mutableState.value = ChordProgressionState.Loading
        task = viewModelScope.launch {
            try {
                mutableState.value = ChordProgressionState.Ready(repository.load(song))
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

    fun regenerate(settings: ChordAnalysisSettings) {
        val ready = mutableState.value as? ChordProgressionState.Ready ?: return
        val song = song ?: return
        runTask(ready, analyzing = true) {
            val draft = repository.generate(song, ready.chords.source, settings)
            ready.copy(draft = draft, saveFailed = false)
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
        val busy = ready.copy(analyzing = analyzing, saving = !analyzing, saveFailed = false)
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
                if (mutableState.value === busy) mutableState.value = ready.copy(saveFailed = true)
            }
        }
    }
}
