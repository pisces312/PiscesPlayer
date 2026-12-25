package com.pisces312.piscesplayer.data.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSensitivityTest {
    @Test fun wakeKeywordUsesThresholdAndPreservesBoost() {
        val p = VoiceWakePhrase.Pronunciation("xiǎo yú", "x iǎo y ú")
        assertEquals("x iǎo y ú :1.3 #0.40 @WAKE", p.keyword(VOICE_DEFAULT_WAKE_THRESHOLD))
        assertEquals("x iǎo y ú :1.3 #0.34 @WAKE", p.keyword(0.34f))
        assertEquals("x iǎo y ú :1.3 #0.46 @WAKE", p.keyword(0.46f))
    }

    @Test fun thresholdAndWindowSanitizersClampOutOfRangeValues() {
        assertEquals(0.40f, sanitizeWakeThreshold(Float.NaN), 0.0001f)
        assertEquals(0.25f, sanitizeWakeThreshold(0.01f), 0.0001f)
        assertEquals(0.60f, sanitizeWakeThreshold(9f), 0.0001f)
        assertEquals(0.28f, sanitizeCommandThreshold(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(0.20f, sanitizeCommandThreshold(0.05f), 0.0001f)
        assertEquals(0.45f, sanitizeCommandThreshold(0.90f), 0.0001f)
        assertEquals(3000, sanitizeCommandWindowMs(500))
        assertEquals(8000, sanitizeCommandWindowMs(30_000))
        assertEquals(4000, sanitizeCommandWindowMs(4000))
    }

    @Test fun commandGraphStripsLegacyHashesAndHandlesLocaleIndependentDecimals() {
        val lines = listOf(
            "b ō f àng #0.55 @PLAY",
            "z àn t íng :1.2 #0.48 @PAUSE",
            "b ō f àng q ì :2.0 #0.22 @REJECT",
        )
        val graph = buildVoiceCommandGraph(lines, 0.34f)
        assertEquals(
            "b ō f àng #0.34 @PLAY/z àn t íng :1.2 #0.34 @PAUSE/b ō f àng q ì :2.0 #0.22 @REJECT",
            graph,
        )
        assertTrue(buildVoiceCommandGraph(lines, 0.28f).contains("#0.28"))
    }
}
