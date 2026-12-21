package com.pisces312.piscesplayer.data.chords

import com.pisces312.piscesplayer.data.analysis.analysisSourceStamp
import io.github.pisces312.music.score.ChordKey
import io.github.pisces312.music.score.ChordSymbol
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal data class ChordSource(val uri: String, val bytes: Long, val modified: Long) {
    val fileName: String
        get() = chordSourceFileName(uri)

    fun stamp(): String = analysisSourceStamp(uri, bytes, modified)
}

internal fun chordSourceFileName(uri: String): String =
    MessageDigest.getInstance("SHA-256").digest(uri.toByteArray()).toHexString() + ".json"

internal class ChordStore(private val root: File) {
    fun contains(fileName: String): Boolean = File(root, fileName).isFile

    fun load(source: ChordSource): ChordTimeline? = runCatching {
        val data = JSONObject(File(root, source.fileName).readText())
        if (data.getInt("version") != 1 || data.getLong("bytes") != source.bytes ||
            data.getLong("modified") != source.modified || data.getString("uri") != source.uri
        ) return null
        decodeChordTimeline(data)
    }.getOrNull()

    fun save(source: ChordSource, timeline: ChordTimeline) {
        val data = encodeChordTimeline(timeline)
            .put("version", 1)
            .put("uri", source.uri)
            .put("bytes", source.bytes)
            .put("modified", source.modified)
        check(root.isDirectory || root.mkdirs() || root.isDirectory)
        val temp = Files.createTempFile(root.toPath(), "chords-", ".tmp")
        try {
            temp.toFile().writeText(data.toString())
            Files.move(temp, File(root, source.fileName).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}


internal fun encodeChordTimeline(timeline: ChordTimeline): JSONObject = JSONObject()
    .put("durationMs", timeline.durationMs)
    .put("fromAccompaniment", timeline.fromAccompaniment)
    .put("key", timeline.key?.let { JSONObject().put("tonic", it.tonic).put("minor", it.minor) })
    .put("segments", JSONArray(timeline.segments.map { segment ->
        JSONObject()
            .put("startMs", segment.startMs)
            .put("symbol", segment.symbol.displayName)
            .put("uncertain", segment.uncertain)
            .put("edited", segment.edited)
    }))

internal fun decodeChordTimeline(data: JSONObject): ChordTimeline {
    val segments = data.getJSONArray("segments")
    return ChordTimeline(
        durationMs = data.getLong("durationMs"),
        segments = List(segments.length()) { index ->
            val segment = segments.getJSONObject(index)
            ChordSegment(
                segment.getLong("startMs"),
                requireNotNull(ChordSymbol.parse(segment.getString("symbol"))),
                uncertain = segment.getBoolean("uncertain"),
                edited = segment.getBoolean("edited"),
            )
        },
        key = data.optJSONObject("key")?.let { ChordKey(it.getInt("tonic"), it.getBoolean("minor")) },
        fromAccompaniment = data.getBoolean("fromAccompaniment"),
    )
}
