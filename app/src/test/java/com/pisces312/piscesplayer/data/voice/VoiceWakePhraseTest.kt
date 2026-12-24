package com.pisces312.piscesplayer.data.voice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceWakePhraseTest {
    private val vocabulary = sequenceOf("src/main/assets", "app/src/main/assets")
        .map { File(it, VoiceWakePhrase.VOCABULARY_ASSET) }
        .first(File::isFile)
        .useLines { VoiceWakePhrase.vocabulary(it) }

    @Test fun defaultKeepsItsOriginalPronunciation() {
        val reading = VoiceWakePhrase.pronounce(VoiceWakePhrase.DEFAULT, vocabulary)
        assertEquals("xiǎo yú xiǎo yú", reading?.pinyin)
        assertEquals("x iǎo y ú x iǎo y ú", reading?.tokens)
    }

    @Test fun customPhraseUsesModelInitialsAndFinals() {
        assertEquals("zh ōu w àng j ūn", VoiceWakePhrase.pronounce(" 周望军 ", vocabulary)?.tokens)
        assertEquals("n ǚ ér n ǚ ér", VoiceWakePhrase.pronounce("女儿女儿", vocabulary)?.tokens)
        assertNotNull(VoiceWakePhrase.pronounce("小艺小艺", vocabulary))
    }

    @Test fun invalidLengthAndUnsupportedPronunciationsAreRejected() {
        assertNull(VoiceWakePhrase.pronounce("小鱼", vocabulary))
        assertNull(VoiceWakePhrase.pronounce("小鱼小鱼小鱼小鱼鱼", vocabulary))
        assertNull(VoiceWakePhrase.pronounce("小鱼/WAKE", vocabulary))
        assertNull(VoiceWakePhrase.pronounce(VoiceWakePhrase.DEFAULT, vocabulary - "ú"))
    }
}
