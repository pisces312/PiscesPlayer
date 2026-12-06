package com.pisces312.piscesplayer.data.stems

import android.content.Context
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import timber.log.Timber

internal const val SPLEETER_MODEL_URL =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/source-separation-models/" +
        "sherpa-onnx-spleeter-2stems-fp16.tar.bz2"

private const val SPLEETER_ARCHIVE_NAME = "sherpa-onnx-spleeter-2stems-fp16.tar.bz2"
private const val DOWNLOAD_READ_TIMEOUT_SECONDS = 120L
private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024

/** Archive plus staging peak is ~113 MB; refuse early instead of failing halfway through. */
private const val REQUIRED_FREE_BYTES = 200L * 1024 * 1024

internal enum class StemModelInstallFailure { NETWORK, SPACE, MISMATCH, UNKNOWN }

internal class StemModelInstallException(
    val failure: StemModelInstallFailure,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Unpacks [wanted] entries from a `.tar.bz2` into [target], ignoring directory levels and every
 * other entry. Only the base name of an entry is used, so nothing can escape [target].
 */
internal fun extractSpleeterModels(
    archive: File,
    target: File,
    wanted: Set<String>,
    totalBytes: Long,
    checkCancellation: () -> Unit,
    onProgress: (Float) -> Unit,
) {
    val found = mutableSetOf<String>()
    var written = 0L
    try {
        archive.inputStream().buffered().use { raw ->
            BZip2CompressorInputStream(raw, true).use { compressed ->
                TarArchiveInputStream(compressed).use { tar ->
                    while (found.size < wanted.size) {
                        checkCancellation()
                        val entry = tar.nextEntry ?: break
                        if (entry.isDirectory) continue
                        val name = entry.name.substringAfterLast('/')
                        if (name !in wanted) continue
                        File(target, name).outputStream().buffered().use { output ->
                            val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                            while (true) {
                                checkCancellation()
                                val count = tar.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                written += count
                                onProgress((written.toFloat() / totalBytes.coerceAtLeast(1L)).coerceIn(0f, 1f))
                            }
                        }
                        found += name
                    }
                }
            }
        }
    } catch (error: StemModelInstallException) {
        throw error
    } catch (error: IOException) {
        Timber.w(error, "Cannot unpack the Spleeter archive")
        throw StemModelInstallException(
            StemModelInstallFailure.UNKNOWN,
            error.message ?: "Cannot unpack the archive",
            error,
        )
    }
    if (found != wanted) {
        throw StemModelInstallException(
            StemModelInstallFailure.MISMATCH,
            "Archive is missing ${(wanted - found).sorted()}",
        )
    }
}

/**
 * Downloads the Spleeter FP16 two-stem archive and unpacks the two ONNX weights into a
 * temporary directory. Verification and installation stay in [StemSeparation] so the
 * download path and the folder-import path share one set of rules.
 */
@Singleton
class StemModelInstaller @Inject constructor(
    @ApplicationContext context: Context,
    baseClient: OkHttpClient,
) {
    private val appContext = context.applicationContext
    private val client = baseClient.newBuilder()
        .readTimeout(DOWNLOAD_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var call: Call? = null

    fun cancel() {
        call?.cancel()
    }

    fun requireFreeSpace() {
        val available = runCatching {
            StatFs(appContext.noBackupFilesDir.absolutePath).availableBytes
        }.getOrDefault(Long.MAX_VALUE)
        if (available < REQUIRED_FREE_BYTES) {
            throw StemModelInstallException(
                StemModelInstallFailure.SPACE,
                "Not enough free space: $available",
            )
        }
    }

    /**
     * Returns a temporary directory holding [names]. The caller deletes it. Any failure
     * removes the directory and the partial archive before throwing.
     */
    fun fetchModels(
        names: List<String>,
        expectedBytes: List<Long>,
        checkCancellation: () -> Unit,
        onDownload: (Float) -> Unit,
        onExtract: (Float) -> Unit,
    ): File {
        val archive = File(appContext.cacheDir, "$SPLEETER_ARCHIVE_NAME.part")
        val extracted = File(appContext.cacheDir, "spleeter-extract-${System.nanoTime()}")
        try {
            archive.parentFile?.mkdirs()
            archive.delete()
            download(archive, checkCancellation, onDownload)
            checkCancellation()
            check(extracted.mkdirs()) { "Cannot create the extraction directory" }
            extractSpleeterModels(
                archive = archive,
                target = extracted,
                wanted = names.toSet(),
                totalBytes = expectedBytes.sum(),
                checkCancellation = checkCancellation,
                onProgress = onExtract,
            )
            return extracted
        } catch (error: Exception) {
            extracted.deleteRecursively()
            throw error
        } finally {
            archive.delete()
            call = null
        }
    }

    private fun download(archive: File, checkCancellation: () -> Unit, onProgress: (Float) -> Unit) {
        val request = Request.Builder().url(SPLEETER_MODEL_URL).get().build()
        val pending = client.newCall(request)
        call = pending
        try {
            pending.execute().use { response ->
                if (!response.isSuccessful) {
                    throw StemModelInstallException(StemModelInstallFailure.NETWORK, "HTTP ${response.code}")
                }
                val body = response.body
                val total = body.contentLength().takeIf { it > 0L } ?: 0L
                body.byteStream().use { input ->
                    archive.outputStream().use { output ->
                        val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                        var written = 0L
                        var lastPercent = -1
                        while (true) {
                            checkCancellation()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            written += count
                            val percent = if (total > 0L) (written * 100 / total).toInt() else -1
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(if (total > 0L) (written.toFloat() / total).coerceIn(0f, 1f) else 0f)
                            }
                        }
                        if (total > 0L && written != total) {
                            throw StemModelInstallException(
                                StemModelInstallFailure.NETWORK,
                                "Truncated download: $written of $total",
                            )
                        }
                    }
                }
            }
        } catch (error: StemModelInstallException) {
            throw error
        } catch (error: IOException) {
            throw StemModelInstallException(
                StemModelInstallFailure.NETWORK,
                error.message ?: "Download failed",
                error,
            )
        }
    }
}
