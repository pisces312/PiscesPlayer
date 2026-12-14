package com.pisces312.piscesplayer.utils

import com.pisces312.piscesplayer.data.model.SyncedLine
import io.github.pisces312.carlyrics.TimedLyricLine
import io.github.pisces312.carlyrics.resolveLineEndTimeMs

internal fun SyncedLine.toTimedLyricLine() =
    TimedLyricLine(time, line, words?.maxOfOrNull { it.time })

fun resolveLineEndTimeMs(line: SyncedLine, nextLineStartMs: Int): Long =
    resolveLineEndTimeMs(line.time, line.words?.maxOfOrNull { it.time }, nextLineStartMs)

/**
 * Index of the line covering [position], or -1 when nothing matches (before the first
 * line, or past the end of the last one).
 */
fun resolveCurrentLineIndex(
    lines: List<SyncedLine>,
    position: Long
): Int {
    if (lines.isEmpty()) return -1

    return lines.withIndex().lastOrNull { (index, line) ->
        val nextTime = lines.getOrNull(index + 1)?.time ?: Int.MAX_VALUE
        val lineEndTime = resolveLineEndTimeMs(line, nextTime)
        position in line.time.toLong()..<lineEndTime
    }?.index ?: -1
}
