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
import com.pisces312.piscesplayer.data.rhythm.RHYTHM_AUDIO_ATTRIBUTES
import com.pisces312.piscesplayer.data.rhythm.RhythmAudioClock
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoAudio
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoClip
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoMode
import io.github.pisces312.inference.pcm.RhythmPcmAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

internal enum class TalkingPianoPhase { READY, RECORDING, CONVERTING, SAVING }

internal class TalkingPianoSession(
    private val context: Context,
    private val scope: CoroutineScope,
    private val separation: StemSeparation,
    private val pauseMusic: () -> Unit,
    private val notify: (Int) -> Unit,
) {
    var phase by mutableStateOf(TalkingPianoPhase.READY)
        private set
    var clip by mutableStateOf<TalkingPianoClip?>(null)
        private set
    var mode by mutableStateOf(TalkingPianoMode.PIANO)
        private set
    var positionMs by mutableFloatStateOf(0f)
        private set
    var playing by mutableStateOf(false)
        private set

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focus: AudioFocusRequest? = null
    private var clock: RhythmAudioClock? = null
    private var job: Job? = null
    private var finishRecording: CompletableDeferred<Unit>? = null

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun record() {
        if (phase != TalkingPianoPhase.READY) return
        pauseMusic()
        val finish = CompletableDeferred<Unit>()
        finishRecording = finish
        load(TalkingPianoPhase.RECORDING, R.string.talking_piano_record_error) {
            TalkingPianoAudio.record { finish.isCompleted }
        }
    }

    fun finishRecording() {
        finishRecording?.complete(Unit)
    }

    fun importAudio(uri: Uri) = load(TalkingPianoPhase.CONVERTING, R.string.talking_piano_import_error) {
        TalkingPianoAudio.importAudio(context, uri)
    }

    fun importVocals(song: Song) = load(TalkingPianoPhase.CONVERTING, R.string.talking_piano_vocals_error) {
        separation.withSavedVocals(song) { vocals ->
            TalkingPianoAudio.importAudio(context, Uri.fromFile(vocals))
        }
    }

    private fun load(start: TalkingPianoPhase, @StringRes sourceError: Int, source: suspend () -> RhythmPcmAudio) {
        if (phase != TalkingPianoPhase.READY) return
        pause()
        phase = start
        job = scope.launch {
            var error = sourceError
            try {
                val original = source()
                phase = TalkingPianoPhase.CONVERTING
                error = R.string.talking_piano_convert_error
                val result = TalkingPianoAudio.convert(context, original)
                if (result == null) {
                    notify(R.string.talking_piano_no_notes)
                } else {
                    clip = result
                    mode = TalkingPianoMode.PIANO
                    positionMs = 0f
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Talking piano audio processing failed")
                notify(error)
            } finally {
                finishRecording = null
                phase = TalkingPianoPhase.READY
            }
        }
    }

    fun save(uri: Uri) {
        val midi = clip?.midi ?: return
        if (phase != TalkingPianoPhase.READY) return
        phase = TalkingPianoPhase.SAVING
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                    output.use { it.write(midi) }
                }
                notify(R.string.talking_piano_saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Talking piano MIDI export failed")
                notify(R.string.talking_piano_save_error)
            } finally {
                phase = TalkingPianoPhase.READY
            }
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

    fun select(newMode: TalkingPianoMode) {
        if (newMode == mode || phase != TalkingPianoPhase.READY) return
        val resume = playing
        if (resume) updatePosition()
        mode = newMode
        if (resume && playing) playFromPosition()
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

    fun updatePosition() {
        val active = clock ?: return
        val duration = clip?.durationMs ?: return
        try {
            check(!active.playbackFailed)
            positionMs = active.nowMs().toFloat().coerceIn(0f, duration.toFloat())
            if (active.finished) {
                positionMs = duration.toFloat()
                stopOutput()
            }
        } catch (e: Exception) {
            playbackError(e)
        }
    }

    fun pause() {
        updatePosition()
        stopOutput()
    }

    fun background() {
        pause()
        if (phase == TalkingPianoPhase.RECORDING) job?.cancel()
    }

    fun close() {
        stopOutput()
        job?.cancel()
    }

    private fun playFromPosition() {
        val audio = clip?.audio(mode) ?: return
        try {
            releaseClock()
            if (focus == null) {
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
            val output = RhythmAudioClock(audio)
            clock = output
            output.seekTo(positionMs.toDouble())
            output.resume()
            check(output.isPlaying && !output.playbackFailed)
            playing = true
        } catch (e: Exception) {
            playbackError(e)
        }
    }

    private fun playbackError(e: Exception) {
        Timber.w(e, "Talking piano playback failed")
        stopOutput()
        notify(R.string.talking_piano_play_error)
    }

    private fun releaseClock() {
        val previous = clock
        clock = null
        previous?.release()
    }

    private fun stopOutput() {
        playing = false
        runCatching { releaseClock() }.onFailure { Timber.w(it, "Could not release talking piano audio output") }
        val request = focus
        focus = null
        if (request != null) audioManager.abandonAudioFocusRequest(request)
    }
}
