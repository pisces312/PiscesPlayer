package com.pisces312.piscesplayer.presentation.talkingpiano

import android.Manifest
import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import androidx.annotation.RequiresPermission
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.preferences.UserPreferencesRepository
import com.pisces312.piscesplayer.data.rhythm.RHYTHM_AUDIO_ATTRIBUTES
import com.pisces312.piscesplayer.data.rhythm.RhythmAudioClock
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.talkingpiano.RecordingWaveform
import com.pisces312.piscesplayer.data.talkingpiano.SavedVocalRange
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoAudio
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoClip
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoHistory
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoKeys
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoMode
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoResult
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoSource
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoTimbre
import com.pisces312.piscesplayer.data.talkingpiano.VocalRange
import com.pisces312.piscesplayer.data.talkingpiano.VocalWaveform
import com.pisces312.piscesplayer.data.talkingpiano.recordingTitle
import com.pisces312.piscesplayer.inference.inferenceEntryPoint
import io.github.pisces312.inference.pcm.RhythmPcmAudio
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

internal enum class TalkingPianoPhase { READY, RECORDING, CONVERTING, TITLING, LOADING_VOCALS, OPENING_RESULT, SAVING }

internal class TalkingPianoSession(
    private val context: Context,
    private val scope: CoroutineScope,
    private val separation: StemSeparation,
    private val preferences: UserPreferencesRepository,
    private val findSong: (String) -> Song?,
    private val pauseMusic: () -> Unit,
    private val notify: (Int) -> Unit,
) {
    var phase by mutableStateOf(TalkingPianoPhase.READY)
        private set
    var clip by mutableStateOf<TalkingPianoClip?>(null)
        private set
    var title by mutableStateOf<String?>(null)
        private set
    var mode by mutableStateOf(TalkingPianoMode.SYNTHESIZED)
        private set
    var pendingTimbre by mutableStateOf<TalkingPianoTimbre?>(null)
        private set
    var positionMs by mutableFloatStateOf(0f)
        private set
    var playing by mutableStateOf(false)
        private set
    var history by mutableStateOf<List<TalkingPianoResult>?>(null)
        private set
    var vocalSong by mutableStateOf<Song?>(null)
        private set
    var vocalWaveform by mutableStateOf<VocalWaveform?>(null)
        private set
    var previewing by mutableStateOf(false)
        private set
    var previewLoading by mutableStateOf(false)
        private set
    var previewPositionMs by mutableFloatStateOf(0f)
        private set
    var keysAvailable by mutableStateOf<Boolean?>(null)
        private set
    val keysReady: Boolean get() = keysAvailable == true
    var pressedPitches by mutableStateOf(emptySet<Int>())
        private set

    private val store = TalkingPianoHistory(File(context.noBackupFilesDir, "talking-piano"))
    private val meter = MutableStateFlow(RecordingWaveform())
    val recording = meter.asStateFlow()

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focus: AudioFocusRequest? = null
    private var clock: RhythmAudioClock? = null
    private var job: Job? = null
    private var finishRecording: CompletableDeferred<Unit>? = null
    private var previewJob: Job? = null
    private var previewRequest: Any? = null
    private var timbreJob: Job? = null
    private var timbreRequest: Any? = null
    private var keysJob: Job? = null
    private var keys: TalkingPianoKeys? = null

    init {
        scope.launch {
            val entries = store.list()
            if (history == null) history = entries
        }
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun record() {
        if (phase != TalkingPianoPhase.READY) return
        pauseMusic()
        meter.value = RecordingWaveform()
        val finish = CompletableDeferred<Unit>()
        finishRecording = finish
        convert(TalkingPianoPhase.RECORDING, R.string.talking_piano_record_error) {
            val audio = TalkingPianoAudio.record({ finish.isCompleted }) { meter.value = it }
            audio to TalkingPianoSource()
        }
    }

    fun finishRecording() {
        finishRecording?.complete(Unit)
    }

    fun cancelRecording() {
        if (phase == TalkingPianoPhase.RECORDING) job?.cancel()
    }

    fun importAudio(uri: Uri) = convert(TalkingPianoPhase.CONVERTING, R.string.talking_piano_import_error) {
        val audio = TalkingPianoAudio.importAudio(context, uri)
        val name = TalkingPianoAudio.displayName(context, uri)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.talking_piano_history_local_audio)
        audio to TalkingPianoSource(name = name)
    }

    fun openVocals(song: Song) {
        if (phase != TalkingPianoPhase.READY) return
        cancelTimbreChange()
        pause()
        vocalSong = song
        vocalWaveform = null
        work(TalkingPianoPhase.LOADING_VOCALS, R.string.talking_piano_vocals_error) {
            vocalWaveform = separation.withSavedVocals(song) {
                TalkingPianoAudio.waveform(context, Uri.fromFile(it))
            }
        }
    }

    fun closeVocals() {
        stopVocalPreview()
        if (phase == TalkingPianoPhase.LOADING_VOCALS) job?.cancel()
        vocalSong = null
        vocalWaveform = null
    }

    fun importVocals(range: VocalRange) {
        val song = vocalSong ?: return
        closeVocals()
        convert(TalkingPianoPhase.CONVERTING, R.string.talking_piano_vocals_error) {
            val audio = decodeVocals(song, range)
            audio to TalkingPianoSource(song.title, SavedVocalRange(song.contentUriString, range))
        }
    }

    fun toggleVocalPreview(range: VocalRange) {
        val song = vocalSong ?: return
        if (previewing || previewLoading) {
            stopVocalPreview()
            return
        }
        if (phase != TalkingPianoPhase.READY) return
        val request = Any()
        previewRequest = request
        previewLoading = true
        previewPositionMs = 0f
        previewJob = scope.launch {
            try {
                val audio = decodeVocals(song, range)
                clock = startOutput(audio, 0f)
                previewing = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                playbackError(e)
            } finally {
                if (previewRequest === request) previewLoading = false
            }
        }
    }

    fun stopVocalPreview() {
        previewRequest = null
        previewJob?.cancel()
        previewJob = null
        previewLoading = false
        if (previewing) stopOutput()
        previewPositionMs = 0f
    }

    private suspend fun decodeVocals(song: Song, range: VocalRange): RhythmPcmAudio =
        separation.withSavedVocals(song) {
            TalkingPianoAudio.importAudio(context, Uri.fromFile(it), range.startMs, range.durationMs)
        }

    private fun convert(
        start: TalkingPianoPhase,
        @StringRes sourceError: Int,
        source: suspend () -> Pair<RhythmPcmAudio, TalkingPianoSource>,
    ) {
        if (phase != TalkingPianoPhase.READY) return
        cancelTimbreChange()
        pause()
        work(start, R.string.talking_piano_convert_error) {
            val (original, info) = try {
                source()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Could not open Talking Piano source")
                notify(sourceError)
                return@work
            }
            phase = TalkingPianoPhase.CONVERTING
            val (result, sourceInfo) = coroutineScope {
                val autoTitle = if (start == TalkingPianoPhase.RECORDING) async { recognizeTitle(original) } else null
                val converted = TalkingPianoAudio.convert(context, original, preferredTimbre())
                if (converted == null) {
                    autoTitle?.cancel()
                    return@coroutineScope null to info
                }
                if (autoTitle?.isCompleted == false) phase = TalkingPianoPhase.TITLING
                converted to info.copy(name = autoTitle?.await() ?: info.name)
            }
            if (result == null) {
                notify(R.string.talking_piano_no_notes)
                return@work
            }
            try {
                val saved = store.save(result.midi, result.durationMs, sourceInfo)
                history = history?.let { entries -> listOf(saved) + entries.filterNot { it.id == saved.id } } ?: store.list()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Could not save Talking Piano history")
                notify(R.string.talking_piano_history_save_error)
            }
            show(result, sourceInfo)
        }
    }

    private suspend fun recognizeTitle(original: RhythmPcmAudio): String? = try {
        withTimeoutOrNull(12_000) {
            inferenceEntryPoint(context).inferenceClient().speechIfInstalled(original)?.let(::recordingTitle)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.d(e, "Could not generate a title for the Talking Piano recording")
        null
    }

    fun openResult(result: TalkingPianoResult) {
        if (phase != TalkingPianoPhase.READY) return
        cancelTimbreChange()
        pause()
        work(TalkingPianoPhase.OPENING_RESULT, R.string.talking_piano_history_open_error) {
            val midi = store.read(result)
            val original = result.source.vocals?.let { vocals ->
                val song = findSong(vocals.songUri) ?: return@let null
                try {
                    decodeVocals(song, vocals.range)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.d(e, "Original vocals for Talking Piano history are unavailable")
                    null
                }
            }
            show(TalkingPianoAudio.restore(context, midi, result.durationMs, original, preferredTimbre()), result.source)
        }
    }

    fun deleteResult(result: TalkingPianoResult) {
        if (phase != TalkingPianoPhase.READY) return
        work(TalkingPianoPhase.SAVING, R.string.talking_piano_history_delete_error) {
            store.delete(result)
            history = history?.filterNot { it.id == result.id }
        }
    }

    private fun show(result: TalkingPianoClip, source: TalkingPianoSource) {
        val needsKeys = clip?.timbre != result.timbre || (keys == null && keysJob?.isActive != true)
        clip = result
        title = source.name
        mode = TalkingPianoMode.SYNTHESIZED
        positionMs = 0f
        if (needsKeys) prepareKeys(result.timbre)
    }

    private suspend fun preferredTimbre(): TalkingPianoTimbre =
        clip?.timbre ?: TalkingPianoTimbre.fromId(preferences.talkingPianoTimbreIdFlow.first())

    private fun prepareKeys(timbre: TalkingPianoTimbre) {
        keysJob?.cancel()
        keys?.close()
        keys = null
        pressedPitches = emptySet()
        if (clock == null) releaseFocus()
        keysAvailable = null
        keysJob = scope.launch {
            var preparing: TalkingPianoKeys? = null
            try {
                val player = TalkingPianoKeys(context)
                preparing = player
                player.prepare(timbre)
                keys = player
                keysAvailable = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Could not prepare Talking Piano keys")
                keysAvailable = false
                notify(R.string.talking_piano_keys_error)
            } finally {
                if (keys !== preparing) preparing?.close()
            }
        }
    }

    private fun work(start: TalkingPianoPhase, @StringRes error: Int, run: suspend () -> Unit) {
        phase = start
        job = scope.launch {
            try {
                run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Talking Piano operation failed")
                notify(error)
                if (start == TalkingPianoPhase.LOADING_VOCALS) closeVocals()
            } finally {
                finishRecording = null
                phase = TalkingPianoPhase.READY
            }
        }
    }

    fun save(uri: Uri) {
        val midi = clip?.midi ?: return
        if (phase != TalkingPianoPhase.READY) return
        work(TalkingPianoPhase.SAVING, R.string.talking_piano_save_error) {
            withContext(Dispatchers.IO) {
                val output = checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                output.use { it.write(midi) }
            }
            notify(R.string.talking_piano_saved)
        }
    }

    fun togglePlayback() {
        val duration = clip?.durationMs ?: return
        if (phase != TalkingPianoPhase.READY) return
        if (playing) {
            pause()
        } else {
            if (positionMs >= duration) positionMs = 0f
            playFromPosition()
        }
    }

    fun selectOriginal() {
        if (phase != TalkingPianoPhase.READY || clip?.hasOriginal != true) return
        cancelTimbreChange()
        if (mode != TalkingPianoMode.ORIGINAL) switchMode(TalkingPianoMode.ORIGINAL)
    }

    fun selectTimbre(timbre: TalkingPianoTimbre) {
        val current = clip ?: return
        if (phase != TalkingPianoPhase.READY || timbre == pendingTimbre) return
        cancelTimbreChange()
        if (timbre == current.timbre) {
            if (mode != TalkingPianoMode.SYNTHESIZED) switchMode(TalkingPianoMode.SYNTHESIZED)
            return
        }
        val request = Any()
        timbreRequest = request
        pendingTimbre = timbre
        timbreJob = scope.launch {
            try {
                val audio = TalkingPianoAudio.renderTimbre(context, current.notes, current.durationMs, timbre, current.midi)
                preferences.setTalkingPianoTimbreId(timbre.id)
                clip = current.copy(timbre = timbre, synthesized = audio)
                prepareKeys(timbre)
                switchMode(TalkingPianoMode.SYNTHESIZED)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Could not change Talking Piano timbre")
                notify(R.string.talking_piano_timbre_error)
            } finally {
                if (timbreRequest === request) {
                    timbreRequest = null
                    pendingTimbre = null
                    timbreJob = null
                }
            }
        }
    }

    private fun cancelTimbreChange() {
        timbreRequest = null
        pendingTimbre = null
        timbreJob?.cancel()
        timbreJob = null
    }

    private fun switchMode(newMode: TalkingPianoMode) {
        if (playing) updatePosition()
        mode = newMode
        if (playing) playFromPosition()
    }

    fun seek(ms: Float) {
        val duration = clip?.durationMs ?: return
        positionMs = ms.coerceIn(0f, duration.toFloat())
        if (!playing) return
        if (positionMs < duration) {
            playFromPosition()
        } else {
            stopOutput()
        }
    }

    fun updatePressedPitches(pitches: Set<Int>) {
        val player = keys ?: return
        if (pitches == pressedPitches) return
        if (pitches.isNotEmpty() && (!keysReady || phase != TalkingPianoPhase.READY || vocalSong != null)) return
        try {
            if (pitches.isNotEmpty()) requestFocus()
            (pressedPitches - pitches).forEach(player::release)
            (pitches - pressedPitches).forEach(player::press)
            pressedPitches = pitches
            if (pitches.isEmpty() && clock == null) releaseFocus()
        } catch (e: Exception) {
            playbackError(e)
        }
    }

    fun updatePosition() {
        val active = clock ?: return
        try {
            check(!active.playbackFailed)
            if (previewing) {
                previewPositionMs = active.nowMs().toFloat()
                if (active.finished) {
                    active.seekTo(0.0)
                    if (!active.isPlaying) active.resume()
                }
            } else {
                val duration = clip?.durationMs ?: return
                positionMs = active.nowMs().toFloat().coerceIn(0f, duration.toFloat())
                if (active.finished) {
                    positionMs = duration.toFloat()
                    releaseClock()
                    playing = false
                    if (pressedPitches.isEmpty()) releaseFocus()
                }
            }
        } catch (e: Exception) {
            playbackError(e)
        }
    }

    fun pause() {
        if (playing) updatePosition()
        stopVocalPreview()
        stopOutput()
    }

    fun background() {
        pause()
        cancelRecording()
    }

    fun close() {
        pause()
        job?.cancel()
        cancelTimbreChange()
        keysJob?.cancel()
        val player = keys
        keys = null
        player?.close()
    }

    private fun playFromPosition() {
        val audio = clip?.audio(mode) ?: return
        try {
            releaseClock()
            clock = startOutput(audio, positionMs)
            playing = true
        } catch (e: Exception) {
            playbackError(e)
        }
    }

    private fun startOutput(audio: RhythmPcmAudio, position: Float): RhythmAudioClock {
        requestFocus()
        val output = RhythmAudioClock(audio)
        try {
            output.seekTo(position.toDouble())
            output.resume()
            check(output.isPlaying && !output.playbackFailed)
            return output
        } catch (e: Exception) {
            output.release()
            throw e
        }
    }

    private fun requestFocus() {
        if (focus != null) return
        pauseMusic()
        lateinit var request: AudioFocusRequest
        request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(RHYTHM_AUDIO_ATTRIBUTES)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change -> if (change < 0 && focus === request) pause() }
            .build()
        check(audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        focus = request
    }

    private fun playbackError(e: Exception) {
        Timber.w(e, "Talking Piano playback failed")
        stopOutput()
        notify(R.string.talking_piano_play_error)
    }

    private fun releaseClock() {
        val previous = clock
        clock = null
        previous?.release()
    }

    private fun releaseFocus() {
        val request = focus
        focus = null
        if (request != null) audioManager.abandonAudioFocusRequest(request)
    }

    private fun stopOutput() {
        playing = false
        previewing = false
        keys?.stop()
        pressedPitches = emptySet()
        runCatching { releaseClock() }.onFailure { Timber.w(it, "Could not release Talking Piano audio output") }
        releaseFocus()
    }
}
