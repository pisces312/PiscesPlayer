package com.pisces312.piscesplayer.data.backup.creative

import com.pisces312.piscesplayer.data.audio.STEM_MP3_KBPS
import com.pisces312.piscesplayer.data.audio.audioFileSha256
import com.pisces312.piscesplayer.data.audio.decodeStoredMp3
import com.pisces312.piscesplayer.data.audio.readStoredMp3
import com.pisces312.piscesplayer.data.stems.CompressedStems
import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import com.pisces312.piscesplayer.data.stems.StemResult
import com.pisces312.piscesplayer.data.stems.StemSource
import com.pisces312.piscesplayer.data.stems.StemStore
import com.pisces312.piscesplayer.data.stems.compressStemPair
import com.pisces312.piscesplayer.data.stems.setCompressedStemNames
import com.pisces312.piscesplayer.data.stems.stemWriteLock
import com.pisces312.piscesplayer.data.stems.wavHeader
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException

internal fun stemManifestName(kind: CreativeKind): String =
    if (kind == CreativeKind.STEMS) "manifest.json" else "manifest-high.json"

internal val stemKinds = setOf(CreativeKind.STEMS, CreativeKind.LEGACY_STEMS)
private val stemTracks = listOf("vocals", "accompaniment")

internal val CreativeExportItem.hasWavStems: Boolean
    get() = item.kind in stemKinds && item.parts.all { it.format == null }

internal fun CreativePart.estimatedStemMp3Bytes(): Long =
    ((size - 44) / 4) * STEM_MP3_KBPS * 1000 / (STEM_SAMPLE_RATE * 8L) + 2048

internal class CreativeStemCompressionFailed(cause: Exception) : IOException(cause)

internal class CreativeStemManifest(file: File, key: String, kind: CreativeKind) {
    private val data = creativeJson(file)
    val uri: String = data.getString("uri")
    val size: Long = data.getLong("size")
    val modified: Long = data.getLong("modified")
    val generation: String = data.getString("generation")
    val frames = data.getLong("frames")
    val format = data.optString("audioFormat", "wav")
    private val names = stemTracks.associateWith(data::getString)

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

    fun writeCompressed(file: File, compressed: CompressedStems) {
        setCompressedStemNames(data, compressed)
        file.writeText(data.toString())
    }
}

internal fun compressCreativeStems(source: CreativeExportItem, staging: File, check: () -> Unit): CreativeExportItem {
    require(source.hasWavStems)
    check()
    val item = source.item
    val files = item.parts.indices.associate { item.parts[it].name to source.unchangedFile(it) }
    val manifestFile = files.getValue("manifest")
    val manifest = CreativeStemManifest(manifestFile, item.key, item.kind)
    if (manifest.format != "wav" || stemTracks.any { track ->
            File(manifestFile.parentFile, "${manifest.generation}/${manifest.trackName(track)}") != files.getValue(track)
        }) throw CreativeArchive.Changed()
    val packed = try {
        val target = Files.createTempDirectory(staging.toPath(), "stems-").toFile()
        val raw = StemResult(files.getValue("vocals"), files.getValue("accompaniment"), manifest.frames)
        val compressed = compressStemPair(raw, target, check)
        val packedManifest = File(target, manifestFile.name)
        manifest.writeCompressed(packedManifest, compressed)
        mapOf("manifest" to packedManifest, "vocals" to compressed.output.vocals,
            "accompaniment" to compressed.output.accompaniment)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        throw CreativeStemCompressionFailed(error)
    }
    item.parts.indices.forEach { source.unchangedFile(it) }
    val output = item.parts.map { packed.getValue(it.name) }
    val parts = item.parts.zip(output) { part, file ->
        part.copy(size = file.length(), format = "mp3".takeIf { part.name in stemTracks })
    }
    return CreativeExportItem(item.copy(parts = parts), output)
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
    for (track in stemTracks) {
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
                stemTracks.all {
                    val track = manifest.trackName(it)
                    val current = File(targetGeneration, track)
                    current.isFile && sameCreativeFile(File(generation, track), current, check)
                }
            if (same) return@synchronized false
            val existing = runCatching { CreativeStemManifest(target, source.key, item.kind) }.getOrNull()
            if (existing != null && existing.generation == manifest.generation && existing.format != manifest.format) {
                val backedUp = stemTracks.all { track ->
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
