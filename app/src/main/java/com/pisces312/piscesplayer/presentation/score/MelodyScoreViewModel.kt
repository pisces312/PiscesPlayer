package com.pisces312.piscesplayer.presentation.score

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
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
import com.pisces312.piscesplayer.data.score.OriginalAudioScoreRepository
import com.pisces312.piscesplayer.data.score.ScorePart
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

internal enum class ScoreRequest { CHOOSE, MELODY, ACCOMPANIMENT, BOTH }

internal sealed interface MelodyScoreState {
    data object Choose : MelodyScoreState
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
        val beatOffsetMs: Int = 0,
        val updating: Boolean = false,
    ) : MelodyScoreState
}

@HiltViewModel
internal class MelodyScoreViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: MelodyRepository,
    private val originalRepository: OriginalAudioScoreRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    val originalAudio: Boolean = savedState["originalAudio"] ?: false
    private val mutableState = MutableStateFlow<MelodyScoreState>(MelodyScoreState.Preparing)
    val state = mutableState.asStateFlow()
    private val mutableExporting = MutableStateFlow(false)
    val exporting = mutableExporting.asStateFlow()
    private var work: Job? = null
    private var latestSource: Triple<String, Long, String>? = null
    private val originalRequest = savedState.get<String>("scoreRequest")
        ?.let { name -> ScoreRequest.entries.firstOrNull { it.name == name } } ?: ScoreRequest.MELODY
    private var requested: ScoreRequest
        get() = savedState.get<String>("requestedParts")?.let(ScoreRequest::valueOf) ?: originalRequest
        set(value) { savedState["requestedParts"] = value.name }
    val titleResource get() = when (requested) {
        ScoreRequest.MELODY -> R.string.melody_score_title
        ScoreRequest.ACCOMPANIMENT -> R.string.accompaniment_score_title
        else -> R.string.score_extract_title
    }
    private var workingPart = if (originalAudio) ScorePart.ORIGINAL else ScorePart.MELODY
    val usingPolyphonicModel get() = workingPart != ScorePart.MELODY
    private val mutableAvailable = MutableStateFlow<MelodyScoreState.Ready?>(null)
    val available = mutableAvailable.asStateFlow()

    fun loadIfNew(song: Song, stemPath: String?) {
        val source = Triple(song.contentUriString, song.dateModified, stemPath.orEmpty())
        if (latestSource == source || work?.isCompleted == false) return
        latestSource = source
        mutableAvailable.value = null
        load(song)
    }

    fun load(song: Song) {
        runTask(R.string.melody_score_beats) { analyze(song) }
    }

    fun generate(song: Song, request: ScoreRequest) {
        if (work?.isCompleted == false) return
        requested = request
        load(song)
    }

    fun openAvailable() {
        val ready = mutableAvailable.value ?: return
        if (work?.isCompleted == false) return
        requested = ScoreRequest.CHOOSE
        mutableState.value = ready
    }

    fun chooseParts() {
        if (work?.isCompleted == false) return
        requested = ScoreRequest.CHOOSE
        mutableState.value = MelodyScoreState.Choose
    }

    fun installModel(song: Song, folder: Uri) {
        val polyphonic = usingPolyphonicModel
        val label = if (polyphonic) R.string.original_score_importing else R.string.melody_score_importing
        runTask(label, MelodyScoreState.ModelImportFailed) {
            if (polyphonic) originalRepository.installModel(folder) { updateProgress(label, it) }
            else repository.installModel(folder) { updateProgress(label, it) }
            analyze(song)
        }
    }

    fun downloadModel(song: Song) {
        val polyphonic = usingPolyphonicModel
        val label = if (polyphonic) R.string.original_score_downloading else R.string.melody_score_downloading_model
        runTask(
            label,
            MelodyScoreState.ModelDownloadFailed,
            onCancelled = {
                val installed = if (polyphonic) originalRepository.hasModel() else repository.hasModel()
                if (installed) MelodyScoreState.Cancelled else MelodyScoreState.NeedsModel
            },
        ) {
            if (polyphonic) originalRepository.downloadModel { updateProgress(label, it) }
            else repository.downloadModel(
                onDownload = { updateProgress(label, it) },
                onInstall = { updateProgress(R.string.melody_score_importing, it) },
            )
            analyze(song)
        }
    }

    private fun progress(stage: MelodyStage, progress: Float?) {
        val label = when (stage) {
            MelodyStage.BEATS -> R.string.melody_score_beats
            MelodyStage.INFERENCE -> when (workingPart) {
                ScorePart.MELODY -> R.string.melody_score_inference
                ScorePart.ACCOMPANIMENT -> R.string.accompaniment_score_inference
                ScorePart.ORIGINAL -> R.string.original_score_inference
            }
        }
        updateProgress(label, progress)
    }

    private suspend fun analyze(song: Song) {
        try {
            if (originalAudio) {
                publish(originalRepository.load(song, progress = ::progress))
            } else {
                val request = requested
                val previous = mutableAvailable.value?.input
                var melody = previous?.takeIf { it.part == ScorePart.MELODY }?.copy(accompanimentNotes = null)
                var accompaniment = previous?.takeIf { it.part == ScorePart.ACCOMPANIMENT }
                    ?: previous?.accompanimentNotes?.let {
                        previous.copy(notes = it, originalAudio = true, part = ScorePart.ACCOMPANIMENT, accompanimentNotes = null)
                    }
                if (accompaniment == null) accompaniment = originalRepository.cachedAccompaniment(song)
                if (melody == null && repository.hasCached(song)) {
                    workingPart = ScorePart.MELODY
                    melody = repository.load(song, ::progress)
                }
                retainAvailable(melody, accompaniment)
                if (melody == null && request in listOf(ScoreRequest.MELODY, ScoreRequest.BOTH)) {
                    workingPart = ScorePart.MELODY
                    melody = repository.load(song, ::progress)
                    retainAvailable(melody, accompaniment)
                }
                if (accompaniment == null && request in listOf(ScoreRequest.ACCOMPANIMENT, ScoreRequest.BOTH)) {
                    workingPart = ScorePart.ACCOMPANIMENT
                    accompaniment = originalRepository.load(song, accompaniment = true, timing = melody, progress = ::progress)
                    retainAvailable(melody, accompaniment)
                }
                mutableState.value = mutableAvailable.value ?: MelodyScoreState.Choose
            }
        } catch (_: MelodyModelMissing) {
            mutableState.value = MelodyScoreState.NeedsModel
        } catch (_: MelodyStemsMissing) {
            mutableState.value = MelodyScoreState.NeedsStems
        } catch (_: MelodyAudioTooLong) {
            mutableState.value = MelodyScoreState.AudioTooLong
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Timber.w(failure, "Score analysis failed")
            mutableState.value = MelodyScoreState.Failed
        }
    }

    private suspend fun retainAvailable(melody: MelodyInput?, accompaniment: MelodyInput?) {
        val input = when {
            melody != null && accompaniment != null -> {
                require(melody.durationMs == accompaniment.durationMs)
                val timing = mutableAvailable.value?.input
                melody.copy(
                    beatsMs = timing?.beatsMs ?: melody.beatsMs,
                    downbeatIndex = timing?.downbeatIndex ?: melody.downbeatIndex,
                    beatsPerBar = timing?.beatsPerBar ?: melody.beatsPerBar,
                    accompanimentNotes = accompaniment.notes,
                )
            }
            else -> melody ?: accompaniment ?: return
        }
        if (input != mutableAvailable.value?.input) buildReady(input)
    }

    private suspend fun buildReady(input: MelodyInput): MelodyScoreState.Ready {
        val previous = mutableAvailable.value
        val meter = previous?.score?.beatsPerBar ?: input.beatsPerBar
        val first = previous?.downbeatIndex ?: input.downbeatIndex
        val offset = previous?.beatOffsetMs ?: 0
        val score = withContext(Dispatchers.Default) { buildMelodyScore(input, meter, first, offset) }
        return MelodyScoreState.Ready(input, score, first, offset).also { mutableAvailable.value = it }
    }

    private suspend fun publish(input: MelodyInput) {
        mutableState.value = buildReady(input)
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

    fun changeGrid(beatsPerBar: Int, downbeatIndex: Int, beatOffsetMs: Int) {
        val ready = mutableState.value as? MelodyScoreState.Ready ?: return
        if (ready.updating || (ready.score.beatsPerBar == beatsPerBar &&
                ready.downbeatIndex == downbeatIndex && ready.beatOffsetMs == beatOffsetMs)
        ) return
        mutableState.value = ready.copy(updating = true)
        viewModelScope.launch {
            val next = try {
                val score = withContext(Dispatchers.Default) {
                    buildMelodyScore(ready.input, beatsPerBar, downbeatIndex, beatOffsetMs)
                }
                ready.copy(score = score, downbeatIndex = downbeatIndex, beatOffsetMs = beatOffsetMs)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Could not update the melody score beat grid")
                ready
            }
            if ((mutableState.value as? MelodyScoreState.Ready)?.input === ready.input) {
                mutableAvailable.value = next
                mutableState.value = next
            }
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
