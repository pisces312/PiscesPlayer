package com.pisces312.piscesplayer.data.metronome

internal class MetronomeClock(private val sampleRate: Int) {
    private val nanosPerFrame = 1_000_000_000.0 / sampleRate
    private var timestamp: Anchor? = null
    private var candidate: Anchor? = null
    private var fallback: Anchor? = null
    private var route: Int? = null

    private data class Anchor(val frame: Long, val nanos: Long)

    fun update(routeId: Int?, head: Long, now: Long, frame: Long?, nanos: Long?): Boolean {
        val reset = routeId != route || (fallback?.frame ?: 0) > head
        if (reset) {
            route = routeId
            timestamp = null
            candidate = null
        }
        fallback = Anchor(head, now)
        if (frame == null || nanos == null || nanos <= 0 || frame < 0) return reset
        val old = candidate
        val sample = Anchor(frame, nanos)
        if (reset || old == null) {
            candidate = sample
        } else if (frame > old.frame && nanos > old.nanos) {
            candidate = sample
            timestamp = sample
        } else if (frame < old.frame || nanos < old.nanos) {
            candidate = sample
            timestamp = null
            return true
        }
        return reset
    }

    fun frameAt(nanos: Long): Double? = (timestamp ?: fallback)?.let {
        it.frame + (nanos - it.nanos) / nanosPerFrame
    }

    fun nanosAt(frame: Long): Long? = (timestamp ?: fallback)?.let {
        it.nanos + ((frame - it.frame) * nanosPerFrame).toLong()
    }
}
