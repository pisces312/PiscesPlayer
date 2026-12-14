/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026 for PiscesPlayer
 * (design/piscesplayer docs/soundscape-pack-download-plan.md §3.3).
 */
package com.pisces312.piscesplayer.data.noise

import io.github.pisces312.soundscape.EventClipSource
import io.github.pisces312.soundscape.GainControlledTrackSource
import java.io.File
import java.util.Arrays
import kotlin.concurrent.thread
import kotlin.random.Random
import timber.log.Timber

/**
 * A [GainControlledTrackSource] for sparse pack sounds (distant thunder,
 * birdsong, loons, trains…). Decodes the pack's clip pool on a background
 * thread — outputting silence until ready, just like [AssetLoopSource] — then
 * delegates scheduling to Sound Toolkit's [EventClipSource] using the
 * interval/jitter/gain parameters shipped in `soundscape_index.json`.
 */
class EventTrackSource(
    val files: List<File>,
    val eventParams: SoundscapeEventParams,
    sampleRate: Int = SoundscapeEngine.SAMPLE_RATE,
    random: Random = Random,
) : GainControlledTrackSource {

    @Volatile private var source: EventClipSource? = null

    @Volatile private var pendingGain: Float = 0f

    init {
        require(files.isNotEmpty()) { "EventTrackSource needs at least one clip file" }
        thread(name = "soundscape-event-decode", priority = Thread.NORM_PRIORITY) {
            runCatching {
                files.map { file ->
                    requireNotNull(SoundscapePcmDecoder.decodeFile(file, sampleRate)) {
                        "Empty or undecodable event clip: $file"
                    }
                }
            }.onSuccess { clips ->
                val s = EventClipSource(
                    clips = clips,
                    sampleRate = sampleRate,
                    baseIntervalSec = eventParams.intervalSec,
                    jitterFraction = eventParams.jitter,
                    gainJitterDb = eventParams.gainJitterDb,
                    random = random,
                )
                s.setTargetGain(pendingGain)
                source = s
            }.onFailure { Timber.w(it, "Soundscape event track failed to decode clips") }
        }
    }

    override fun setTargetGain(value: Float) {
        val g = value.coerceIn(0f, 1f)
        pendingGain = g
        source?.setTargetGain(g)
    }

    override fun generate(out: FloatArray, frames: Int) {
        val s = source
        if (s == null) {
            Arrays.fill(out, 0, frames * 2, 0f)
            return
        }
        s.generate(out, frames)
    }
}
