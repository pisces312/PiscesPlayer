package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class OriginalBeatAnalysisTest {
    @TempDir
    lateinit var temp: File

    @Test
    fun `short audio still provides two beat anchors for score mapping`() {
        val audio = File(temp, "short.pcm").apply { writeBytes(ByteArray(4_410 * 4)) }
        val grid = detectOriginalBeats(RhythmPcmFile(audio, 44_100, 2), durationMs = 100)
        assertEquals(listOf(0L, 500L), grid.beatsMs)
    }

    @Test
    fun overlappingWindowsPreserveTheEarlierBeatPhase() {
        val subdivisions = (0L..2_750L step 250).toList()
        val offbeatAccents = subdivisions.map { if (it % 500L == 250L) 1.0 else 0.0 }
        assertEquals(1, chooseQuarterPhase(subdivisions, offbeatAccents, anchorMs = null, quarterPeriod = 500.0))
        assertEquals(0, chooseQuarterPhase(subdivisions, offbeatAccents, anchorMs = 1_010L, quarterPeriod = 500.0))
        assertEquals(1, chooseQuarterPhase(subdivisions, offbeatAccents, anchorMs = 1_125L, quarterPeriod = 500.0))
    }

    @Test
    fun `bar accent phase can distinguish triple and quadruple meter`() {
        val triple = List(60) { if (it % 3 == 1) 1.0 else 0.1 }
        val quadruple = List(60) { if (it % 4 == 2) 1.0 else 0.1 }
        assertEquals(1 to 3, inferMeter(triple))
        assertEquals(2 to 4, inferMeter(quadruple))
    }
}
