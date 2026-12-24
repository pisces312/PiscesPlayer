package com.pisces312.piscesplayer.data.voice

import android.content.Context
import com.pisces312.piscesplayer.data.score.downloadScoreModelArchive
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

@Singleton
internal class VoiceModel @Inject constructor(
    @ApplicationContext context: Context,
    private val client: OkHttpClient,
) {
    val directory = File(context.noBackupFilesDir, "models/voice-kws/zh-en-3m-2025-12-20")
    private val installLock = Mutex()

    fun isInstalled() = files.all { File(directory, it.name).length() == it.bytes }

    suspend fun download(progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        installLock.withLock {
            if (isInstalled()) return@withLock
            val parent = checkNotNull(directory.parentFile)
            Files.createDirectories(parent.toPath())
            val staging = Files.createTempDirectory(parent.toPath(), "incoming-").toFile()
            try {
                var completedBytes = 0L
                for (file in files) {
                    downloadScoreModelArchive(client, File(staging, file.name), "$SOURCE/${file.path}", file.bytes, file.sha256) {
                        progress((completedBytes + it * file.bytes) / MODEL_BYTES)
                    }
                    completedBytes += file.bytes
                }
                ensureActive()
                directory.deleteRecursively()
                Files.move(staging.toPath(), directory.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    suspend fun delete() = withContext(Dispatchers.IO) {
        installLock.withLock { directory.deleteRecursively() }
    }

    private data class ModelFile(val path: String, val name: String, val bytes: Long, val sha256: String)

    private companion object {
        const val SOURCE = "https://modelscope.cn/models/pkufool/icefall-kws-zipformer-zh-en-3M-2025-12-20/resolve/master"
        const val MODEL_BYTES = 5_448_042L
        val files = listOf(
            ModelFile("onnx/encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx", "encoder.onnx", 4_599_656,
                "408bbd740838c42d5bf6d1c5b80b3c88b616c7860b92d980328b5b068c76ae48"),
            ModelFile("onnx/decoder-epoch-13-avg-2-chunk-16-left-64.onnx", "decoder.onnx", 759_829,
                "63a22dd60f40fff082ac3e09afa507f6787da36df76ded2fbe145fa233e22c21"),
            ModelFile("onnx/joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx", "joiner.onnx", 86_629,
                "190d4067b4cc20b72a42a1916e69d92052000fb7051a427ebb1bc72a69207dc1"),
            ModelFile("data/lang_phone/tokens.txt", "tokens.txt", 1_928,
                "2d3f32311f9b692b964da3c90e830258d3e78e013cb0c992dbfb15cd5a1a71b0"),
        )
    }
}
