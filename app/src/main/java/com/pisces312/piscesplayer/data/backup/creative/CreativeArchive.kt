package com.pisces312.piscesplayer.data.backup.creative

import com.pisces312.piscesplayer.data.rhythm.RhythmChartMeta
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal enum class CreativeKind { STEMS, LEGACY_STEMS, MELODY, ORIGINAL_SCORE, CHORDS, RHYTHM, KARAOKE, CLASSICAL }

@Serializable
internal data class CreativeSong(
    val id: String,
    val uri: String,
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val fingerprint: String,
    val bytes: Long? = null,
    val modified: Long? = null,
)

@Serializable
internal data class CreativePart(val name: String, val size: Long, val format: String? = null)

@Serializable
internal data class CreativeItem(
    val kind: CreativeKind,
    val label: String,
    val key: String,
    val parts: List<CreativePart>,
    val song: CreativeSong? = null,
    val charts: List<RhythmChartMeta> = emptyList(),
    val pianoMode: Boolean? = null,
) {
    val count: Int get() = if (kind == CreativeKind.RHYTHM) charts.size else 1
}

@Serializable
internal data class CreativeManifest(
    val items: List<CreativeItem>,
    val exportIssues: List<CreativeIssue> = emptyList(),
) {
    val compressed: Boolean get() = items.any { item -> item.parts.any { it.format == "mp3" } }
    val bytes: Long get() = items.sumOf { entry -> entry.parts.sumOf(CreativePart::size) }
    val stagingBytes: Long get() = bytes + items.sumOf { it.parts.size.toLong() * 4096 } + 4 * 1024 * 1024L
}

@Serializable
internal enum class CreativeIssueType { INCOMPLETE, UNMATCHED, CONFLICT, INVALID, FAILED }

@Serializable
internal data class CreativeIssue(val type: CreativeIssueType, val kind: CreativeKind, val label: String)

internal data class CreativeExportItem(
    val item: CreativeItem,
    val files: List<File>,
    val modified: List<Long> = files.map(File::lastModified),
) {
    fun unchangedFile(index: Int): File = files[index].also { file ->
        if (!file.isFile || file.length() != item.parts[index].size || file.lastModified() != modified[index]) {
            throw CreativeArchive.Changed()
        }
    }
}

internal object CreativeArchive {
    private val legacyMagic = "PISCES-CREATIVE-1\n".encodeToByteArray()
    private val compressedMagic = "PISCES-CREATIVE-2\n".encodeToByteArray()
    private val hashSize = 32
    internal const val MAX_JSON_BYTES = 16 * 1024 * 1024L
    private const val MAX_BYTES = 128L * 1024 * 1024 * 1024
    private const val MAX_PARTS = 100_000
    private val json = Json

    class Invalid : java.io.IOException("Invalid or incomplete creative backup")
    class Changed : java.io.IOException("Creative files changed during export")
    class Space : java.io.IOException("Insufficient space to stage creative backup")

    fun readManifest(input: InputStream): CreativeManifest =
        checked { readHeader(DataInputStream(input)) }

    fun write(
        output: OutputStream,
        manifest: CreativeManifest,
        sources: List<CreativeExportItem>,
        check: () -> Unit,
        progress: (Long) -> Unit,
    ): Long {
        val stream = DataOutputStream(output.buffered())
        val header = json.encodeToString(CreativeManifest.serializer(), manifest).encodeToByteArray()
        validate(manifest)
        require(header.size in 1..MAX_JSON_BYTES)
        val magic = if (manifest.compressed) compressedMagic else legacyMagic
        stream.write(magic)
        stream.writeInt(header.size)
        stream.write(header)
        stream.write(sha256().digest(header))
        val buffer = ByteArray(128 * 1024)
        var transferred = 0L
        check(sources.map { it.item } == manifest.items)
        for (entry in sources) {
            val (item, files) = entry
            check(item.parts.size == files.size)
            for ((index, part) in item.parts.withIndex()) {
                check()
                val file = entry.unchangedFile(index)
                val digest = file.inputStream().buffered().use { source ->
                    copy(source, stream, part.size, buffer, check) { progress(transferred + it) }.also {
                        if (source.read() != -1) throw Changed()
                        entry.unchangedFile(index)
                    }
                }
                stream.write(digest)
                transferred += part.size
            }
        }
        stream.flush()
        return magic.size + Int.SIZE_BYTES + header.size + hashSize.toLong() +
            transferred + sources.sumOf { it.files.size.toLong() * hashSize }
    }

