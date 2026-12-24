package com.pisces312.piscesplayer.data.voice

import kotlin.math.log10

internal const val VOICE_COMMAND_WINDOW_MS = 4_000L
internal const val VOICE_CUE_SETTLE_MS = 100L
internal const val VOICE_LEVEL_BARS = 9
internal val VOICE_ZERO_LEVELS: List<Float> = List(VOICE_LEVEL_BARS) { 0f }

private const val CUE_SOUND_DURATION_MS = 220L
private const val CUE_TAIL_GUARD_MS = 120L
private const val NO_SOUND_SETTLE_MS = 120L

internal data class VoiceTurnStart(val id: Long, val wasPlaying: Boolean)

/** Delay before the command window opens, keeping mic input away from cue or pause tails. */
internal fun voiceCueLeadInMs(soundEnabled: Boolean): Long =
    if (soundEnabled) VOICE_CUE_SETTLE_MS + CUE_SOUND_DURATION_MS + CUE_TAIL_GUARD_MS else NO_SOUND_SETTLE_MS

/** Maps speech RMS energy (-45 dB..-15 dBFS) to a smoothed 0..1 bar level. */
internal fun voiceLevelFromRms(rms: Double, previous: Float): Float {
    val db = 20.0 * log10(rms.coerceAtLeast(1e-4))
    val level = ((db + 45.0) / 30.0).coerceIn(0.0, 1.0).toFloat()
    return previous * 0.5f + level * 0.5f
}

/** Owned by the playback thread. A turn is consumed before any action changes playback. */
internal class VoicePlaybackTurn {
    private var nextId = 0L
    private var active: Long? = null
    private var wasPlaying = false

    fun begin(wasPlaying: Boolean): Long = (++nextId).also {
        active = it
        this.wasPlaying = wasPlaying
    }

    /** Returns true only when an active turn was actually invalidated. */
    fun invalidate(): Boolean {
        val hadActive = active != null
        active = null
        return hadActive
    }

    fun consume(id: Long): Boolean? {
        if (id != active) return null
        invalidate()
        return wasPlaying
    }
}
