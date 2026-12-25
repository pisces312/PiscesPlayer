package com.pisces312.piscesplayer.data.voice

import java.util.Locale

internal const val VOICE_DEFAULT_WAKE_THRESHOLD = 0.40f
internal const val VOICE_DEFAULT_COMMAND_THRESHOLD = 0.28f
internal const val VOICE_MIN_COMMAND_WINDOW_MS = 3_000
internal const val VOICE_MAX_COMMAND_WINDOW_MS = 8_000

/** Ordered from most sensitive to strictest. Stored as raw thresholds so preset tweaks never rewrite user data. */
internal val VOICE_WAKE_THRESHOLD_PRESETS = listOf(0.34f, 0.40f, 0.46f)
internal val VOICE_COMMAND_THRESHOLD_PRESETS = listOf(0.24f, 0.28f, 0.34f)

internal fun sanitizeWakeThreshold(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0.25f, 0.60f) else VOICE_DEFAULT_WAKE_THRESHOLD

internal fun sanitizeCommandThreshold(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0.20f, 0.45f) else VOICE_DEFAULT_COMMAND_THRESHOLD

internal fun sanitizeCommandWindowMs(value: Int): Int =
    value.coerceIn(VOICE_MIN_COMMAND_WINDOW_MS, VOICE_MAX_COMMAND_WINDOW_MS)

internal fun formatVoiceThreshold(value: Float): String = String.format(Locale.US, "%.2f", value)

/**
 * Builds a sherpa-onnx keyword graph for the COMMAND stream at a given acoustic threshold.
 * Positive commands get the current threshold appended; REJECT lines already carry their own
 * fixed ":2.0 #0.22" guard in commands.txt and stay untouched so sensitivity changes never
 * weaken negation handling. Fallback threshold on KeywordSpotterConfig only backs entries without '#'.
 */
internal fun buildVoiceCommandGraph(lines: List<String>, commandThreshold: Float): String {
    val threshold = formatVoiceThreshold(sanitizeCommandThreshold(commandThreshold))
    return lines.asSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .map { raw ->
            val atIndex = raw.lastIndexOf('@')
            require(atIndex > 0) { "Missing keyword tag: $raw" }
            val tag = raw.substring(atIndex + 1).trim()
            if (tag == "REJECT") {
                raw
            } else {
                val left = raw.substring(0, atIndex).trim()
                    .split(Regex("\\s+"))
                    .filterNot { it.startsWith("#") }
                    .joinToString(" ")
                "$left #$threshold @$tag"
            }
        }
        .joinToString("/")
}
