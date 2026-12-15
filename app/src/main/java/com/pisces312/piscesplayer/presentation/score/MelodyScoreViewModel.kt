package com.pisces312.piscesplayer.presentation.score

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.score.MelodyAudioTooLong
import com.pisces312.piscesplayer.data.score.MelodyInput
import com.pisces312.piscesplayer.data.score.MelodyModelMissing
import com.pisces312.piscesplayer.data.score.MelodyNotation
import com.pisces312.piscesplayer.data.score.MelodyRepository
import com.pisces312.piscesplayer.data.score.MelodyStage
import com.pisces312.piscesplayer.data.score.MelodyStemsMissing
import com.pisces312.piscesplayer.data.score.MelodyVersionData
import com.pisces312.piscesplayer.data.score.OriginalAudioScoreRepository
import com.pisces312.piscesplayer.data.score.PianoRepository
import com.pisces312.piscesplayer.data.score.PianoSong
import com.pisces312.piscesplayer.data.score.buildPianoScore
import com.pisces312.piscesplayer.data.score.SongMelody
import com.pisces312.piscesplayer.data.stems.StemSource
import com.pisces312.piscesplayer.data.score.buildMelodyScore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.pisces312.inference.game.VocalNoteProfile
import io.github.pisces312.music.score.AccompanimentPattern
import io.github.pisces312.music.score.MelodyScore
import io.github.pisces312.music.score.ScoreAudition
import io.github.pisces312.music.score.writeMelodyMusicXml
import io.github.pisces312.music.score.writeMelodyScoreMidi
import java.io.OutputStream
import javax.inject.Inject
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

internal enum class ScoreRequest { CHOOSE, MELODY }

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
    data class Working(
        val label: Int,
        val progress: Float? = null,
        val startedAtMs: Long? = null,
        val estimatedFinishMs: Long? = null,
    ) : MelodyScoreState
    data class Ready(
        val input: MelodyInput,
        val score: MelodyScore,
        val result: MelodyVersionData,
        val draft: Boolean = false,
        val failed: Boolean = false,
        val updating: Boolean = false,
    ) : MelodyScoreState
}

