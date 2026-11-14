package com.pisces312.piscesplayer.data.ai.photo

import com.pisces312.piscesplayer.data.photo.PhotoPalette

/**
 * Stage 2's input: turns the photo reading plus local facts into one description the existing
 * playlist pipeline can consume unchanged.
 *
 * Nothing here is provider-specific — [com.pisces312.piscesplayer.data.ai.AiPlaylistGenerator]
 * still decides which requests to build, and the library still decides which songs exist.
 */
object PhotoPlaylistComposer {

    /**
     * The description handed to the playlist generator.
     *
     * Written in English to match the rest of the AI prompts, and kept as one paragraph because the
     * generator only ever treats it as free text.
     */
    fun describe(
            vision: PhotoVision,
            placePromptName: String?,
            capturedAtMillis: Long?,
            palette: PhotoPalette
    ): String {
        val core = vision.promptEn.ifBlank { vision.summaryZh }
        val facts = buildList {
            add(core)
            placePromptName?.takeIf { it.isNotBlank() }?.let { add("place: $it") }
            capturedAtMillis?.let { add("captured: ${PhotoVisionPrompt.formatCaptureTime(it)}") }
            add("palette: ${palette.englishWords.joinToString(", ")}")
            vision.energy?.takeIf { it.isNotBlank() }?.let { add("energy: $it") }
            vision.timeOfDay?.takeIf { it.isNotBlank() && !it.equals("unknown", true) }?.let {
                add("time of day: $it")
            }
        }
        return "Pick songs that match this photo. " + facts.joinToString(". ") + "."
    }

    /**
     * Default playlist name, e.g. `照片点歌 · 黄浦区 · 2025-11-14`.
     *
     * [prefix] is the localized feature name; the place is the already-localized label, so the
     * name reads naturally in whichever language the UI is in.
     */
    fun playlistName(prefix: String, placeLabel: String?, date: String): String =
            listOfNotNull(prefix, placeLabel?.takeIf { it.isNotBlank() }, date)
                    .joinToString(" · ")

    /** Fallback name when the photo carries no capture time: today's date. */
    fun todayLabel(nowMillis: Long): String =
            java.time.Instant.ofEpochMilli(nowMillis)
                    .atZone(java.time.ZoneId.systemDefault())
                    .toLocalDate()
                    .toString()
}
