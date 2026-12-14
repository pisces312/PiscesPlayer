package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.stems.stemHex
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val GAME_MODEL_ZIP_URL = "https://github.com/openvpi/GAME/releases/download/v1.0.3/GAME-1.0.3-small-onnx.zip"
internal const val GAME_MODEL_ZIP_BYTES = 45_676_364L
private const val GAME_MODEL_ZIP_SHA256 = "00ba0c64115b6b874d9ea4afd3e6cf822abda2a04e52569233b0a044fd40e4e8"

internal suspend fun downloadGameModelArchive(client: OkHttpClient, archive: File, onProgress: (Float) -> Unit) =
    downloadScoreModelArchive(client, archive, GAME_MODEL_ZIP_URL, GAME_MODEL_ZIP_BYTES, GAME_MODEL_ZIP_SHA256, onProgress)

internal suspend fun downloadScoreModelArchive(
    client: OkHttpClient,
    archive: File,
    url: String,
    expectedBytes: Long,
    sha256: String,
    onProgress: (Float) -> Unit,
) = coroutineScope {
    val request = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
    val call = client.newCall(request)
    val cancelCall = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            call.cancel()
        }
    }
    try {
        call.execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} downloading score model")
            val body = response.body
            val length = body.contentLength()
            if (length >= 0L && length != expectedBytes) throw IOException("Unexpected score model archive length")
            archive.outputStream().buffered().use { output ->
                copyVerifiedScoreModel(
                    body.byteStream(), output, expectedBytes, sha256,
                    checkCancellation = { ensureActive() },
                    onProgress = onProgress,
                )
            }
        }
    } catch (error: IOException) {
        ensureActive()
        throw error
    } finally {
        cancelCall.cancel()
    }
}

internal fun copyVerifiedScoreModel(
    input: InputStream,
    output: OutputStream,
    expectedBytes: Long,
    expectedDigest: String,
    checkCancellation: () -> Unit,
    onProgress: (Float) -> Unit,
) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(65_536)
    var written = 0L
    var lastPercent = -1
    while (true) {
        checkCancellation()
        val count = input.read(buffer)
        if (count < 0) break
        written += count
        if (written > expectedBytes) throw IOException("Oversized score model download")
        output.write(buffer, 0, count)
        digest.update(buffer, 0, count)
        val percent = (written * 100 / expectedBytes).toInt()
        if (percent != lastPercent && percent < 100) {
            onProgress(percent / 100f)
            lastPercent = percent
        }
    }
    checkCancellation()
    if (written != expectedBytes || digest.digest().stemHex() != expectedDigest) {
        throw IOException("Incomplete or invalid score model download")
    }
    onProgress(1f)
}
