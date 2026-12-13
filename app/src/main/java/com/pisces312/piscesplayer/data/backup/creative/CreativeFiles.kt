package com.pisces312.piscesplayer.data.backup.creative

import com.pisces312.piscesplayer.data.analysis.AnalysisVersionStore
import com.pisces312.piscesplayer.data.analysis.analysisSourceStamp
import com.pisces312.piscesplayer.data.chords.ChordVersionData
import com.pisces312.piscesplayer.data.chords.decodeChordTimeline
import com.pisces312.piscesplayer.data.score.GAME_MODEL_ID
import com.pisces312.piscesplayer.data.score.MelodyVersionData
import com.pisces312.piscesplayer.data.score.ORIGINAL_AUDIO_MODEL_ID
import com.pisces312.piscesplayer.data.score.PIANO_MODEL
import com.pisces312.piscesplayer.data.score.decodeMelodyInput
import com.pisces312.piscesplayer.data.score.decodePianoNotation
import com.pisces312.piscesplayer.data.score.pianoNotationStamp
import com.pisces312.piscesplayer.data.stems.StemSource
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

internal val scoreParts = mapOf(
    CreativeKind.MELODY to listOf("melody-transcriptions", "melody-versions"),
    CreativeKind.ORIGINAL_SCORE to listOf("original-audio-transcriptions", "piano-events", "piano-versions"),
    CreativeKind.CHORDS to listOf("chord-progressions", "chord-versions"),
)

private val hashKey = Regex("[0-9a-f]{64}")
internal val rhythmChartId = Regex("(?:[0-9a-f]{16}|raw-[0-9a-f]{12})")

internal fun validCreativeItem(item: CreativeItem): Boolean {
    val names = item.parts.map(CreativePart::name).toSet()
    if (item.kind != CreativeKind.RHYTHM && item.charts.isNotEmpty()) return false
    if (item.kind != CreativeKind.ORIGINAL_SCORE && item.pianoMode != null) return false
    return when (item.kind) {
        CreativeKind.STEMS, CreativeKind.LEGACY_STEMS ->
            hashKey.matches(item.key) && names == setOf("manifest", "vocals", "accompaniment")
        CreativeKind.MELODY, CreativeKind.ORIGINAL_SCORE, CreativeKind.CHORDS ->
            hashKey.matches(item.key) && scoreParts.getValue(item.kind).containsAll(names)
        CreativeKind.RHYTHM -> {
            val ids = item.charts.map { it.chartId }.toSet()
            item.charts.isNotEmpty() && ids.size == item.charts.size &&
                item.charts.all { meta ->
                    meta.songId == item.key && rhythmChartId.matches(meta.chartId) &&
                        (meta.parentChartId == null || rhythmChartId.matches(meta.parentChartId)) &&
                        "charts/${meta.chartId}.json" in names
                } && names.all { name ->
                    ids.contains(name.substringAfter('/').substringBefore('.')) && (
                        name.matches(Regex("(charts|settings)/[0-9a-f-]+\\.json")) ||
                            name.matches(Regex("taps/[0-9a-f-]+\\.tap\\.json"))
                    )
                }
        }
        CreativeKind.KARAOKE -> item.key == "current" && item.song == null &&
            (names == setOf("draft", "backing.wav", "voice.pcm") ||
                names == setOf("draft", "backing.wav") || names == setOf("legacy.wav"))
        CreativeKind.CLASSICAL -> item.key == "favorites" && item.song == null && names == setOf("favorites")
    }
}

internal fun scoreFile(root: File, part: String, key: String): File =
    File(File(root, part), if (part == "piano-versions") key else "$key.json")

internal class CreativeScorePart(val name: String, val file: File, val key: String) {
    private val data = creativeJson(file)
    private val versioned = name.endsWith("-versions")
    private val stamp = when (name) {
        "piano-versions" -> data.getString("source").split(':').also {
            require(it.size == 5 && it[0] == PIANO_MODEL && it[1] == "notation-1" && it[2] == key)
        }.let { Triple(null, it[3].toLong(), it[4].toLong()) }
        "melody-versions", "chord-versions" -> JSONArray(data.getString("source")).let {
            Triple(it.getString(0), it.getLong(1), it.getLong(2))
        }
        else -> Triple(data.getString("uri"), data.getLong(if (name == "chord-progressions") "bytes" else "size"),
            data.getLong("modified"))
    }

    init {
        val (uri, size, modified) = stamp
        require(uri == null || StemSource(uri, "", size, modified).key == key)
        if (versioned) {
            val decode: (JSONObject) -> Any = when (name) {
                "piano-versions" -> ::decodePianoNotation
                "melody-versions" -> MelodyVersionData::decode
                else -> ChordVersionData::decode
            }
            AnalysisVersionStore.decodeCatalog(data, decode)
        } else {
            require(data.getInt("version") == 1)
            when (name) {
                "chord-progressions" -> decodeChordTimeline(data)
                "melody-transcriptions" -> {
                    require(data.getString("model") == GAME_MODEL_ID)
                    decodeMelodyInput(data)
                }
                "original-audio-transcriptions" -> {
                    require(data.getString("model") == ORIGINAL_AUDIO_MODEL_ID &&
                        data.getString("generation") == ORIGINAL_AUDIO_MODEL_ID)
                    decodeMelodyInput(data, originalAudio = true)
                }
                "piano-events" -> {
                    require(data.getString("model") == PIANO_MODEL && data.getString("generation") == PIANO_MODEL)
                    require(decodeMelodyInput(data, originalAudio = true).piano != null)
                }
            }
        }
    }

    fun matches(source: CreativeSong): Boolean {
        val (uri, bytes, modified) = stamp
        return (uri == null || uri == source.uri) && source.bytes == bytes && source.modified == modified
    }

    fun rewrite(source: StemSource) {
        when (name) {
            "piano-versions" -> data.put("source", pianoNotationStamp(source))
            "melody-versions", "chord-versions" ->
                data.put("source", analysisSourceStamp(source.uri, source.size, source.modified))
            else -> data.put("uri", source.uri).put("modified", source.modified)
                .put(if (name == "chord-progressions") "bytes" else "size", source.size)
        }
        file.writeText(data.toString())
    }
}

internal fun creativeJson(file: File): JSONObject {
    require(file.length() in 1..CreativeArchive.MAX_JSON_BYTES)
    return JSONObject(file.readText())
}

internal fun atomicCreativeMove(from: File, to: File) {
    check(to.parentFile?.let { it.isDirectory || it.mkdirs() || it.isDirectory } == true)
    Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
}

internal fun sameCreativeFile(first: File, second: File, check: () -> Unit): Boolean {
    if (first.length() != second.length()) return false
    java.io.DataInputStream(first.inputStream().buffered()).use { one ->
        java.io.DataInputStream(second.inputStream().buffered()).use { two ->
            val a = ByteArray(64 * 1024)
            val b = ByteArray(a.size)
            var remaining = first.length()
            while (remaining > 0) {
                check()
                val count = minOf(remaining, a.size.toLong()).toInt()
                one.readFully(a, 0, count)
                two.readFully(b, 0, count)
                if (!a.contentEquals(b)) return false
                remaining -= count
            }
            return one.read() == -1 && two.read() == -1
        }
    }
}
