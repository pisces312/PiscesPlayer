package com.pisces312.piscesplayer.presentation.metronome

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pisces312.piscesplayer.data.metronome.MetronomeEngine
import com.pisces312.piscesplayer.data.metronome.MetronomePreferences
import com.pisces312.piscesplayer.data.metronome.TempoPreset
import com.pisces312.piscesplayer.data.service.MetronomeService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.pisces312.music.tempo.TapTempo
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber

@HiltViewModel
internal class MetronomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engine: MetronomeEngine,
    private val preferences: MetronomePreferences,
) : ViewModel() {
    private val taps = TapTempo(TempoPreset.MIN_BPM..TempoPreset.MAX_BPM)
    private val mutableBpm = MutableStateFlow<Int?>(null)
    val bpm = mutableBpm.asStateFlow()
    val savedBpms = preferences.savedBpms
    val presetOrder = preferences.presetOrder
    val phase = engine.phase
    val tick = engine.tick
    val failure = engine.failure

    init {
        viewModelScope.launch { mutableBpm.value = preferences.lastBpm.first() }
    }

    fun setBpm(bpm: Int, persist: Boolean = true) {
        if (mutableBpm.value == null) return
        taps.reset()
        updateBpm(bpm)
        if (persist) persistBpm()
    }

    fun playBpm(bpm: Int) {
        if (mutableBpm.value == null) return
        setBpm(bpm)
        if (phase.value == MetronomeEngine.Phase.STOPPED) startPlayback()
    }

    fun tap(nowNanos: Long) {
        if (mutableBpm.value == null) return
        taps.tap(nowNanos)?.let { result ->
            updateBpm(result.bpm, result.anchorNanos)
            persistBpm()
        }
    }

    fun persistBpm() {
        val value = mutableBpm.value ?: return
        viewModelScope.launch { preferences.setLastBpm(value) }
    }

    fun togglePlayback() {
        val value = mutableBpm.value ?: return
        if (phase.value == MetronomeEngine.Phase.STOPPED) {
            engine.setTempo(value)
            startPlayback()
        } else engine.stop()
    }

    private fun startPlayback() {
        try {
            MetronomeService.start(context)
        } catch (error: IllegalStateException) {
            Timber.w(error, "Metronome foreground service start rejected")
            engine.reportFailure()
        }
    }

    fun saveBpm(onResult: (Boolean) -> Unit) {
        val value = mutableBpm.value ?: return
        viewModelScope.launch { onResult(preferences.saveBpm(value)) }
    }

    fun removeBpm(bpm: Int, onRemoved: (MetronomePreferences.DeletedBpm) -> Unit) {
        viewModelScope.launch { preferences.removeBpm(bpm)?.let(onRemoved) }
    }

    fun restoreBpm(deleted: MetronomePreferences.DeletedBpm, onResult: (Boolean) -> Unit) {
        viewModelScope.launch { onResult(preferences.restoreBpm(deleted)) }
    }

    fun reorderSaved(order: List<Int>) {
        viewModelScope.launch { preferences.reorderSaved(order) }
    }

    fun reorderPresets(order: List<TempoPreset>) {
        viewModelScope.launch { preferences.reorderPresets(order) }
    }

    private fun updateBpm(bpm: Int, anchorNanos: Long? = null) {
        val value = bpm.coerceIn(TempoPreset.MIN_BPM, TempoPreset.MAX_BPM)
        mutableBpm.value = value
        engine.setTempo(value, anchorNanos)
    }
}
