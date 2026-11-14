package com.pisces312.piscesplayer.data.photo

/**
 * What a photo says about itself, read entirely on the device.
 *
 * [attributes] keeps the raw EXIF strings so the re-encoded upload can carry the same capture
 * information (time, camera, GPS) instead of being a metadata-free copy.
 */
data class PhotoExif(
        /** `TAG_DATETIME_ORIGINAL` in epoch millis; null when the file has no capture time. */
        val capturedAtMillis: Long? = null,
        val latitude: Double? = null,
        val longitude: Double? = null,
        /** `ExifInterface.ORIENTATION_*`; 1 means already upright. */
        val orientation: Int = ORIENTATION_NORMAL,
        /** Raw EXIF attributes worth copying onto the re-encoded file. */
        val attributes: Map<String, String> = emptyMap()
) {
    val hasLocation: Boolean
        get() = latitude != null && longitude != null

    companion object {
        const val ORIENTATION_NORMAL = 1
    }
}

/** How warm the dominant colour reads. */
enum class PaletteTemperature {
    WARM,
    COOL,
    NEUTRAL
}

/** How much light the photo carries. */
enum class PaletteBrightness {
    BRIGHT,
    DIM,
    BALANCED
}

/** How saturated the dominant colour is. */
enum class PaletteSaturation {
    VIVID,
    MUTED,
    MODERATE
}

/**
 * The photo's colour character, reduced to three words plus the dominant ARGB.
 *
 * Structured instead of pre-formatted text: the screen renders localized strings from the enums,
 * and only the prompt path needs the English words.
 */
data class PhotoPalette(
        val argb: Int,
        val temperature: PaletteTemperature,
        val brightness: PaletteBrightness,
        val saturation: PaletteSaturation
) {
    /** Objective visual facts handed to the vision model in English. */
    val englishWords: List<String>
        get() =
                listOf(
                        when (temperature) {
                            PaletteTemperature.WARM -> "warm tones"
                            PaletteTemperature.COOL -> "cool tones"
                            PaletteTemperature.NEUTRAL -> "neutral tones"
                        },
                        when (brightness) {
                            PaletteBrightness.BRIGHT -> "bright"
                            PaletteBrightness.DIM -> "dim"
                            PaletteBrightness.BALANCED -> "evenly lit"
                        },
                        when (saturation) {
                            PaletteSaturation.VIVID -> "vivid colors"
                            PaletteSaturation.MUTED -> "washed out colors"
                            PaletteSaturation.MODERATE -> "moderate colors"
                        }
                )

    companion object {
        /** HSL thresholds; exposed so the words can be unit tested without a bitmap. */
        internal const val WARM_MAX_HUE = 70f
        internal const val WARM_MIN_HUE = 320f
        internal const val COOL_MIN_HUE = 170f
        internal const val COOL_MAX_HUE = 300f
        internal const val BRIGHT_LIGHTNESS = 0.62f
        internal const val DIM_LIGHTNESS = 0.34f
        internal const val VIVID_SATURATION = 0.55f
        internal const val MUTED_SATURATION = 0.24f

        /** Maps a hue / saturation / lightness triple (all 0..1 except hue in degrees). */
        fun fromHsl(argb: Int, hue: Float, saturation: Float, lightness: Float): PhotoPalette {
            val temperature =
                    when {
                        hue <= WARM_MAX_HUE || hue >= WARM_MIN_HUE -> PaletteTemperature.WARM
                        hue in COOL_MIN_HUE..COOL_MAX_HUE -> PaletteTemperature.COOL
                        else -> PaletteTemperature.NEUTRAL
                    }
            val brightness =
                    when {
                        lightness >= BRIGHT_LIGHTNESS -> PaletteBrightness.BRIGHT
                        lightness <= DIM_LIGHTNESS -> PaletteBrightness.DIM
                        else -> PaletteBrightness.BALANCED
                    }
            val sat =
                    when {
                        saturation >= VIVID_SATURATION -> PaletteSaturation.VIVID
                        saturation <= MUTED_SATURATION -> PaletteSaturation.MUTED
                        else -> PaletteSaturation.MODERATE
                    }
            return PhotoPalette(argb, temperature, brightness, sat)
        }
    }
}
