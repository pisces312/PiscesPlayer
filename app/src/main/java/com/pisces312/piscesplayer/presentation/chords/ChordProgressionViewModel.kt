package com.pisces312.piscesplayer.presentation.chords

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pisces312.piscesplayer.data.chords.ChordAudioTooLong
import com.pisces312.piscesplayer.data.chords.ChordRepository
import com.pisces312.piscesplayer.data.chords.ChordSymbol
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
    data class Ready(val chords: SongChords, val saving: Boolean = false, val saveFailed: Boolean = false) : ChordProgressionState
}

@HiltViewModel
internal class ChordProgressionViewModel @Inject constructor(
    private val repository: ChordRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow<ChordProgressionState>(ChordProgressionState.Loading)
    val state = mutableState.asStateFlow()
    private var loadJob: Job? = null

    fun load(song: Song) {
        loadJob?.cancel()
        mutableState.value = ChordProgressionState.Loading
        loadJob = viewModelScope.launch {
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

    fun correct(index: Int, startMs: Long, symbol: ChordSymbol) {
        val ready = mutableState.value as? ChordProgressionState.Ready ?: return
        if (ready.saving) return
        mutableState.value = ready.copy(saving = true, saveFailed = false)
        viewModelScope.launch {
            try {
                val saved = repository.saveCorrection(ready.chords, index, startMs, symbol)
                if ((mutableState.value as? ChordProgressionState.Ready)?.chords == ready.chords) {
                    mutableState.value = ChordProgressionState.Ready(saved)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Chord correction could not be saved")
                if ((mutableState.value as? ChordProgressionState.Ready)?.chords == ready.chords) {
                    mutableState.value = ready.copy(saveFailed = true)
                }
            }
        }
    }
}
