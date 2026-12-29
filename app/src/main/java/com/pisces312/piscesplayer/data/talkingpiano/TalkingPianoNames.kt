package com.pisces312.piscesplayer.data.talkingpiano

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val sentenceEnd = Regex("""[。！？!?；;\r\n]+|\.(?=\s|$)""")
private val voiceTags = Regex("""<\|[^|]*\|>""")
private val whitespace = Regex("""[\p{Z}\s]+""")
private val unsafeFileCharacters = Regex("""[\\/:*?"<>|\p{Cc}\p{Cf}]+""")
private val exportTime = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss-SSS", Locale.ROOT)

internal fun recordingTitle(transcript: String): String? {
    val phrase = sentenceEnd.splitToSequence(voiceTags.replace(transcript, ""))
        .map { whitespace.replace(it, " ").trim() }
        .firstOrNull { text -> text.codePoints().anyMatch { Character.isLetterOrDigit(it) } }
        ?: return null
    val shortened = phrase.limitCodePoints(24)
    if (shortened.length == phrase.length || phrase[shortened.length].isWhitespace()) return shortened
    val endOfWord = shortened.lastIndexOf(' ')
    return if (endOfWord >= 16) shortened.substring(0, endOfWord) else shortened
}

internal fun talkingPianoExportName(title: String?, fallback: String, time: LocalDateTime): String {
    fun filePart(text: String): String = whitespace.replace(unsafeFileCharacters.replace(text, "_"), " ")
        .trim(' ', '.', '_').limitCodePoints(48).trimEnd(' ', '.', '_')
    val name = title?.let(::filePart).orEmpty().ifEmpty { filePart(fallback) }.ifEmpty { "talking-piano" }
    return "${name}_${exportTime.format(time)}.mid"
}

private fun String.limitCodePoints(max: Int): String =
    substring(0, offsetByCodePoints(0, minOf(max, codePointCount(0, length))))