@HiltViewModel
internal class MelodyScoreViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: MelodyRepository,
    private val originalRepository: OriginalAudioScoreRepository,
    private val pianoRepository: PianoRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    val originalAudio: Boolean = savedState["originalAudio"] ?: false
    val entryPianoMode = savedState.get<String>("pianoMode")?.toBooleanStrictOrNull()
    private val mutableState = MutableStateFlow<MelodyScoreState>(MelodyScoreState.Preparing)
    val state = mutableState.asStateFlow()
    private val mutableExporting = MutableStateFlow(false)
    val exporting = mutableExporting.asStateFlow()
    private var work: Job? = null
    private var draftSource: StemSource? = null
    private var pendingProfile: VocalNoteProfile? = null
    private var explicitGeneration = false
    private val mutableCatalog = MutableStateFlow<SongMelody?>(null)
    val catalog = mutableCatalog.asStateFlow()
    private var latestSource: Triple<String, Long, String>? = null
    private val originalRequest = savedState.get<String>("scoreRequest")
        ?.let { name -> ScoreRequest.entries.firstOrNull { it.name == name } } ?: ScoreRequest.MELODY
    private var requested: ScoreRequest
        get() = savedState.get<String>("requestedParts")?.let { name -> ScoreRequest.entries.find { it.name == name } } ?: originalRequest
        set(value) { savedState["requestedParts"] = value.name }
    private val mutablePiano = MutableStateFlow<Boolean?>(null)
    val piano = mutablePiano.asStateFlow()
    private val mutablePianoSong = MutableStateFlow<PianoSong?>(null)
    val pianoSong = mutablePianoSong.asStateFlow()
    val usingPolyphonicModel get() = originalAudio && piano.value != true
    val pianoThreadOptions = 1..pianoRepository.maxCpuThreads
    private val mutablePianoThreads = MutableStateFlow(pianoRepository.cpuThreads)
    val pianoThreads = mutablePianoThreads.asStateFlow()

    fun setPianoThreads(threads: Int) {
        if (threads !in pianoThreadOptions || work?.isCompleted == false) return
        pianoRepository.cpuThreads = threads
        mutablePianoThreads.value = threads
    }

    fun generatePiano(song: Song) {
        if (piano.value != true || mutableExporting.value) return
        runTask(R.string.piano_loading_model) { analyze(song, cpuThreads = pianoThreads.value) }
    }

    fun chooseOriginal(song: Song, solo: Boolean) {
        if (work?.isCompleted == false || mutableExporting.value) return
        mutableAvailable.value = null
        mutablePianoSong.value = null
        runTask(R.string.melody_score_beats) {
            mutablePiano.value = originalRepository.pianoMode(song, solo)
            analyze(song)
        }
    }

    fun changePianoVersions(song: Song, change: (AnalysisVersions<MelodyNotation>) -> AnalysisVersions<MelodyNotation>) {
        val ready = mutableState.value as? MelodyScoreState.Ready ?: return
        val previous = pianoSong.value ?: return
        if (!ready.score.piano || ready.updating || work?.isCompleted == false || mutableExporting.value) return
        work = viewModelScope.launch {
            mutableState.value = ready.copy(updating = true, failed = false)
            try {
                val next = pianoRepository.save(song, previous, change)
                showPiano(next)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Could not change piano notation")
                mutableState.value = ready.copy(failed = true)
            }
        }
    }

    private suspend fun showPiano(song: PianoSong) {
        mutablePianoSong.value = song
        val active = song.versions.active
        if (active == null) {
            mutableAvailable.value = null
            mutableState.value = MelodyScoreState.Choose
        } else {
            show(MelodyVersionData(song.input, active.result), null, draft = false)
        }
    }
    private val mutableAvailable = MutableStateFlow<MelodyScoreState.Ready?>(null)
    val available = mutableAvailable.asStateFlow()

    fun loadIfNew(song: Song, stemPath: String?) {
        val source = Triple(song.contentUriString, song.dateModified, stemPath.orEmpty())
        if (latestSource == source || work?.isCompleted == false) return
        val previousSource = latestSource
        latestSource = source
        mutablePiano.value = null
        mutablePianoSong.value = null
        if (mutableAvailable.value?.draft == true &&
            mutableCatalog.value?.source?.uri == song.contentUriString && previousSource?.second == song.dateModified
        ) return
        mutableAvailable.value = null
        mutableCatalog.value = null
        draftSource = null
        load(song)
    }

    fun load(song: Song) {
        runTask(R.string.melody_score_beats) { analyze(song) }
    }

    fun generate(song: Song) {
        if (work?.isCompleted == false) return
        requested = ScoreRequest.MELODY
        explicitGeneration = true
        load(song)
    }

    fun regenerate(song: Song, profile: VocalNoteProfile) {
        if (work?.isCompleted == false) return
        pendingProfile = profile
        load(song)
    }

    fun openAvailable() {
        val ready = mutableAvailable.value ?: return
        if (work?.isCompleted == false) return
        pendingProfile = null
        mutableState.value = ready
    }

    fun installModel(song: Song, folder: Uri) {
        val polyphonic = usingPolyphonicModel
        val label = when {
            piano.value == true -> R.string.piano_importing
            polyphonic -> R.string.original_score_importing
            else -> R.string.melody_score_importing
        }
        runTask(label, MelodyScoreState.ModelImportFailed) {
            if (piano.value == true) {
                pianoRepository.install(folder) { updateProgress(label, it) }
                updateProgress(R.string.melody_score_beats, null)
            } else if (polyphonic) originalRepository.installModel(folder) { updateProgress(label, it) }
            else repository.installModel(folder) { updateProgress(label, it) }
            analyze(song)
        }
    }

    fun downloadModel(song: Song) {
        val polyphonic = usingPolyphonicModel
        val solo = piano.value == true
        val label = when {
            solo -> R.string.piano_downloading
            polyphonic -> R.string.original_score_downloading
            else -> R.string.melody_score_downloading_model
        }
        runTask(
            label,
            MelodyScoreState.ModelDownloadFailed,
            onCancelled = {
                val installed = when {
                    solo -> pianoRepository.hasModel()
                    polyphonic -> originalRepository.hasModel()
                    else -> repository.hasModel()
                }
                if (installed) MelodyScoreState.Cancelled else MelodyScoreState.NeedsModel
            },
        ) {
            if (solo) {
                pianoRepository.download(
                    onDownload = { updateProgress(label, it) },
                    onInstall = { updateProgress(R.string.piano_importing, it) },
                )
                updateProgress(R.string.melody_score_beats, null)
            } else if (polyphonic) originalRepository.downloadModel { updateProgress(label, it) }
            else repository.downloadModel(
                onDownload = { updateProgress(label, it) },
                onInstall = { updateProgress(R.string.melody_score_importing, it) },
            )
            analyze(song)
        }
    }

    private fun progress(stage: MelodyStage, progress: Float?) {
        val label = when (stage) {
            MelodyStage.DECODING -> R.string.piano_decoding_audio
            MelodyStage.BEATS -> R.string.melody_score_beats
            MelodyStage.MODEL_LOADING -> R.string.piano_loading_model
            MelodyStage.INFERENCE -> when {
                piano.value == true -> R.string.piano_inference
                originalAudio -> R.string.original_score_inference
                else -> R.string.melody_score_inference
            }
        }
        updateProgress(label, progress)
    }

    private suspend fun analyze(song: Song, cpuThreads: Int? = null) {
        try {
            if (originalAudio) {
                if (piano.value == null) mutablePiano.value = originalRepository.pianoMode(song, entryPianoMode)
                when (piano.value) {
                    true -> {
                        val piano = pianoRepository.load(song, cpuThreads, ::progress)
                        if (piano == null) mutableState.value = MelodyScoreState.Choose
                        else {
                            updateProgress(R.string.piano_building_score, null)
                            showPiano(piano)
                        }
                    }
                    false -> {
                        val input = originalRepository.load(song, progress = ::progress)
                        show(MelodyVersionData(input), input.chords, draft = false)
                    }
                    null -> mutableState.value = MelodyScoreState.Choose
                }
                return
            }
            val catalog = repository.open(song)
            mutableCatalog.value = catalog
            val saved = catalog?.versions?.active?.result
            val profile = pendingProfile
            if (profile != null) {
                val base = mutableAvailable.value?.result ?: saved
                val (source, result) = repository.generate(song, base, profile, ::progress)
                val harmony = analyzeHarmony(song, result.input.durationMs)
                draftSource = source
                show(result, harmony, draft = true)
                pendingProfile = null
            } else if (saved != null) {
                show(saved, analyzeHarmony(song, saved.input.durationMs), draft = false)
            } else if (explicitGeneration || (catalog == null && requested == ScoreRequest.MELODY)) {
                val (source, result) = repository.generate(song, null, VocalNoteProfile.STANDARD, ::progress)
                val harmony = analyzeHarmony(song, result.input.durationMs)
                val stored = repository.changeVersions(song, source) {
                    if (it.active == null) it.add(result) else it
                }
                mutableCatalog.value = stored
                show(requireNotNull(stored.versions.active).result, harmony, draft = false)
                explicitGeneration = false
            } else {
                mutableState.value = MelodyScoreState.Choose
            }
        } catch (_: MelodyModelMissing) {
            mutableState.value = MelodyScoreState.NeedsModel
        } catch (_: MelodyStemsMissing) {
            mutableState.value = MelodyScoreState.NeedsStems
        } catch (_: MelodyAudioTooLong) {
            pendingProfile = null
            mutableState.value = mutableAvailable.value?.copy(failed = true) ?: MelodyScoreState.AudioTooLong
        }
    }

    private suspend fun analyzeHarmony(song: Song, durationMs: Long): ChordTimeline? {
        updateProgress(R.string.chord_progression_analyzing, null)
        return repository.loadChords(song, durationMs)
    }

    private suspend fun render(
        result: MelodyVersionData,
        chords: ChordTimeline?,
        draft: Boolean,
    ): MelodyScoreState.Ready {
        val input = result.input.copy(chords = chords)
        val notation = result.notation
        val score = withContext(Dispatchers.Default) {
            if (input.piano != null) buildPianoScore(input, notation)
            else buildMelodyScore(input, notation.meter, notation.downbeat, notation.offsetMs,
                notation.quantization, notation.detectTriplets)
        }
        return MelodyScoreState.Ready(input, score, result, draft)
    }

    private suspend fun show(result: MelodyVersionData, chords: ChordTimeline?, draft: Boolean) {
        val ready = render(result, chords, draft)
        mutableAvailable.value = ready
        mutableState.value = ready
    }

    fun refreshHarmony(song: Song) {
        val ready = mutableState.value as? MelodyScoreState.Ready ?: return
        if (originalAudio || ready.updating || work?.isCompleted == false) return
        viewModelScope.launch {
            val harmony = repository.loadChords(song, ready.input.durationMs)
            if (ready.input.chords == harmony || mutableState.value !== ready) return@launch
            val refreshed = render(ready.result, harmony, ready.draft)
            if (mutableState.value === ready) {
                mutableAvailable.value = refreshed
                mutableState.value = refreshed
            }
        }
    }

    fun saveDraft(song: Song, name: String) {
        val ready = mutableState.value as? MelodyScoreState.Ready ?: return
        if (!ready.draft) return
        val source = draftSource ?: return
        changeVersions(song, source) { it.add(ready.result, name.trim()) }
    }

    fun discardDraft(song: Song) {
        val ready = mutableState.value as? MelodyScoreState.Ready ?: return
        if (!ready.draft || ready.updating || work?.isCompleted == false) return
        draftSource = null
        pendingProfile = null
        mutableAvailable.value = null
        load(song)
    }

    fun changeSavedVersions(
        song: Song,
        change: (AnalysisVersions<MelodyVersionData>) -> AnalysisVersions<MelodyVersionData>,
    ) {
        val source = mutableCatalog.value?.source ?: return
        changeVersions(song, source, change)
    }

    private fun changeVersions(
        song: Song,
        source: StemSource,
        change: (AnalysisVersions<MelodyVersionData>) -> AnalysisVersions<MelodyVersionData>,
    ) {
        val ready = mutableState.value as? MelodyScoreState.Ready ?: return
        if (ready.updating || work?.isCompleted == false || mutableExporting.value) return
        work = viewModelScope.launch {
            mutableState.value = ready.copy(updating = true, failed = false)
            try {
                val catalog = repository.changeVersions(song, source, change)
                mutableCatalog.value = catalog
                val saved = catalog.versions.active?.result
                draftSource = null
                if (saved == null) {
                    mutableAvailable.value = null
                    requested = ScoreRequest.CHOOSE
                    mutableState.value = MelodyScoreState.Choose
                } else {
                    show(saved, ready.input.chords, draft = false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Melody version could not be changed")
                mutableState.value = ready.copy(failed = true)
            }
        }
    }

    private fun runTask(
        initialLabel: Int,
        failureState: MelodyScoreState = MelodyScoreState.Failed,
        onCancelled: () -> MelodyScoreState = { mutableAvailable.value ?: MelodyScoreState.Cancelled },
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
                ensureActive()
                Timber.w(failure, "Melody task failed")
                pendingProfile = null
                val workLabel = (mutableState.value as? MelodyScoreState.Working)?.label
                val modelOperation = failureState == MelodyScoreState.ModelImportFailed || failureState == MelodyScoreState.ModelDownloadFailed
                val imported = modelOperation && piano.value == true &&
                    workLabel != R.string.piano_importing && workLabel != R.string.piano_downloading
                mutableState.value = mutableAvailable.value?.copy(failed = true)
                    ?: if (imported) MelodyScoreState.Failed else failureState
            } finally {
                if (mutableState.value == MelodyScoreState.Cancelling) {
                    if (mutableAvailable.value != null) pendingProfile = null
                    mutableState.value = onCancelled()
                }
            }
        }
    }

    private fun updateProgress(label: Int, progress: Float?) {
        mutableState.update { current ->
            if (current !is MelodyScoreState.Working) return@update current
            if (label != R.string.piano_inference || progress == null) return@update MelodyScoreState.Working(label, progress)
            val now = SystemClock.elapsedRealtime()
            val startedAt = current.startedAtMs ?: now
            val finish = if (progress > 0f && progress < 1f) {
                now + ((now - startedAt) * (1.0 - progress) / progress).roundToLong()
            } else null
            MelodyScoreState.Working(label, progress, startedAt, finish)
        }
    }

    fun cancel() {
        if (mutableState.value !is MelodyScoreState.Working || work?.isCompleted != false) return
        mutableState.value = MelodyScoreState.Cancelling
        work?.cancel()
    }

    fun changeNotation(notation: MelodyNotation) {
        val ready = mutableState.value as? MelodyScoreState.Ready ?: return
        if (ready.updating || ready.result.notation == notation || work?.isCompleted == false) return
        work = viewModelScope.launch {
            val updating = ready.copy(updating = true, failed = false)
            mutableState.value = updating
            val next = try {
                if (!originalAudio && draftSource == null) draftSource = mutableCatalog.value?.source
                render(ready.result.copy(notation = notation), ready.input.chords, draft = !originalAudio)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Could not update the melody score beat grid")
                ready.copy(failed = true)
            }
            if (mutableState.value === updating) {
                mutableAvailable.value = next
                mutableState.value = next
            }
        }
    }

    fun export(uri: Uri, title: String, onResult: (Boolean) -> Unit) {
        val score = (mutableState.value as? MelodyScoreState.Ready)?.takeUnless { it.updating }?.score ?: return
        runExport(uri, onResult) { output ->
            output.bufferedWriter().use { writeMelodyMusicXml(title, score, it) }
        }
    }

    fun exportMidi(
        uri: Uri,
        title: String,
        includeAccompaniment: Boolean,
        pattern: AccompanimentPattern,
        transpose: Int,
        onResult: (Boolean) -> Unit,
    ) {
        val score = (mutableState.value as? MelodyScoreState.Ready)?.takeUnless { it.updating }?.score ?: return
        if (includeAccompaniment && ScoreAudition.ENSEMBLE !in score.auditions()) return
        runExport(uri, onResult) { output ->
            output.write(writeMelodyScoreMidi(title, score, includeAccompaniment, pattern, transpose))
        }
    }

    private fun runExport(uri: Uri, onResult: (Boolean) -> Unit, write: (OutputStream) -> Unit) {
        if (mutableExporting.value) return
        mutableExporting.value = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use(write)
                }
                onResult(true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Score export failed")
                onResult(false)
            } finally {
                mutableExporting.value = false
            }
        }
    }
}
