package com.pisces312.piscesplayer.data.backup.creative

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
    private val names = listOf("vocals", "accompaniment").associateWith(data::getString)

    init {
        require(StemSource(uri, "", size, modified).key == key)
        val pattern = if (kind == CreativeKind.STEMS) "result-[0-9]+" else "result-high-[0-9]+"
        require(generation.matches(Regex(pattern)) && generation.length <= 64)
        require(frames in 1..1_073_741_814 && data.getInt("sampleRate") == STEM_SAMPLE_RATE)
        for ((track, name) in names) {
            require(name.length in 1..150 && name.endsWith(".$track.wav") &&
                name.none { it in "/\\:\u0000" || it.isISOControl() })
        }
    }

    fun trackName(track: String): String = names.getValue(track)

    fun validateTrack(file: File) {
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
    for (track in listOf("vocals", "accompaniment")) {
        val part = files.getValue(track)
        manifest.validateTrack(part)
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
            return@synchronized if (same) false else null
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
