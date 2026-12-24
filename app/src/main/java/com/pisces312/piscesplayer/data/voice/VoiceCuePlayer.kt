package com.pisces312.piscesplayer.data.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.pisces312.piscesplayer.R
import timber.log.Timber

/**
 * Plays the short wake cue on the media route without requesting or abandoning audio focus:
 * DualPlayerEngine keeps its AUDIOFOCUS_GAIN for the whole turn, and a transient focus loss
 * would invalidate the voice playback turn.
 */
internal class VoiceCuePlayer(context: Context) {
    private val soundPool = SoundPool.Builder()
        .setMaxStreams(1)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    @Volatile private var loadedSoundId = 0
    @Volatile private var streamId = 0
    @Volatile private var released = false

    init {
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            loadedSoundId = if (status == 0) sampleId else 0
            if (status != 0) Timber.w("Wake cue sound failed to load: status=$status")
        }
        soundPool.load(context.applicationContext, R.raw.voice_wake, 1)
    }

    fun play() {
        val id = loadedSoundId
        if (released || id == 0) return
        runCatching {
            streamId = soundPool.play(id, VOLUME, VOLUME, 1, 0, 1f)
        }.onFailure { Timber.w(it, "Wake cue playback failed") }
    }

    fun stop() {
        val active = streamId
        streamId = 0
        if (active != 0) runCatching { soundPool.stop(active) }
    }

    fun release() {
        if (released) return
        released = true
        stop()
        runCatching { soundPool.release() }
    }

    private companion object {
        const val VOLUME = 0.85f
    }
}
