package com.pisces312.piscesplayer.data.lyrics

import com.pisces312.piscesplayer.inference.LyricPcm
import com.pisces312.piscesplayer.utils.LyricsUtils
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricReviewTest {
    @Test
    fun mapsTokenTimeToOriginalSongAndKeepsOnlyTheOwningWindow() {
        val windows = lyricWindows(listOf(480_000 until 1_180_000), 1_400_000)
        val boundary = windows[0].until
        assertEquals(boundary, windows[1].first)
        assertTrue(windows.all { it.end - it.start <= 25 * LYRIC_SAMPLE_RATE })
        val seconds = (boundary - windows[0].start).toFloat() / LYRIC_SAMPLE_RATE
        assertTrue(lyricTokens(windows[0], arrayOf("hello"), floatArrayOf(seconds)).isEmpty())
        val timeInNext = (boundary - windows[1].start).toFloat() / LYRIC_SAMPLE_RATE
        val tokens = lyricTokens(windows[1], arrayOf("hello"), floatArrayOf(timeInNext))
        assertEquals(listOf(LyricDraftLine("hello", boundary / 16)), lyricLines(tokens))
    }

    @Test
    fun splitsAtSungPausesAndKeepsRepeatedLinesAtDifferentTimes() {
        val tokens = listOf(LyricToken("a", 80_000), LyricToken(" good", 86_000), LyricToken(" day", 92_000),
            LyricToken("a", 112_000), LyricToken(" good", 118_000), LyricToken(" day", 124_000))
        assertEquals(listOf(LyricDraftLine("a good day", 5000), LyricDraftLine("a good day", 7000)), lyricLines(tokens))
    }

    @Test
    fun gatesIsolatedMusicTokensButAcceptsSustainedLyricalEvidence() {
        assertFalse(hasLyricEvidence(listOf(LyricToken("ah", 100), LyricToken("ah", 14_000))))
        assertFalse(hasLyricEvidence(listOf(LyricToken("a", 100), LyricToken("b", 900), LyricToken("c", 950))))
        assertTrue(hasLyricEvidence(listOf(LyricToken("a", 100), LyricToken("b", 4000), LyricToken("c", 9000))))
    }

    @Test
    fun repeatedLyricsAlignInOrderAndTextAndTimeAreIndependent() {
        val a = LyricDraftLine("a clear blue sky", 5000)
        val b = a.copy(timeMs = 25_000)
        val recognized = listOf(LyricDraftLine("a clear blue skies", 5300), b.copy(timeMs = 25_400))
        val rows = compareLyricLines(listOf(a, b), recognized)
        assertEquals(recognized, rows.map { it.suggestion })
        assertEquals(a.copy(text = recognized[0].text), rows.first().acceptText().selected)
        assertEquals(a.copy(timeMs = recognized[0].timeMs), rows.first().acceptTime().selected)
        assertEquals(a, rows.first().selected)
        assertEquals(listOf(a.copy(timeMs = null), b.copy(timeMs = null)),
            compareLyricLines(listOf(a.copy(timeMs = null), b.copy(timeMs = null)), recognized).map { it.selected })
    }

    @Test
    fun savesMillisecondTimingWithTheExistingPlayerOffset() {
        val line = LyricDraftLine("one small step", 10_473)
        val encoded = requireNotNull(encodeLyricReview(listOf(line), 250))
        assertEquals(listOf(line), LyricsUtils.parseLyrics(encoded).toReviewLines(250))
        assertNull(encodeLyricReview(listOf(line, LyricDraftLine("untimed", null)), 0))
    }

    @Test
    fun resamplingKeepsTheSameOriginAcrossWindowAndSourceRates() {
        for (rate in listOf(44_100, 48_000)) {
            val input = File.createTempFile("lyrics-resample-", ".pcm")
            try {
                val samples = ByteBuffer.allocate(rate * 2).order(ByteOrder.LITTLE_ENDIAN)
                repeat(rate) { frame -> samples.putShort(if (frame >= rate / 2) 16384 else 0) }
                input.writeBytes(samples.array())
                input.inputStream().use {
                    val pcm = LyricPcm(it.channel, rate, 1)
                    assertEquals(16_000, pcm.frames)
                    assertArrayEquals(floatArrayOf(0f, 0.5f, 0.5f), pcm.read(7999, 8002), 0.001f)
                    assertArrayEquals(pcm.read(7000, 9000).sliceArray(999..1001), pcm.read(7999, 8002), 0f)
                }
            } finally {
                input.delete()
            }
        }
    }
}
