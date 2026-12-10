package com.pisces312.piscesplayer.presentation.score

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.score.MelodyAudioTooLong
import com.pisces312.piscesplayer.data.score.MelodyInput
import com.pisces312.piscesplayer.data.score.MelodyModelMissing
import com.pisces312.piscesplayer.data.score.MelodyRepository
import com.pisces312.piscesplayer.data.score.MelodyScore
import com.pisces312.piscesplayer.data.score.MelodyStage
import com.pisces312.piscesplayer.data.score.MelodyStemsMissing
import com.pisces312.piscesplayer.data.score.buildMelodyScore
import com.pisces312.piscesplayer.data.score.writeMelodyMusicXml
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

internal sealed interface MelodyScoreState {
    data object Preparing : MelodyScoreState
    data object NeedsStems : MelodyScoreState
    data object NeedsModel : MelodyScoreState
    data object ModelImportFailed : MelodyScoreState
    data object ModelDownloadFailed : MelodyScoreState
    data object Failed : MelodyScoreState
    data object AudioTooLong : MelodyScoreState
    data object Cancelling : MelodyScoreState
    data object Cancelled : MelodyScoreState
    data class Working(val label: Int, val progress: Float? = null) : MelodyScoreState
    data class Ready(
        val input: MelodyInput,
        val score: MelodyScore,
        val downbeatIndex: Int,
        val updating: Boolean = false,
    ) : MelodyScoreState
}

@HiltViewModel
internal class MelodyScoreViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: MelodyRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow<MelodyScoreState>(MelodyScoreState.Preparing)
    val state = mutableState.asStateFlow()
    private val mutableExporting = MutableStateFlow(false)
    val exporting = mutableExporting.asStateFlow()
    private var work: Job? = null
    private var latestSource: Triple<String, Long, String>? = null

    fun loadIfNew(song: Song, vocalsPath: String) {
        val source = Triple(song.contentUriString, song.dateModified, vocalsPath)
        if (latestSource == source || work?.isCompleted == false) return
        latestSource = source
        load(song)
    }

    fun load(song: Song) {
        runTask(R.string.melody_score_beats) { analyze(song) }
    }

    fun installModel(song: Song, folder: Uri) {
        runTask(R.string.melody_score_importing, MelodyScoreState.ModelImportFailed) {
            repository.installModel(folder) { updateProgress(R.string.melody_score_importing, it) }
            analyze(song)
        }
    }

    fun downloadModel(song: Song) {
        runTask(
            R.string.melody_score_downloading_model,
            MelodyScoreState.ModelDownloadFailed,
            onCancelled = { if (repository.hasModel()) MelodyScoreState.Cancelled else MelodyScoreState.NeedsModel },
        ) {
            repository.downloadModel(
                onDownload = { updateProgress(R.string.melody_score_downloading_model, it) },
                onInstall = { updateProgress(R.string.melody_score_importing, it) },
            )
            analyze(song)
        }
    }

    private suspend fun analyze(song: Song) {
        try {
            val input = repository.load(song) { stage, progress ->
                val label = when (stage) {
                    MelodyStage.BEATS -> R.string.melody_score_beats
                    MelodyStage.INFERENCE -> R.string.melody_score_inference
                }
                updateProgress(label, progress)
            }
            val score = withContext(Dispatchers.Default) { buildMelodyScore(input) }
            mutableState.value = MelodyScoreState.Ready(input, score, input.downbeatIndex)
        } catch (_: MelodyModelMissing) {
            mutableState.value = MelodyScoreState.NeedsModel
        } catch (_: MelodyStemsMissing) {
            mutableState.value = MelodyScoreState.NeedsStems
        } catch (_: MelodyAudioTooLong) {
            mutableState.value = MelodyScoreState.AudioTooLong
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Timber.w(failure, "Melody analysis failed")
            mutableState.value = MelodyScoreState.Failed
        }
    }

    private fun runTask(
        initialLabel: Int,
        failureState: MelodyScoreState = MelodyScoreState.Failed,
        onCancelled: () -> MelodyScoreState = { MelodyScoreState.Cancelled },
        action: suspend () -> Unit,
    ) {
        if (work?.isCompleted == false) return
        work = viewModelScope.launch {
            mutableState.value = MelodyScoreState.Working(initialLabel)
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Melody task failed")
                mutableState.value = failureState
            } finally {
                if (mutableState.value == MelodyScoreState.Cancelling) mutableState.value = onCancelled()
            }
        }
    }

    private fun updateProgress(label: Int, progress: Float?) {
        mutableState.update { current ->
            if (current is MelodyScoreState.Working) MelodyScoreState.Working(label, progress) else current
        }
    }

    fun cancel() {
        if (mutableState.value !is MelodyScoreState.Working || work?.isCompleted != false) return
        mutableState.value = MelodyScoreState.Cancelling
        work?.cancel()
    }

    fun changeGrid(beatsPerBar: Int, downbeatIndex: Int) {
        val ready = mutableState.value as? MelodyScoreState.Ready ?: return
        if (ready.updating || (ready.score.beatsPerBar == beatsPerBar && ready.downbeatIndex == downbeatIndex)) return
        mutableState.value = ready.copy(updating = true)
        viewModelScope.launch {
            val next = try {
                val score = withContext(Dispatchers.Default) { buildMelodyScore(ready.input, beatsPerBar, downbeatIndex) }
                ready.copy(score = score, downbeatIndex = downbeatIndex)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Could not update the melody score beat grid")
                ready
            }
            if ((mutableState.value as? MelodyScoreState.Ready)?.input === ready.input) mutableState.value = next
        }
    }

    fun export(uri: Uri, title: String, onResult: (Boolean) -> Unit) {
        val score = (mutableState.value as? MelodyScoreState.Ready)?.takeUnless { it.updating }?.score ?: return
        if (mutableExporting.value) return
        mutableExporting.value = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                        writeMelodyMusicXml(title, score, it)
                    }
                }
                onResult(true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "MusicXML export failed")
                onResult(false)
            } finally {
                mutableExporting.value = false
            }
        }
    }
}
