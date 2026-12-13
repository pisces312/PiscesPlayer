package com.pisces312.piscesplayer.data.karaoke

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.pisces312.piscesplayer.data.audio.KARAOKE_MP3_KBPS
import com.pisces312.piscesplayer.data.audio.MP3_BLOCK_FRAMES
import com.pisces312.piscesplayer.data.audio.mp3StorageAvailable
import com.pisces312.piscesplayer.data.audio.writeStoredMp3
import com.pisces312.piscesplayer.data.stems.PCM_FRAME_BYTES
import com.pisces312.piscesplayer.data.stems.wavHeader
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val invalidExportName = Regex("""[\p{Cntrl}/\\:*?"<>|]""")

internal enum class KaraokeExportFormat(val extension: String, val mimeType: String) {
    WAV("wav", "audio/wav"),
    MP3("mp3", "audio/mpeg"),
}

internal val karaokeMp3Available: Boolean
    get() = mp3StorageAvailable

internal suspend fun exportKaraoke(
    context: Context,
    folder: Uri,
    draft: KaraokeDraft,
    format: KaraokeExportFormat,
    backingGain: Float,
    voiceGain: Float,
) {
    var document: Uri? = null
    var complete = false
    try {
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            val resolver = context.contentResolver
            val pcmDirectory = if (draft.compressed) java.nio.file.Files.createTempDirectory(
                context.cacheDir.toPath(), "karaoke-pitch-",
            ).toFile() else null
            val temporary = if (draft.legacyMix && format == KaraokeExportFormat.WAV) null else {
                File.createTempFile("karaoke-export-", ".${format.extension}", context.cacheDir)
            }
            try {
                val rendered = pcmDirectory?.let { draft.materialize(it, job::ensureActive) } ?: draft
                if (temporary != null) {
                    KaraokePcmSource(
                        rendered.backing, 0, draft.frames, rendered.voice, 0, 1,
                        { if (draft.legacyMix) 1f else backingGain }, { voiceGain },
                    ).use { pcm ->
                        when (format) {
                            KaraokeExportFormat.WAV -> pcm.writeWav(temporary, job)
                            KaraokeExportFormat.MP3 -> pcm.writeMp3(temporary, job)
                        }
                    }
                }
                job.ensureActive()
                val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
                val title = draft.songTitle.replace(invalidExportName, "_")
                    .take(60).trim(' ', '.').ifBlank { "Karaoke" }
                val exportName = "$title - Karaoke - ${UUID.randomUUID().toString().take(8)}.${format.extension}"
                val destination = checkNotNull(DocumentsContract.createDocument(resolver, parent, format.mimeType, exportName))
                document = destination
                checkNotNull(resolver.openOutputStream(destination, "w")).buffered().use { output ->
                    (temporary ?: draft.backing).inputStream().use { input ->
                        val bytes = ByteArray(64 * 1024)
                        while (true) {
                            job.ensureActive()
                            val count = input.read(bytes)
                            if (count < 0) break
                            output.write(bytes, 0, count)
                        }
                    }
                }
            } finally {
                temporary?.delete()
                pcmDirectory?.deleteRecursively()
            }
        }
        complete = true
    } finally {
        val incomplete = document
        if (!complete && incomplete != null) withContext(NonCancellable + Dispatchers.IO) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, incomplete) }
        }
    }
}

private fun KaraokePcmSource.writeWav(file: File, job: CoroutineContext) {
    val bytes = ByteBuffer.allocate(MP3_BLOCK_FRAMES * PCM_FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    val shorts = bytes.asShortBuffer()
    file.outputStream().buffered().use { output ->
        output.write(wavHeader(frames))
        forEachBlock(job) { samples, count ->
            shorts.clear()
            shorts.put(samples, 0, count * 2)
            output.write(bytes.array(), 0, count * PCM_FRAME_BYTES)
        }
    }
}

private fun KaraokePcmSource.writeMp3(file: File, job: CoroutineContext) {
    writeStoredMp3(file, 2, KARAOKE_MP3_KBPS, abr = false, frames, job::ensureActive, ::read)
}

private inline fun KaraokePcmSource.forEachBlock(job: CoroutineContext, write: (ShortArray, Int) -> Unit) {
    val samples = ShortArray(MP3_BLOCK_FRAMES * 2)
    var position = 0L
    while (position < frames) {
        job.ensureActive()
        val count = read(position, samples, MP3_BLOCK_FRAMES)
        check(count > 0) { "Unexpected end of karaoke PCM" }
        write(samples, count)
        position += count
    }
}
