package com.pisces312.piscesplayer.data.talkingpiano

import java.time.LocalDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TalkingPianoNamesTest {
    @Test
    fun aTitleUsesTheFirstSpokenPhraseWithoutModelTags() {
        assertEquals("今天试一下这架钢琴", recordingTitle("<|zh|><|NEUTRAL|> 今天试一下这架钢琴。明天再来。"))
        assertEquals("Version 2.1 is ready", recordingTitle("Version 2.1 is ready. Let us try it."))
        assertNull(recordingTitle("<|nospeech|>……！？"))
    }

    @Test
    fun titleTruncationDoesNotSplitSupplementaryCharacters() {
        val character = "𠮷"
        assertEquals(character.repeat(24), recordingTitle(character.repeat(28)))
    }

    @Test
    fun exportNamesSanitizeTitlesAndIncludeLocalTimeEvenWithAFallback() {
        val time = LocalDateTime.of(2026, 12, 29, 21, 15, 8, 123_000_000)
        assertEquals(
            "你好_钢琴_20261229-211508-123.mid",
            talkingPianoExportName("./你好:钢琴?", "麦克风录音", time),
        )
        assertEquals("麦克风录音_20261229-211508-123.mid", talkingPianoExportName("?:/", "麦克风录音", time))
    }
}
