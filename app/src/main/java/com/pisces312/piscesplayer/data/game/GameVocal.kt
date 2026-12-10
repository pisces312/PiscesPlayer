package com.pisces312.piscesplayer.data.game

import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

internal fun inferVocalGame(
    directory: File,
    wav: File,
    checkCancellation: () -> Unit = {},
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): GameInference = GameWav.open(wav, checkCancellation).use { audio ->
    inferGame(
        directory = directory,
        frames = audio.frames,
        readWindow = { start, end -> audio.read(start, end, checkCancellation) },
        filterNotes = ::filterVocalNotes,
        checkCancellation = checkCancellation,
        onProgress = onProgress,
    )
}

private const val VOCAL_RMS_FRAMES = GAME_SAMPLE_RATE / 100
private const val VOCAL_SILENCE_BLOCKS = 16

/** Discard quiet bleed and preserve sustained silence inside GAME detections. */
internal fun filterVocalNotes(wave: FloatArray, notes: List<GameNote>): List<GameNote> {
    if (notes.isEmpty()) return notes
    val rms = FloatArray((wave.size + VOCAL_RMS_FRAMES - 1) / VOCAL_RMS_FRAMES) { index ->
        val start = index * VOCAL_RMS_FRAMES
        val end = minOf(start + VOCAL_RMS_FRAMES, wave.size)
        var power = 0.0
        for (frame in start until end) power += wave[frame] * wave[frame]
        sqrt(power / (end - start)).toFloat()
    }
    val sorted = rms.sortedArray()
    val threshold = maxOf(0.0015f, sorted[(sorted.lastIndex * 0.95).toInt()] * 0.035f)
    return buildList {
        for (note in notes) {
            if (note.pitch !in 0..127 || note.end - note.start < 0.040) continue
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
                    if (quietFrom - from >= 0.040) add(note.copy(start = from, end = quietFrom))
                    from = block / 100.0
                }
            }
            if (note.end - from >= 0.040) add(note.copy(start = from))
        }
    }
}
