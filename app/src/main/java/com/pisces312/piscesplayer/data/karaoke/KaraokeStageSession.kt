package com.pisces312.piscesplayer.data.karaoke

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.lifecycle.SavedStateHandle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import com.pisces312.piscesplayer.data.stems.StemResult
import com.pisces312.piscesplayer.data.stems.retainStemFiles
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

internal enum class KaraokeStagePhase { READY, PITCHING, COUNTDOWN, RECORDING, FINISHING, REVIEW, EXPORTING }

internal enum class KaraokeStageNotice {
    PLAYBACK_FAILED, PITCH_FAILED, CAPTURE_FAILED, ROUTE_UNSUPPORTED, EXPORT_FAILED, EXPORTED, SAVED_UNCOMPRESSED,
}

internal val legacyDraftName = Regex("karaoke-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.wav")
private val karaokeCacheCleaned = AtomicBoolean()
private val workingFileName = Regex("karaoke-(?:take-[0-9]+\\.pcm|export-[0-9]+\\.(?:wav|mp3)|pitch-[0-9]+)")
private const val OUTPUT_CLOCK_GRACE_NANOS = 650_000_000L

internal data class KaraokeStageState(
    val song: Song? = null,
    val phase: KaraokeStagePhase = KaraokeStagePhase.READY,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isPlaying: Boolean = false,
    val pitch: Int = 0,
    val backingGain: Float = 0.8f,
    val secondaryGain: Float = 0f,
    val countdown: Int = 0,
    val recordingElapsedMs: Long = 0,
    val draft: KaraokeDraft? = null,
    val notice: KaraokeStageNotice? = null,
)

