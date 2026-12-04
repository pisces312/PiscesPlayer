package com.pisces312.piscesplayer.data.karaoke

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.DocumentsContract
import androidx.annotation.Keep
import com.pisces312.piscesplayer.data.stems.PCM_FRAME_BYTES
import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import com.pisces312.piscesplayer.data.stems.wavHeader
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val EXPORT_BLOCK_FRAMES = 4096
private const val MP3_BIT_RATE_KBPS = 192
private val invalidExportName = Regex("""[\p{Cntrl}/\\:*?"<>|]""")

internal enum class KaraokeExportFormat(val extension: String, val mimeType: String) {
    WAV("wav", "audio/wav"),
    MP3("mp3", "audio/mpeg"),
}

internal val karaokeMp3Available: Boolean
    get() = Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.any { it == "arm64-v8a" || it == "x86_64" }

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
            val temporary = if (draft.legacyMix && format == KaraokeExportFormat.WAV) null else {
                File.createTempFile("karaoke-export-", ".${format.extension}", context.cacheDir)
            }
            try {
                if (temporary != null) {
                    KaraokePcmSource(
                        draft.backing, 0, draft.frames, draft.voice, 0, 1,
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
    val bytes = ByteBuffer.allocate(EXPORT_BLOCK_FRAMES * PCM_FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN)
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
    check(karaokeMp3Available) { "MP3 encoder unavailable" }
    KaraokeMp3Native.load()
    val encoder = KaraokeMp3Native.open(STEM_SAMPLE_RATE, MP3_BIT_RATE_KBPS)
    check(encoder != 0L) { "Could not initialize MP3 encoder" }
    try {
        val bytes = ByteArray(EXPORT_BLOCK_FRAMES * 5 / 4 + 7200)
        RandomAccessFile(file, "rw").use { output ->
            forEachBlock(job) { samples, count ->
                val written = KaraokeMp3Native.encode(encoder, samples, count, bytes)
                check(written >= 0) { "MP3 encoding failed ($written)" }
                output.write(bytes, 0, written)
            }
            val written = KaraokeMp3Native.flush(encoder, bytes)
            check(written >= 0) { "Could not finish MP3 encoding ($written)" }
            output.write(bytes, 0, written)
            val tagBytes = KaraokeMp3Native.tag(encoder, bytes)
            check(tagBytes in 1..bytes.size && tagBytes <= output.length()) { "Invalid MP3 timing metadata" }
            output.seek(0)
            output.write(bytes, 0, tagBytes)
        }
    } finally {
        KaraokeMp3Native.close(encoder)
    }
}

private inline fun KaraokePcmSource.forEachBlock(job: CoroutineContext, write: (ShortArray, Int) -> Unit) {
    val samples = ShortArray(EXPORT_BLOCK_FRAMES * 2)
    var position = 0L
    while (position < frames) {
        job.ensureActive()
        val count = read(position, samples, EXPORT_BLOCK_FRAMES)
        check(count > 0) { "Unexpected end of karaoke PCM" }
        write(samples, count)
        position += count
    }
}

@Keep
private object KaraokeMp3Native {
    private val libraryLoaded by lazy { System.loadLibrary("karaoke_mp3") }

    fun load() {
        try {
            libraryLoaded
        } catch (error: LinkageError) {
            throw IllegalStateException("MP3 encoder unavailable", error)
        }
    }

    external fun open(sampleRate: Int, bitRate: Int): Long
    external fun encode(encoder: Long, pcm: ShortArray, frames: Int, output: ByteArray): Int
    external fun flush(encoder: Long, output: ByteArray): Int
    external fun tag(encoder: Long, output: ByteArray): Int
    external fun close(encoder: Long)
}
