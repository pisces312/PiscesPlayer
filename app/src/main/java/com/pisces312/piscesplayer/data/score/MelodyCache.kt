package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.game.GameNote
import com.pisces312.piscesplayer.data.stems.StemSource
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

private const val CACHE_VERSION = 1

internal class MelodyCache(private val root: File) {
    fun load(source: StemSource, generation: String, durationMs: Long): MelodyInput? = runCatching {
        val payload = JSONObject(File(root, source.key + ".json").readText())
        if (payload.getInt("version") != CACHE_VERSION ||
            payload.getString("model") != GAME_MODEL_ID ||
            payload.getString("uri") != source.uri ||
            payload.getLong("size") != source.size ||
            payload.getLong("modified") != source.modified ||
            payload.getString("generation") != generation ||
            payload.getLong("duration") != durationMs
        ) return null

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
        require(notes.zipWithNext().all { (a, b) -> a.end <= b.start })
        MelodyInput(durationMs, beats, downbeat, meter, notes, chords = null)
    }.getOrNull()

    fun save(source: StemSource, generation: String, result: MelodyInput) {
        val payload = JSONObject()
            .put("version", CACHE_VERSION)
            .put("model", GAME_MODEL_ID)
            .put("uri", source.uri)
            .put("size", source.size)
            .put("modified", source.modified)
            .put("generation", generation)
            .put("duration", result.durationMs)
            .put("beats", JSONArray(result.beatsMs))
            .put("downbeat", result.downbeatIndex)
            .put("meter", result.beatsPerBar)
            .put("notes", JSONArray(result.notes.map { note -> JSONArray(listOf(note.start, note.end, note.pitch)) }))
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
