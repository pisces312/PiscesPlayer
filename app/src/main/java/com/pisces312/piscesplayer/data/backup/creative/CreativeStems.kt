package com.pisces312.piscesplayer.data.backup.creative

import com.pisces312.piscesplayer.data.audio.audioFileSha256
import com.pisces312.piscesplayer.data.audio.decodeStoredMp3
import com.pisces312.piscesplayer.data.audio.readStoredMp3
import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import com.pisces312.piscesplayer.data.stems.StemSource
import com.pisces312.piscesplayer.data.stems.StemStore
import com.pisces312.piscesplayer.data.stems.stemWriteLock
import com.pisces312.piscesplayer.data.stems.wavHeader
import java.io.DataInputStream
import java.io.File

internal fun stemManifestName(kind: CreativeKind): String =
    if (kind == CreativeKind.STEMS) "manifest.json" else "manifest-high.json"

internal class CreativeStemManifest(file: File, key: String, kind: CreativeKind) {
    private val data = creativeJson(file)
    val uri: String = data.getString("uri")
    val size: Long = data.getLong("size")
    val modified: Long = data.getLong("modified")
    val generation: String = data.getString("generation")
    private val frames = data.getLong("frames")
    val format = data.optString("audioFormat", "wav")
    private val names = listOf("vocals", "accompaniment").associateWith(data::getString)

    init {
        require(StemSource(uri, "", size, modified).key == key)
        val pattern = if (kind == CreativeKind.STEMS) "result-[0-9]+" else "result-high-[0-9]+"
        require(generation.matches(Regex(pattern)) && generation.length <= 64)
        require(frames in 1..1_073_741_814 && data.getInt("sampleRate") == STEM_SAMPLE_RATE && format in setOf("wav", "mp3"))
        for ((track, name) in names) {
            require(name.length in 1..150 && name.endsWith(".$track.$format") &&
                name.none { it in "/\\:\u0000" || it.isISOControl() })
        }
    }

    fun trackName(track: String): String = names.getValue(track)

    fun originalHash(track: String): String? = data.optJSONObject("originalWavSha256")?.optString(track)
        ?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }

    fun validateTrack(file: File, check: (() -> Unit)? = null) {
        if (format == "mp3") {
            val mp3 = readStoredMp3(file)
            require(mp3.channels == 2 && mp3.frames == frames)
            if (check != null) decodeStoredMp3(file, frames, 2, null, check)
            return
        }
        require(file.length() == 44 + frames * 4)
        val header = ByteArray(44)
        DataInputStream(file.inputStream()).use { it.readFully(header) }
        require(header.contentEquals(wavHeader(frames)))
    }

    fun matches(song: CreativeSong): Boolean = song.uri == uri && song.bytes == size && song.modified == modified

    fun rewrite(file: File, target: StemSource) {
        data.put("uri", target.uri).put("size", target.size).put("modified", target.modified)
        file.writeText(data.toString())
    }
}

internal fun restoreStemFiles(
    root: File,
    item: CreativeItem,
    source: StemSource,
    files: Map<String, File>,
    check: () -> Unit,
): Boolean? {
    val manifestFile = files.getValue("manifest")
    val manifest = CreativeStemManifest(manifestFile, item.key, item.kind)
    require(item.song?.let(manifest::matches) == true)
    val work = File(manifestFile.parentFile, "stem")
    val name = stemManifestName(item.kind)
    val validated = File(work, "${source.key}/$name")
    val generation = File(validated.parentFile, manifest.generation)
    val tracks = listOf("vocals", "accompaniment")
    for (track in tracks) {
        val part = files.getValue(track)
        val encoded = item.parts.single { it.name == track }.format
        require((encoded ?: "wav") == manifest.format)
        manifest.validateTrack(part, check)
        atomicCreativeMove(part, File(generation, manifest.trackName(track)))
    }
    manifest.rewrite(manifestFile, source)
    atomicCreativeMove(manifestFile, validated)
    if (item.kind == CreativeKind.STEMS) require(StemStore(work).find(source) != null)

    return synchronized(stemWriteLock) {
        val target = File(root, "${source.key}/$name")
        val targetGeneration = File(target.parentFile, manifest.generation)
        if (target.exists()) {
            val same = sameCreativeFile(validated, target, check) &&
                listOf("vocals", "accompaniment").all {
                    val track = manifest.trackName(it)
                    val current = File(targetGeneration, track)
                    current.isFile && sameCreativeFile(File(generation, track), current, check)
                }
            if (same) return@synchronized false
            val existing = runCatching { CreativeStemManifest(target, source.key, item.kind) }.getOrNull()
            if (existing != null && existing.generation == manifest.generation && existing.format != manifest.format) {
                val backedUp = tracks.all { track ->
                    val oldFile = File(targetGeneration, existing.trackName(track))
                    val newFile = File(generation, manifest.trackName(track))
                    if (!oldFile.isFile) return@all false
                    if (manifest.format == "mp3") {
                        manifest.originalHash(track) == audioFileSha256(oldFile, check)
                    } else {
                        existing.originalHash(track) == audioFileSha256(newFile, check)
                    }
                }
                if (backedUp) return@synchronized false
            }
            return@synchronized null
        }
        if (targetGeneration.exists()) return@synchronized null
        atomicCreativeMove(generation, targetGeneration)
        try {
            atomicCreativeMove(validated, target)
        } catch (error: Exception) {
            targetGeneration.deleteRecursively()
            throw error
        }
        true
    }
}
