package com.pisces312.piscesplayer.presentation.rhythm

/** Recent pairs of touch uptime and song time from the output clock. */
internal class RhythmInputTimeline {
    private data class Sample(val uptimeMs: Long, val songMs: Double)

    private val samples = ArrayDeque<Sample>()

    fun record(uptimeMs: Long, songMs: Double) {
        if (samples.lastOrNull()?.uptimeMs == uptimeMs) samples.removeLast()
        samples.addLast(Sample(uptimeMs, songMs))
        val oldestNeededMs = uptimeMs - INPUT_GRACE_MS
        while (samples.size > 2 && samples[1].uptimeMs <= oldestNeededMs) {
            samples.removeFirst()
        }
    }

    fun songTimeAt(uptimeMs: Long): Double? {
        var previous = samples.firstOrNull() ?: return null
        if (uptimeMs < previous.uptimeMs) return null
        for (index in 1 until samples.size) {
            val next = samples[index]
            if (uptimeMs <= next.uptimeMs) {
                val fraction = (uptimeMs - previous.uptimeMs).toDouble() /
                    (next.uptimeMs - previous.uptimeMs)
                return previous.songMs + fraction * (next.songMs - previous.songMs)
            }
            previous = next
        }
        return previous.songMs
    }

    fun clear() = samples.clear()

    companion object {
        const val INPUT_GRACE_MS = 100L
    }
}
