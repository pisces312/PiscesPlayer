/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026 for PiscesPlayer
 * (design/piscesplayer docs/soundscape-pack-download-plan.md §3.1).
 */
package com.pisces312.piscesplayer.data.noise

import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Scheduling parameters of an event sound, shipped inside `soundscape_index.json`. */
data class SoundscapeEventParams(
    val intervalSec: Double,
    val jitter: Float = 0.3f,
    val gainJitterDb: Float = 3.0f,
)

/**
 * One downloadable sound from the sleep soundscape pack: either a seamless
 * [Kind.LOOP] recording (single file) or an [Kind.EVENT] pool of short clips
 * triggered at random intervals.
 */
data class SoundscapeSoundDef(
    val id: String,
    val nameEn: String,
    val nameZh: String,
    val kind: Kind,
    /** Paths relative to the installed pack root; `.ogg` files only. */
    val files: List<String>,
    val event: SoundscapeEventParams? = null,
) {
    enum class Kind { LOOP, EVENT }

    val isSynth: Boolean get() = false

    fun localizedName(isZh: Boolean): String =
        if (isZh) nameZh.ifBlank { nameEn } else nameEn.ifBlank { nameZh }
}

data class SoundscapePackIndex(
    val packVersion: Int,
    val sounds: List<SoundscapeSoundDef>,
)

/**
 * Parses `soundscape_index.json` and validates its schema. Pack ids must not
 * shadow built-in [SoundscapeSound] ids; event timing parameters travel with
 * the pack so tuning them never requires an app release.
 */
fun parseSoundscapePackIndex(json: String): SoundscapePackIndex {
    val root = JSONObject(json)
    val packVersion = root.optInt("packVersion", 1)
    val soundsJson = root.getJSONArray("sounds")
    val defs = buildList {
        for (i in 0 until soundsJson.length()) {
            val obj = soundsJson.getJSONObject(i)
            val id = obj.getString("id").trim()
            require(id.isNotBlank() && id.none { it == '/' || it == '\\' || it.isWhitespace() }) {
                "Invalid sound id: $id"
            }
            val kind = when (obj.getString("kind").lowercase(Locale.ROOT)) {
                "loop" -> SoundscapeSoundDef.Kind.LOOP
                "event" -> SoundscapeSoundDef.Kind.EVENT
                else -> error("Unknown sound kind for $id")
            }
            val filesJson = obj.getJSONArray("files")
            val files = List(filesJson.length()) { index ->
                filesJson.getString(index).also { path ->
                    require(
                        path.endsWith(".ogg") && !path.startsWith("/") &&
                            !path.contains("..") && '\\' !in path,
                    ) { "Unsafe clip path in $id: $path" }
                }
            }
            require(files.isNotEmpty()) { "No clips for $id" }
            if (kind == SoundscapeSoundDef.Kind.LOOP) {
                require(files.size == 1) { "Loop $id must reference exactly one file" }
            }
            val eventObj = obj.optJSONObject("event")
            val event = if (kind == SoundscapeSoundDef.Kind.EVENT) {
                SoundscapeEventParams(
                    intervalSec = eventObj?.optDouble("intervalSec", 15.0) ?: 15.0,
                    jitter = (eventObj?.optDouble("jitter", 0.3) ?: 0.3).toFloat().coerceIn(0f, 1f),
                    gainJitterDb = (eventObj?.optDouble("gainJitterDb", 3.0) ?: 3.0)
                        .toFloat().coerceIn(0f, 12f),
                ).also { params ->
                    require(params.intervalSec in 1.0..600.0) { "Invalid intervalSec for $id" }
                }
            } else {
                null
            }
            add(
                SoundscapeSoundDef(
                    id = id,
                    nameEn = obj.optString("nameEn", id),
                    nameZh = obj.optString("nameZh", ""),
                    kind = kind,
                    files = files,
                    event = event,
                ),
            )
        }
    }
    require(defs.map { it.id }.toSet().size == defs.size) { "Duplicate sound ids in pack index" }
    require(defs.none { SoundscapeSound.fromId(it.id) != null }) { "Pack sound id collides with a built-in" }
    return SoundscapePackIndex(packVersion = packVersion, sounds = defs)
}

/**
 * Runtime catalog merging the built-in [SoundscapeSound] enum (always
 * available offline) with the installed downloadable pack definitions.
 */
@Singleton
class SoundscapeSoundCatalog @Inject constructor() {
    private val _packSounds = MutableStateFlow<List<SoundscapeSoundDef>>(emptyList())
    val packSounds: StateFlow<List<SoundscapeSoundDef>> = _packSounds.asStateFlow()

    fun load(sounds: List<SoundscapeSoundDef>) {
        _packSounds.value = sounds
    }

    fun clear() {
        _packSounds.value = emptyList()
    }

    fun packSound(id: String): SoundscapeSoundDef? = _packSounds.value.firstOrNull { it.id == id }
}