    fun extract(
        input: InputStream,
        expected: CreativeManifest,
        staging: File?,
        check: () -> Unit,
        progress: (Long) -> Unit,
    ): List<List<File>> {
        val stream = DataInputStream(input.buffered())
        if (checked { readHeader(stream) } != expected) throw Invalid()
        val buffer = ByteArray(128 * 1024)
        var transferred = 0L
        return expected.items.mapIndexed { index, item ->
            val directory = staging?.let { File(it, index.toString()).also { dir -> check(dir.mkdir()) } }
            item.parts.mapIndexedNotNull { partIndex, part ->
                check()
                val file = directory?.let { File(it, partIndex.toString()) }
                val output = file?.outputStream()
                val actual = try {
                    copy(stream, output, part.size, buffer, check) { progress(transferred + it) }
                } finally {
                    output?.close()
                }
                if (!actual.contentEquals(checked { stream.readExact(hashSize) })) throw Invalid()
                transferred += part.size
                file
            }
        }.also {
            if (stream.read() != -1) throw Invalid()
        }
    }

    fun verify(input: InputStream, manifest: CreativeManifest, check: () -> Unit, progress: (Long) -> Unit) {
        extract(input, manifest, null, check, progress)
    }

    private fun readHeader(stream: DataInputStream): CreativeManifest {
        val magic = stream.readExact(legacyMagic.size)
        val compressed = magic.contentEquals(compressedMagic)
        if (!compressed && !magic.contentEquals(legacyMagic)) throw Invalid()
        val length = stream.readInt()
        if (length !in 1..MAX_JSON_BYTES) throw Invalid()
        val metadata = stream.readExact(length)
        if (!sha256().digest(metadata).contentEquals(stream.readExact(hashSize))) throw Invalid()
        return json.decodeFromString(CreativeManifest.serializer(), metadata.decodeToString()).also {
            if (it.compressed != compressed) throw Invalid()
            validate(it)
        }
    }

    private fun validate(manifest: CreativeManifest) {
        var bytes = 0L
        var parts = 0
        val keys = HashSet<Triple<CreativeKind, String, Boolean>>()
        for (item in manifest.items) {
            if (!keys.add(Triple(item.kind, item.key, item.song != null)) || item.parts.isEmpty() ||
                !validCreativeItem(item)) throw Invalid()
            if (item.parts.map(CreativePart::name).toSet().size != item.parts.size) throw Invalid()
            val compressed = item.parts.filter { it.format != null }
            if (compressed.isNotEmpty()) {
                val expected = when (item.kind) {
                    CreativeKind.STEMS, CreativeKind.LEGACY_STEMS -> setOf("vocals", "accompaniment")
                    CreativeKind.KARAOKE -> setOf("backing.mp3", "voice.mp3")
                    else -> emptySet()
                }
                if (compressed.any { it.format != "mp3" } || compressed.map(CreativePart::name).toSet() != expected) {
                    throw Invalid()
                }
            } else if (item.kind == CreativeKind.KARAOKE && item.parts.any { it.name.endsWith(".mp3") }) {
                throw Invalid()
            }
            for (part in item.parts) {
                val limit = if (part.name in setOf("vocals", "accompaniment", "backing.wav", "voice.pcm", "legacy.wav", "backing.mp3", "voice.mp3")) {
                    0x1_0000_0007L
                } else {
                    MAX_JSON_BYTES
                }
                if (part.size !in 1..limit || ++parts > MAX_PARTS) throw Invalid()
                bytes += part.size
                if (bytes > MAX_BYTES) throw Invalid()
            }
        }
    }

    private fun copy(
        input: InputStream,
        output: OutputStream?,
        size: Long,
        buffer: ByteArray,
        check: () -> Unit,
        progress: (Long) -> Unit,
    ): ByteArray {
        val digest = sha256()
        var copied = 0L
        while (copied < size) {
            check()
            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), size - copied).toInt())
            if (count <= 0) throw Invalid()
            output?.write(buffer, 0, count)
            digest.update(buffer, 0, count)
            copied += count
            progress(copied)
        }
        return digest.digest()
    }

    private fun DataInputStream.readExact(size: Int): ByteArray = ByteArray(size).also(::readFully)
    private fun sha256(): MessageDigest = MessageDigest.getInstance("SHA-256")

    private inline fun <T> checked(block: () -> T): T = try {
        block()
    } catch (_: java.io.EOFException) {
        throw Invalid()
    } catch (_: IllegalArgumentException) {
        throw Invalid()
    }
}