internal class KaraokeStageSession(
    private val context: Context,
    private val scope: CoroutineScope,
    private val savedState: SavedStateHandle,
    private val pauseMusic: () -> Unit,
    private val compressNewTake: suspend () -> Boolean,
) {
    private data class SongSelection(val song: Song, val stems: StemResult, val positionMs: Long)

    private val store = KaraokeDraftStore(context)
    private val mutableState = MutableStateFlow(KaraokeStageState())
    val state = mutableState.asStateFlow()
    val mp3Available get() = karaokeMp3Available

    private var selection: SongSelection? = null
    private var pendingSelection: SongSelection? = null
    private var tracks: KaraokeTracks? = null
    private var stemFiles: AutoCloseable? = null
    private var reviewAudio: KaraokeDraft? = null
    private var reviewDirectory: File? = null
    private var reviewJob: Job? = null
    private var output: KaraokeOutput? = null
    private var outputClockJob: Job? = null
    private var pitchJob: Job? = null
    private var countdownJob: Job? = null
    private var storageJob: Job? = null
    private var capture: KaraokeCapture? = null
    private var stageOpen = false
    private var draftRequested = false
    private var loadingDraft = true
    private var takeNotice: KaraokeStageNotice? = null
    private var songPositionMs = 0L
    private var songBackingGain = 0.8f
    private var guideGain = 0f
    private var draftBackingGain = 0.8f
    private var voiceGain = 1f

    init {
        scope.launch {
            KaraokeDraftStore.backupRestores.collect {
                val draft = withContext(Dispatchers.IO) { store.load() }
                if (draft != null && state.value.draft == null) {
                    draftBackingGain = draft.backingGain
                    mutableState.update { it.copy(draft = draft) }
                    if (draftRequested) openDraft()
                }
            }
        }
        val legacy = savedState.get<Bundle>("karaokeDraft")
        scope.launch {
            try {
                val draft = withContext(Dispatchers.IO) {
                    if (karaokeCacheCleaned.compareAndSet(false, true)) {
                        context.cacheDir.listFiles { file -> workingFileName.matches(file.name) }
                            ?.forEach { it.deleteRecursively() }
                    }
                    val migration = File(context.noBackupFilesDir, "karaoke-legacy-checked")
                    val restored = store.load() ?: if (migration.exists()) null else recoverLegacyDraft(legacy)
                    runCatching { migration.createNewFile() }
                    restored
                }
                mutableState.update { it.copy(draft = draft) }
                if (draft != null) draftBackingGain = draft.backingGain
                savedState.remove<Bundle>("karaokeDraft")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Karaoke draft could not be restored")
            } finally {
                loadingDraft = false
            }
            if (draftRequested && state.value.draft != null) openDraft()
        }
    }

    private suspend fun recoverLegacyDraft(legacy: Bundle?): KaraokeDraft? {
        val savedFile = legacy?.getString("file")
        val candidates = context.cacheDir.listFiles { file -> file.isFile && legacyDraftName.matches(file.name) }.orEmpty()
            .sortedWith(compareByDescending<File> { it.name == savedFile }.thenByDescending(File::lastModified))
        val job = currentCoroutineContext()
        for (file in candidates) {
            val isSaved = file.name == savedFile
            val title = legacy?.getString("title").takeIf { isSaved && !it.isNullOrBlank() }
                ?: context.getString(R.string.karaoke_recording_title)
            try {
                return store.recoverLegacy(file, title, isSaved && legacy.getBoolean("interrupted"), job::ensureActive)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Legacy karaoke draft could not be recovered")
            }
        }
        return null
    }

    fun open(song: Song, result: StemResult, startMs: Long) {
        val alreadyOpen = stageOpen && selection?.song?.id == song.id && selection?.stems == result
        stageOpen = true
        if (alreadyOpen) return
        val requested = SongSelection(song, result, startMs)
        if (capture != null) {
            pendingSelection = requested
            return
        }
        resetStudio()
        selection = requested
        stemFiles = try {
            retainStemFiles(result.accompaniment, result.vocals)
        } catch (error: Exception) {
            Timber.w(error, "Karaoke stems could not be opened")
            selection = null
            showNotice(KaraokeStageNotice.PLAYBACK_FAILED)
            return
        }
        val duration = result.frames.toPositionMs()
        songPositionMs = startMs.coerceIn(0, duration)
        mutableState.update { it.copy(song = song, positionMs = songPositionMs, durationMs = duration) }
        if (result.vocals.extension == "mp3") prepareTracks(result, 0) else {
            tracks = KaraokeTracks(result.accompaniment, result.vocals, result.frames)
        }
    }

    fun seek(positionMs: Long) {
        val current = state.value
        if (current.phase != KaraokeStagePhase.READY && current.phase != KaraokeStagePhase.REVIEW) return
        val position = positionMs.coerceIn(0, current.durationMs)
        val wasPlaying = output != null
        releaseOutput()
        updatePosition(position)
        if (wasPlaying && position < current.durationMs) playFrom(position.toFrame())
    }

    fun togglePlayback() {
        val current = state.value
        if (current.phase != KaraokeStagePhase.READY && current.phase != KaraokeStagePhase.REVIEW) return
        if (output != null) {
            releaseOutput()
        } else {
            playFrom(if (current.positionMs >= current.durationMs) 0 else current.positionMs.toFrame())
        }
    }

    fun setPitch(semitones: Int) {
        val current = state.value
        val target = semitones.coerceIn(-4, 4)
        val stems = selection?.stems ?: return
        if (current.phase != KaraokeStagePhase.READY || current.pitch == target || output != null) return
        prepareTracks(stems, target)
    }

    private fun prepareTracks(stems: StemResult, target: Int) {
        mutableState.update { it.copy(phase = KaraokeStagePhase.PITCHING) }
        pitchJob = scope.launch {
            try {
                val prepared = prepareKaraokeTracks(context, stems, target)
                replaceTracks(prepared)
                mutableState.update { it.copy(phase = KaraokeStagePhase.READY, pitch = target) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Karaoke pitch preparation failed")
                mutableState.update { it.copy(phase = KaraokeStagePhase.READY, notice = KaraokeStageNotice.PITCH_FAILED) }
            }
        }
    }

    fun setBackingGain(value: Float) {
        val gain = value.coerceIn(0f, 1f)
        when (state.value.phase) {
            KaraokeStagePhase.READY -> songBackingGain = gain
            KaraokeStagePhase.REVIEW -> if (state.value.draft?.legacyMix == false) draftBackingGain = gain else return
            else -> return
        }
        mutableState.update { it.copy(backingGain = gain) }
    }

    fun setSecondaryGain(value: Float) {
        val gain = value.coerceIn(0f, 1f)
        when (state.value.phase) {
            KaraokeStagePhase.READY -> guideGain = gain
            KaraokeStagePhase.REVIEW -> if (state.value.draft?.legacyMix == false) voiceGain = gain else return
            else -> return
        }
        mutableState.update { it.copy(secondaryGain = gain) }
    }

    fun startRecording() {
        val currentSong = selection?.song ?: return
        val activeTracks = tracks ?: return
        val current = state.value
        if (current.phase != KaraokeStagePhase.READY || current.draft != null || loadingDraft) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showNotice(KaraokeStageNotice.CAPTURE_FAILED)
            return
        }
        releaseOutput()
        val startMs = songPositionMs.takeIf { it < current.durationMs } ?: 0
        val frame = startMs.toFrame()
        mutableState.update { it.copy(phase = KaraokeStagePhase.COUNTDOWN, countdown = 3, notice = null, recordingElapsedMs = 0) }
        countdownJob = scope.launch {
            for (number in 3 downTo 1) {
                mutableState.update { it.copy(countdown = number) }
                delay(1_000)
            }
            mutableState.update { it.copy(countdown = 0) }
            val take = KaraokeCapture()
            val microphoneReady = CompletableDeferred<Boolean>()
            capture = take
            takeNotice = null
            scope.launch { captureTake(take, microphoneReady, currentSong, activeTracks, frame, current.pitch, songBackingGain) }
            if (withTimeoutOrNull(1_500) { microphoneReady.await() } != true) {
                if (capture === take) {
                    takeNotice = KaraokeStageNotice.CAPTURE_FAILED
                    endCapture(interrupted = true)
                }
            } else if (capture === take && take.end.get() == null && !playFrom(frame)) {
                takeNotice = KaraokeStageNotice.PLAYBACK_FAILED
                endCapture(interrupted = true)
            }
        }
    }

    fun stopRecording() {
        if (capture != null) {
            endCapture(interrupted = false)
            releaseOutput()
        } else if (state.value.phase == KaraokeStagePhase.COUNTDOWN) {
            cancelCountdown()
        }
    }

    fun interrupt() {
        if (capture != null) endCapture(interrupted = true) else cancelCountdown()
        releaseOutput()
    }

    private suspend fun captureTake(
        take: KaraokeCapture,
        microphoneReady: CompletableDeferred<Boolean>,
        song: Song,
        activeTracks: KaraokeTracks,
        startFrame: Long,
        semitones: Int,
        gain: Float,
    ) {
        var savedUncompressed = false
        try {
            val compress = compressNewTake()
            val draft = withContext(Dispatchers.IO) {
                val jobContext = currentCoroutineContext()
                val dryVoice = File.createTempFile("karaoke-take-", ".pcm", context.cacheDir)
                try {
                    val recorded = captureKaraokeVoice(
                        dryVoice,
                        take,
                        jobContext::ensureActive,
                        onMicrophoneStarted = { microphoneReady.complete(true) },
                    ) {
                        scope.launch {
                            if (capture === take && take.end.get() == null) {
                                mutableState.update { it.copy(phase = KaraokeStagePhase.RECORDING) }
                            }
                        }
                    }
                    val end = checkNotNull(take.end.get())
                    val window = checkNotNull(KaraokePcmWindow.resolve(
                        recorded.playbackClock, recorded.startNanos, end.timeNanos, recorded.frames,
                        activeTracks.frames, end.lastBackingPositionMs, startFrame,
                    ))
                    withContext(Dispatchers.Main.immediate) {
                        releaseOutput()
                        mutableState.update { it.copy(phase = KaraokeStagePhase.FINISHING, countdown = 0) }
                    }
                    store.seal(
                        song.title, end.interrupted, semitones, activeTracks.backing, dryVoice,
                        window, gain, compress = compress, checkCancellation = jobContext::ensureActive,
                    )
                } finally {
                    dryVoice.delete()
                }
            }
            draftBackingGain = draft.backingGain
            voiceGain = 1f
            mutableState.update { it.copy(draft = draft) }
            savedUncompressed = compress && !draft.compressed
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Timber.w(error, "Karaoke take could not be prepared")
            if (stageOpen) showNotice(takeNotice ?: if (error is UnsupportedKaraokeInput) {
                KaraokeStageNotice.ROUTE_UNSUPPORTED
            } else {
                KaraokeStageNotice.CAPTURE_FAILED
            })
        } finally {
            microphoneReady.complete(false)
            capture = null
            takeNotice = null
            releaseOutput()
            mutableState.update { it.copy(phase = KaraokeStagePhase.READY, countdown = 0) }
            val requested = pendingSelection
            pendingSelection = null
            if (!stageOpen) {
                resetStudio()
            } else if (requested != null) {
                resetStudio()
                open(requested.song, requested.stems, requested.positionMs)
            } else if (state.value.draft != null) {
                openDraft()
                if (savedUncompressed) showNotice(KaraokeStageNotice.SAVED_UNCOMPRESSED)
            }
        }
    }

    fun openDraft() {
        stageOpen = true
        draftRequested = true
        val draft = state.value.draft ?: return
        if (state.value.phase != KaraokeStagePhase.READY) return
        releaseOutput()
        draftRequested = false
        if (!draft.compressed) {
            showDraft(draft)
            return
        }
        mutableState.update { it.copy(phase = KaraokeStagePhase.FINISHING, notice = null) }
        reviewJob = scope.launch {
            var directory: File? = null
            try {
                val rendered = withContext(Dispatchers.IO) {
                    val work = Files.createTempDirectory(context.cacheDir.toPath(), "karaoke-pitch-").toFile()
                    directory = work
                    draft.materialize(work, currentCoroutineContext()::ensureActive)
                }
                if (stageOpen) {
                    reviewDirectory = directory
                    reviewAudio = rendered
                    directory = null
                    showDraft(draft)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Could not open compressed karaoke draft")
                if (stageOpen) mutableState.update {
                    it.copy(phase = KaraokeStagePhase.READY, notice = KaraokeStageNotice.PLAYBACK_FAILED)
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { directory?.deleteRecursively() }
            }
        }
    }

    private fun showDraft(draft: KaraokeDraft) {
        mutableState.update {
            it.copy(
                phase = KaraokeStagePhase.REVIEW,
                positionMs = 0,
                durationMs = draft.frames.toPositionMs(),
                backingGain = if (draft.legacyMix) 1f else draftBackingGain,
                secondaryGain = voiceGain,
                notice = null,
            )
        }
    }

    fun closeDraft() {
        if (state.value.phase != KaraokeStagePhase.REVIEW) return
        releaseOutput()
        releaseReviewAudio()
        mutableState.update {
            it.copy(
                phase = KaraokeStagePhase.READY,
                positionMs = songPositionMs,
                durationMs = tracks?.frames?.toPositionMs() ?: 0,
                backingGain = songBackingGain,
                secondaryGain = guideGain,
                notice = null,
            )
        }
    }

    fun discardDraft() {
        if (state.value.phase != KaraokeStagePhase.REVIEW || storageJob?.isCompleted == false) return
        releaseOutput()
        mutableState.update { it.copy(phase = KaraokeStagePhase.FINISHING) }
        storageJob = scope.launch {
            try {
                withContext(Dispatchers.IO) { store.discard() }
                mutableState.update { it.copy(draft = null) }
                if (stageOpen && state.value.phase == KaraokeStagePhase.FINISHING) {
                    mutableState.update { it.copy(phase = KaraokeStagePhase.REVIEW) }
                    closeDraft()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Karaoke draft could not be discarded")
                if (stageOpen) {
                    mutableState.update { it.copy(phase = KaraokeStagePhase.REVIEW, notice = KaraokeStageNotice.EXPORT_FAILED) }
                }
            }
        }
    }

    fun export(folder: Uri, format: KaraokeExportFormat) {
        val review = state.value
        val draft = review.draft ?: return
        if (review.phase != KaraokeStagePhase.REVIEW || storageJob?.isCompleted == false) return
        releaseOutput()
        mutableState.update { it.copy(phase = KaraokeStagePhase.EXPORTING, notice = null) }
        storageJob = scope.launch {
            var notice: KaraokeStageNotice? = null
            try {
                exportKaraoke(context, folder, draft, format, review.backingGain, review.secondaryGain)
                notice = KaraokeStageNotice.EXPORTED
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Karaoke export failed")
                notice = KaraokeStageNotice.EXPORT_FAILED
            } finally {
                if (stageOpen && state.value.phase == KaraokeStagePhase.EXPORTING) {
                    mutableState.update { it.copy(phase = KaraokeStagePhase.REVIEW, notice = notice) }
                }
            }
        }
    }

    fun clearError() {
        mutableState.update { it.copy(notice = null) }
    }

    fun cancelExport() {
        if (state.value.phase != KaraokeStagePhase.EXPORTING) return
        storageJob?.cancel()
    }

    fun leave() {
        stageOpen = false
        draftRequested = false
        pendingSelection = null
        interrupt()
        pitchJob?.cancel()
        reviewJob?.cancel()
        cancelExport()
        if (capture == null) resetStudio()
    }

    private fun playFrom(frame: Long): Boolean {
        val current = state.value
        val reviewing = current.phase == KaraokeStagePhase.REVIEW
        val activeTracks = tracks
        val draft = reviewAudio ?: current.draft
        val backing = (if (reviewing) draft?.backing else activeTracks?.backing) ?: return false
        val frames = (if (reviewing) draft?.frames else activeTracks?.frames) ?: return false
        val secondary = if (reviewing) draft?.voice else activeTracks?.vocals
        val source = try {
            KaraokePcmSource(
                backing, 0, frames, secondary, 0, if (reviewing) 1 else 2,
                { state.value.backingGain }, { state.value.secondaryGain },
            )
        } catch (error: Exception) {
            Timber.w(error, "Karaoke playback source could not be opened")
            showNotice(KaraokeStageNotice.PLAYBACK_FAILED)
            return false
        }
        lateinit var next: KaraokeOutput
        next = KaraokeOutput(
            context, scope, source,
            onEnd = { onPlaybackStopped(next, interrupted = false) },
            onInterrupted = { onPlaybackStopped(next, interrupted = true) },
        )
        pauseMusic()
        if (!next.start(frame)) {
            next.close()
            showNotice(KaraokeStageNotice.PLAYBACK_FAILED)
            return false
        }
        output = next
        updatePosition(frame.toPositionMs())
        mutableState.update { it.copy(isPlaying = true) }
        outputClockJob = scope.launch {
            while (output === next) {
                updatePosition(next.position.toPositionMs())
                val take = capture
                if (take != null && take.end.get() == null) {
                    val elapsed = (next.position - frame).coerceAtLeast(0).toPositionMs()
                    mutableState.update { it.copy(recordingElapsedMs = elapsed) }
                    val clock = next.clock()
                    if (clock != null) {
                        if (!next.canRecord) {
                            takeNotice = KaraokeStageNotice.ROUTE_UNSUPPORTED
                            endCapture(interrupted = true)
                            releaseOutput()
                            break
                        }
                        take.outputClock = clock
                    } else {
                        val lastClock = take.outputClock
                        if (lastClock != null && System.nanoTime() - lastClock.timeNanos > OUTPUT_CLOCK_GRACE_NANOS) {
                            endCapture(interrupted = true, lastBackingPositionMs = lastClock.positionMs)
                            releaseOutput()
                            break
                        }
                    }
                }
                delay(if (take?.isAligning == true) 10 else 40)
            }
        }
        return true
    }

    private fun onPlaybackStopped(finished: KaraokeOutput, interrupted: Boolean) {
        if (output !== finished) return
        endCapture(interrupted)
        releaseOutput()
    }

    private fun endCapture(interrupted: Boolean, lastBackingPositionMs: Long? = output?.position?.toPositionMs()) {
        val take = capture ?: return
        take.stop(interrupted, lastBackingPositionMs = lastBackingPositionMs)
        mutableState.update { it.copy(phase = KaraokeStagePhase.FINISHING, countdown = 0) }
    }

    private fun cancelCountdown() {
        if (state.value.phase != KaraokeStagePhase.COUNTDOWN) return
        countdownJob?.cancel()
        mutableState.update { it.copy(phase = KaraokeStagePhase.READY, countdown = 0) }
    }

    private fun releaseOutput() {
        val active = output ?: return
        output = null
        outputClockJob?.cancel()
        updatePosition(active.position.toPositionMs())
        active.close()
        mutableState.update { it.copy(isPlaying = false) }
    }

    private fun updatePosition(positionMs: Long) {
        if (state.value.phase != KaraokeStagePhase.REVIEW && state.value.phase != KaraokeStagePhase.EXPORTING) {
            songPositionMs = positionMs
        }
        mutableState.update { it.copy(positionMs = positionMs) }
    }

    private fun showNotice(notice: KaraokeStageNotice) {
        mutableState.update { it.copy(notice = notice) }
    }

    private fun replaceTracks(prepared: KaraokeTracks?) {
        val old = tracks
        tracks = prepared
        if (old?.temporaryDir != null && old.temporaryDir != prepared?.temporaryDir) {
            val directory = old.temporaryDir
            scope.launch(Dispatchers.IO) { directory.deleteRecursively() }
        }
    }

    private fun releaseReviewAudio() {
        reviewAudio = null
        reviewDirectory?.let { directory -> scope.launch(Dispatchers.IO) { directory.deleteRecursively() } }
        reviewDirectory = null
    }

    private fun resetStudio() {
        releaseOutput()
        pitchJob?.cancel()
        replaceTracks(null)
        releaseReviewAudio()
        stemFiles?.close()
        stemFiles = null
        selection = null
        songPositionMs = 0
        songBackingGain = 0.8f
        guideGain = 0f
        mutableState.update { KaraokeStageState(draft = it.draft) }
    }
}

private fun Long.toPositionMs(): Long = this * 1_000 / STEM_SAMPLE_RATE
private fun Long.toFrame(): Long = this * STEM_SAMPLE_RATE / 1_000
