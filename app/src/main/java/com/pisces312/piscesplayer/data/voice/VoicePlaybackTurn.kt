package com.pisces312.piscesplayer.data.voice

/** Owned by the playback thread. A turn is consumed before any action changes playback. */
internal class VoicePlaybackTurn {
    private var nextId = 0L
    private var active: Long? = null
    private var wasPlaying = false

    fun begin(wasPlaying: Boolean): Long = (++nextId).also {
        active = it
        this.wasPlaying = wasPlaying
    }

    fun invalidate() { active = null }

    fun consume(id: Long): Boolean? {
        if (id != active) return null
        invalidate()
        return wasPlaying
    }
}
