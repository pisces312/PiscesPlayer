package com.pisces312.piscesplayer.data.chords

import com.pisces312.piscesplayer.data.score.downloadScoreModelArchive
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

internal const val CHORD_MINI_MAX_DURATION_MS = 720_000L

internal class ChordMiniModelFile(filesDir: File, baseClient: OkHttpClient) {
    private val directory = File(filesDir, "chord-mini/$REVISION")
    private val file = File(directory, "chordnet.onnx")
    private val client = baseClient.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()

    fun isInstalled() = file.isFile && file.length() == MODEL_BYTES

    suspend fun getOrDownload(onDownload: (Float?) -> Unit): File {
        if (isInstalled()) return file
        Files.createDirectories(directory.toPath())
        val temp = File.createTempFile("chordnet-", ".part", directory)
        try {
            onDownload(0f)
            downloadScoreModelArchive(client, temp, MODEL_URL, MODEL_BYTES, MODEL_SHA256) {
                onDownload(it)
            }
            Files.move(temp.toPath(), file.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return file
        } finally {
            temp.delete()
            onDownload(null)
        }
    }

    private companion object {
        const val REVISION = "8ab85fc0f61439900cd07ac21257a43eac57075c"
        const val MODEL_URL = "https://huggingface.co/musetric/chordmini-onnx/resolve/$REVISION/chordnet.onnx"
        const val MODEL_BYTES = 17_080_550L
        const val MODEL_SHA256 = "1faee8e1cf168300afe0f47517e76836ac200c3841b0fb430fad7dfea5ad6394"
    }
}
