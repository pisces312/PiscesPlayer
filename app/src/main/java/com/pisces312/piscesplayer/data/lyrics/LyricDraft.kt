package com.pisces312.piscesplayer.data.lyrics

import com.pisces312.piscesplayer.data.model.Lyrics
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

internal const val LYRIC_SAMPLE_RATE = 16_000

@Serializable
internal data class LyricDraftLine(val text: String, val timeMs: Int?)

internal data class LyricWindow(val start: Int, val end: Int, val first: Int, val until: Int)
internal data class LyricToken(val text: String, val sample: Int)

internal fun lyricWindows(regions: List<IntRange>, frames: Int): List<LyricWindow> {
    val merged = mutableListOf<IntRange>()
    for (region in regions.sortedBy { it.first }) {
        val start = (region.first - 3200).coerceIn(0, frames)
        val end = (region.last + 1 + 3200).coerceIn(0, frames)
        if (end <= start) continue
        val previous = merged.lastOrNull()
        if (previous != null && start <= previous.last + 1) {
            merged[merged.lastIndex] = previous.first until maxOf(end, previous.last + 1)
        } else {
            merged += start until end
        }
    }
    return buildList {
        for (region in merged) {
            for (first in region step 22 * LYRIC_SAMPLE_RATE) {
                val until = minOf(region.last + 1, first + 22 * LYRIC_SAMPLE_RATE)
                add(LyricWindow(
                    maxOf(region.first, first - 24_000),
                    minOf(region.last + 1, until + 24_000),
                    first,
                    until,
                ))
            }
        }
    }
}

internal fun lyricTokens(
    window: LyricWindow, tokens: Array<String>, seconds: FloatArray,
): List<LyricToken> {
    if (tokens.size != seconds.size) return emptyList()
    return tokens.indices.mapNotNull { index ->
        val time = seconds[index]
        if (!time.isFinite() || time < 0f || time >= (window.end - window.start).toFloat() / LYRIC_SAMPLE_RATE ||
            (index > 0 && time < seconds[index - 1])
        ) return@mapNotNull null
        val sample = window.start + (time * LYRIC_SAMPLE_RATE).roundToInt()
        val token = tokens[index].replace('▁', ' ')
        if (sample !in window.first until window.until || token.trim().startsWith("<|")) null
        else LyricToken(token, sample)
    }
}

internal fun hasLyricEvidence(tokens: List<LyricToken>): Boolean {
    val lexical = tokens.filter { token -> token.text.any(Char::isLetterOrDigit) }
    return lexical.size >= 3 && lexical.last().sample - lexical.first().sample >= 5600
}

internal fun lyricLines(tokens: List<LyricToken>): List<LyricDraftLine> = buildList {
    val text = StringBuilder()
    var first = 0
    var last = 0
    fun flush() {
        val line = text.toString().trim()
        if (line.any(Char::isLetterOrDigit)) {
            add(LyricDraftLine(line, ((first * 1000L + LYRIC_SAMPLE_RATE / 2) / LYRIC_SAMPLE_RATE).toInt()))
        }
        text.clear()
    }
    for (token in tokens) {
        val lexical = token.text.any(Char::isLetterOrDigit)
        val beginsWord = token.text.firstOrNull()?.isWhitespace() == true ||
            token.text.firstOrNull()?.let { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN } == true
        val sizeLimit = if (text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) 23 else 52
        if (text.isNotEmpty() && lexical && (token.sample - last >= 13_600 ||
                (text.length >= sizeLimit && beginsWord) || text.last() in "。！？!?;"
            )
        ) flush()
        if (text.isEmpty()) {
            if (!lexical) continue
            first = token.sample
        }
        text.append(token.text)
        if (lexical) last = token.sample
    }
    flush()
}

internal fun Lyrics?.toReviewLines(offsetMs: Int): List<LyricDraftLine> {
    val synced = this?.synced.orEmpty()
    return if (synced.isNotEmpty()) synced.map {
        LyricDraftLine(it.line, (it.time.toLong() - offsetMs).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
    } else this?.plain.orEmpty().filter(String::isNotBlank).map { LyricDraftLine(it, null) }
}

internal data class LyricReviewRow(
    val original: LyricDraftLine?,
    val suggestion: LyricDraftLine?,
    val selected: LyricDraftLine? = original ?: suggestion,
) {
    fun acceptText(): LyricReviewRow = if (suggestion == null || selected == null) this
        else copy(selected = selected.copy(text = suggestion.text))

    fun acceptTime(): LyricReviewRow = if (suggestion == null || selected == null) this
        else copy(selected = selected.copy(timeMs = suggestion.timeMs))
}

internal fun compareLyricLines(
    original: List<LyricDraftLine>, generated: List<LyricDraftLine>,
): List<LyricReviewRow> {
    if (original.isEmpty()) return generated.map { LyricReviewRow(null, it) }
    val left = original.map { normalizedLyric(it.text) }
    val right = generated.map { normalizedLyric(it.text) }
    val scores = Array(left.size + 1) { FloatArray(right.size + 1) }
    val steps = Array(left.size + 1) { ByteArray(right.size + 1) }
    for (i in left.indices.reversed()) {
        for (j in right.indices.reversed()) {
            var best = scores[i + 1][j]
            var step: Byte = 0
            if (scores[i][j + 1] > best) {
                best = scores[i][j + 1]
                step = -1
            }
            val oldTime = original[i].timeMs
            val newTime = generated[j].timeMs
            val seconds = if (oldTime != null && newTime != null) abs(oldTime.toLong() - newTime) / 1000f else 0f
            if (seconds <= 16 && left[i].isNotEmpty()) {
                for (count in 1..minOf(2, right.size - j)) {
                    if (count == 2 && (generated[j + 1].timeMs ?: 0) - (newTime ?: 0) > 6000) continue
                    val candidate = if (count == 1) right[j] else right[j] + right[j + 1]
                    val similarity = lyricSimilarity(left[i], candidate)
                    if (similarity < 0.48f || (left[i].length <= 2 && similarity < 1f)) continue
                    val score = scores[i + 1][j + count] + similarity - 0.43f - seconds * 0.014f - (count - 1) * 0.07f
                    if (score > best) {
                        best = score
                        step = count.toByte()
                    }
                }
            }
            scores[i][j] = best
            steps[i][j] = step
        }
    }
    return buildList {
        var i = 0
        var j = 0
        while (i < original.size || j < generated.size) {
            val step = if (i == original.size) -1 else steps[i][j].toInt()
            when (step) {
                -1 -> add(LyricReviewRow(null, generated[j++], selected = null))
                0 -> add(LyricReviewRow(original[i++], null))
                else -> {
                    val suggestion = generated[j].copy(text = generated.subList(j, j + step).joinToString(" ") { it.text })
                    add(LyricReviewRow(original[i++], suggestion))
                    j += step
                }
            }
        }
    }
}

private fun normalizedLyric(text: String) =
    Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase().filter(Char::isLetterOrDigit)

private fun lyricSimilarity(left: String, right: String): Float {
    if (left == right) return 1f
    val length = maxOf(left.length, right.length)
    if (minOf(left.length, right.length) * 2 < length) return 0f
    var previous = IntArray(right.length + 1) { it }
    var current = IntArray(right.length + 1)
    for (i in left.indices) {
        current[0] = i + 1
        for (j in right.indices) {
            current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + if (left[i] == right[j]) 0 else 1)
        }
        val swap = previous
        previous = current
        current = swap
    }
    return 1f - previous[right.length].toFloat() / length
}
