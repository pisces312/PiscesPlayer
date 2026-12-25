package com.pisces312.piscesplayer.data.voice

import java.text.Normalizer
import net.sourceforge.pinyin4j.PinyinHelper
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType

internal object VoiceWakePhrase {
    const val DEFAULT = "小鱼小鱼"
    const val VOCABULARY_ASSET = "voice/tokens.txt"

    private val initials = listOf(
        "zh", "ch", "sh", "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h",
        "j", "q", "x", "r", "z", "c", "s", "y", "w",
    )
    private val pinyinFormat = HanyuPinyinOutputFormat().apply {
        toneType = HanyuPinyinToneType.WITH_TONE_MARK
        vCharType = HanyuPinyinVCharType.WITH_U_UNICODE
    }

    data class Pronunciation(val pinyin: String, val tokens: String) {
        fun keyword(threshold: Float = VOICE_DEFAULT_WAKE_THRESHOLD): String =
            "$tokens :1.3 #${formatVoiceThreshold(sanitizeWakeThreshold(threshold))} @WAKE"
    }

    fun vocabulary(lines: Sequence<String>): Set<String> =
        lines.map { it.substringBefore(' ') }.toSet()

    fun pronounce(input: String, vocabulary: Set<String>): Pronunciation? {
        val phrase = input.trim()
        if (phrase.length !in 3..8 || phrase.any { it !in '\u4e00'..'\u9fff' }) return null

        val readings = phrase.map { character ->
            PinyinHelper.toHanyuPinyinStringArray(character, pinyinFormat)
                ?.firstNotNullOfOrNull { reading ->
                    // Pinyin4j uses a breve for some third-tone vowels; the model uses a caron.
                    val decomposed = Normalizer.normalize(reading, Normalizer.Form.NFD)
                    val syllable = Normalizer.normalize(decomposed.replace('\u0306', '\u030c'), Normalizer.Form.NFC)
                    val initial = initials.firstOrNull { syllable.startsWith(it) }.orEmpty()
                    val phones = listOf(initial, syllable.removePrefix(initial)).filter(String::isNotEmpty)
                    phones.takeIf { vocabulary.containsAll(it) }?.let { syllable to it.joinToString(" ") }
                } ?: return null
        }
        return Pronunciation(readings.joinToString(" ") { it.first }, readings.joinToString(" ") { it.second })
    }
}
