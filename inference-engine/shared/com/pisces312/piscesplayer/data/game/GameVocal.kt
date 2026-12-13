package com.pisces312.piscesplayer.data.game

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

internal enum class VocalNoteProfile(val minimumSeconds: Double, val energyScale: Float) {
    CLEAN(0.075, 1.5f),
    STANDARD(0.040, 1f),
    DETAILED(0.030, 0.65f),
}

private const val VOCAL_RMS_FRAMES = GAME_SAMPLE_RATE / 100
private const val VOCAL_SILENCE_BLOCKS = 16

/** Discard quiet bleed and preserve sustained silence inside GAME detections. */
internal fun filterVocalNotes(
    wave: FloatArray,
    notes: List<GameNote>,
    profile: VocalNoteProfile = VocalNoteProfile.STANDARD,
): List<GameNote> {
    if (notes.isEmpty()) return notes
    val rms = FloatArray((wave.size + VOCAL_RMS_FRAMES - 1) / VOCAL_RMS_FRAMES) { index ->
        val start = index * VOCAL_RMS_FRAMES
        val end = minOf(start + VOCAL_RMS_FRAMES, wave.size)
        var power = 0.0
        for (frame in start until end) power += wave[frame] * wave[frame]
        sqrt(power / (end - start)).toFloat()
    }
    val sorted = rms.sortedArray()
    val threshold = maxOf(0.0015f, sorted[(sorted.lastIndex * 0.95).toInt()] * 0.035f) * profile.energyScale
    return buildList {
        for (note in notes) {
            if (note.pitch !in 0..127 || note.end - note.start < profile.minimumSeconds) continue
            val start = floor(note.start * 100).toInt().coerceIn(0, rms.size)
            val end = ceil(note.end * 100).toInt().coerceIn(start, rms.size)
            val active = (start until end).count { rms[it] >= threshold }
            if (active < maxOf(3, (end - start) / 5)) continue

            // Use a lower threshold for splitting so a quiet syllable is kept intact.
            val silenceThreshold = threshold * 0.45f
            var from = note.start
            var block = start
            while (block < end) {
                if (rms[block] >= silenceThreshold) {
                    block++
                    continue
                }
                val quietStart = block
                while (block < end && rms[block] < silenceThreshold) block++
                if (block - quietStart >= VOCAL_SILENCE_BLOCKS) {
                    val quietFrom = quietStart / 100.0
                    if (quietFrom - from >= profile.minimumSeconds) add(note.copy(start = from, end = quietFrom))
                    from = block / 100.0
                }
            }
            if (note.end - from >= profile.minimumSeconds) add(note.copy(start = from))
        }
    }
}
