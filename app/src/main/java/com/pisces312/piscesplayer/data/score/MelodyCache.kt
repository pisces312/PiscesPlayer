package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.game.GameNote
import com.pisces312.piscesplayer.data.stems.StemSource
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

private const val CACHE_VERSION = 1

internal class MelodyCache(
    private val root: File,
    private val modelId: String = GAME_MODEL_ID,
    private val originalAudio: Boolean = false,
) {
    fun load(source: StemSource, generation: String?, expectedDurationMs: Long? = null): MelodyInput? = runCatching {
        val payload = JSONObject(File(root, source.key + ".json").readText())
        if (payload.getInt("version") != CACHE_VERSION ||
            payload.getString("model") != modelId ||
            payload.getString("uri") != source.uri ||
            payload.getLong("size") != source.size ||
            payload.getLong("modified") != source.modified ||
            (generation != null && payload.getString("generation") != generation)
        ) return null

        decodeMelodyInput(payload, originalAudio).takeIf {
            expectedDurationMs == null || it.durationMs == expectedDurationMs
        }
    }.getOrNull()

    fun save(source: StemSource, generation: String, result: MelodyInput) {
        val payload = encodeMelodyInput(result)
            .put("version", CACHE_VERSION)
            .put("model", modelId)
            .put("uri", source.uri)
            .put("size", source.size)
            .put("modified", source.modified)
            .put("generation", generation)
        check(root.isDirectory || root.mkdirs() || root.isDirectory)
        val staging = Files.createTempFile(root.toPath(), "melody-", ".tmp")
        try {
            staging.toFile().writeText(payload.toString())
            Files.move(staging, File(root, source.key + ".json").toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(staging)
        }
    }
}


internal fun encodeMelodyInput(result: MelodyInput): JSONObject = JSONObject()
    .put("duration", result.durationMs)
    .put("beats", JSONArray(result.beatsMs))
    .put("downbeat", result.downbeatIndex)
    .put("meter", result.beatsPerBar)
    .apply {
        result.piano?.let { piano ->
            put("velocities", JSONArray(piano.velocities))
            put("pedals", JSONArray(piano.pedals.map { JSONArray(listOf(it.start, it.end, it.control)) }))
        }
    }
    .put("notes", JSONArray(result.notes.map { note -> JSONArray(listOf(note.start, note.end, note.pitch)) }))

internal fun decodeMelodyInput(payload: JSONObject, originalAudio: Boolean = false): MelodyInput {
    val durationMs = payload.getLong("duration").also { require(it > 0) }
    val encodedBeats = payload.getJSONArray("beats")
    val beats = List(encodedBeats.length()) { encodedBeats.getLong(it) }
    val downbeat = payload.getInt("downbeat")
    val meter = payload.getInt("meter")
    require(beats.size >= 2 && beats.first() in 0 until durationMs &&
        (beats.last() < durationMs || beats.size == 2 && beats.last() == beats.first() + 500) &&
        beats.zipWithNext().all { (a, b) -> a < b } && meter in 2..4 && downbeat in 0 until meter)
    val encodedNotes = payload.getJSONArray("notes")
    val notes = List(encodedNotes.length()) { index ->
        val note = encodedNotes.getJSONArray(index)
        GameNote(note.getDouble(0), note.getDouble(1), note.getInt(2)).also {
            require(it.start >= 0 && it.end > it.start && it.end <= (durationMs + 1) / 1_000.0 && it.pitch in 0..127)
        }
    }
    if (originalAudio) {
        require(notes.groupBy(GameNote::pitch).values.all { events ->
            events.zipWithNext().all { (a, b) -> a.end <= b.start }
        })
    } else {
        require(notes.zipWithNext().all { (a, b) -> a.end <= b.start })
    }
    val piano = payload.optJSONArray("velocities")?.let { velocities ->
        require(originalAudio && velocities.length() == notes.size)
        val pedals = payload.getJSONArray("pedals")
        PianoPerformance(List(notes.size) { velocities.getInt(it).also { v -> require(v in 0..127) } },
            List(pedals.length()) {
                val row = pedals.getJSONArray(it)
                PianoPedal(row.getDouble(0), row.getDouble(1), row.getInt(2))
            })
    }
    return MelodyInput(durationMs, beats, downbeat, meter, notes, chords = null, originalAudio = originalAudio, piano = piano)
}
