package com.pisces312.piscesplayer.presentation.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RhythmInputTimelineTest {
    @Test
    fun delayedTapUsesSongTimeAtTheEvent() {
        val timeline = RhythmInputTimeline()
        timeline.record(uptimeMs = 1_000L, songMs = 500.0)
        timeline.record(uptimeMs = 1_040L, songMs = 540.0)
        timeline.record(uptimeMs = 1_080L, songMs = 580.0)

        assertEquals(520.0, timeline.songTimeAt(1_020L)!!, 0.0)
    }

    @Test
    fun aTapWhileAudioIsParkedUsesTheHeldTime() {
        val timeline = RhythmInputTimeline()
        timeline.record(uptimeMs = 1_000L, songMs = -74.0)
        timeline.record(uptimeMs = 1_080L, songMs = -74.0)

        assertEquals(-74.0, timeline.songTimeAt(1_020L)!!, 0.0)
    }

    @Test
    fun queuedInputFromBeforeResumeIsIgnored() {
        val timeline = RhythmInputTimeline()
        timeline.record(uptimeMs = 1_000L, songMs = 300.0)
        timeline.clear()
        timeline.record(uptimeMs = 2_000L, songMs = 300.0)

        assertNull(timeline.songTimeAt(1_980L))
    }
}
