package com.pisces312.piscesplayer.data.talkingpiano

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal data class TalkingPianoSource(
    val name: String? = null,
    val vocals: SavedVocalRange? = null,
)

internal data class SavedVocalRange(val songUri: String, val range: VocalRange)

internal data class TalkingPianoResult(
    val id: String,
    val createdAt: Long,
    val durationMs: Int,
    val source: TalkingPianoSource,
)

internal class TalkingPianoHistory(private val directory: File) {
    suspend fun list(): List<TalkingPianoResult> = withContext(Dispatchers.IO) {
        directory.listFiles().orEmpty()
            .filter { it.extension == "entry" }
            .mapNotNull { file ->
                try {
                    input(file).use { readHeader(it, file.nameWithoutExtension) }
                } catch (_: IOException) {
                    null
                }
            }
            .sortedByDescending(TalkingPianoResult::createdAt)
    }

    suspend fun save(midi: ByteArray, durationMs: Int, source: TalkingPianoSource): TalkingPianoResult =
        withContext(Dispatchers.IO) {
            val result = TalkingPianoResult(UUID.randomUUID().toString(), System.currentTimeMillis(), durationMs, source)
            check(directory.isDirectory || directory.mkdirs())
            val staging = File.createTempFile(result.id, ".part", directory)
            try {
                DataOutputStream(staging.outputStream().buffered()).use { out ->
                    out.writeInt(1)
                    out.writeLong(result.createdAt)
                    out.writeInt(result.durationMs)
                    out.writeUTF(source.name.orEmpty())
                    out.writeUTF(source.vocals?.songUri.orEmpty())
                    if (source.vocals != null) {
                        out.writeLong(source.vocals.range.startMs)
                        out.writeLong(source.vocals.range.endMs)
                    }
                    out.write(midi)
                }
                Files.move(staging.toPath(), file(result).toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally {
                staging.delete()
            }
            result
        }

    suspend fun read(result: TalkingPianoResult): ByteArray = withContext(Dispatchers.IO) {
        input(file(result)).use {
            readHeader(it, result.id)
            it.readBytes()
        }
    }

    suspend fun delete(result: TalkingPianoResult) = withContext(Dispatchers.IO) {
        Files.deleteIfExists(file(result).toPath())
    }

    private fun file(result: TalkingPianoResult) = File(directory, "${result.id}.entry")

    private fun input(file: File) = DataInputStream(file.inputStream().buffered())

    private fun readHeader(input: DataInputStream, id: String): TalkingPianoResult {
        if (input.readInt() != 1) throw IOException("Unknown Talking Piano history version")
        val createdAt = input.readLong()
        val durationMs = input.readInt()
        if (durationMs !in 1..MAX_TALKING_PIANO_CLIP_MS) throw IOException("Invalid clip duration")
        val name = input.readUTF().ifEmpty { null }
        val vocals = input.readUTF().ifEmpty { null }?.let { uri ->
            val range = VocalRange(input.readLong(), input.readLong())
            if (range.startMs < 0 || range.durationMs !in 1..MAX_TALKING_PIANO_CLIP_MS) {
                throw IOException("Invalid source clip range")
            }
            SavedVocalRange(uri, range)
        }
        return TalkingPianoResult(id, createdAt, durationMs, TalkingPianoSource(name, vocals))
    }
}
