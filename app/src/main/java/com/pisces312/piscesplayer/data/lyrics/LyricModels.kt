package com.pisces312.piscesplayer.data.lyrics

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.pisces312.piscesplayer.data.preferences.HuggingFaceEndpoint
import com.pisces312.piscesplayer.data.preferences.UserPreferencesRepository
import com.pisces312.piscesplayer.data.score.copyVerifiedScoreModel
import com.pisces312.piscesplayer.data.score.downloadScoreModelArchive
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient

internal fun lyricModelDirectory(context: Context) =
    File(context.noBackupFilesDir, "models/sensevoice-small-2024-07-17")

internal fun resolveLyricModelUrl(url: String, endpoint: HuggingFaceEndpoint): String {
    val official = HuggingFaceEndpoint.OFFICIAL.baseUrl
    return if (url.startsWith(official)) endpoint.baseUrl + url.removePrefix(official) else url
}

@Singleton
internal class LyricModels @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: OkHttpClient,
    private val preferences: UserPreferencesRepository,
) {
    private val directory = lyricModelDirectory(context)

    fun isInstalled() = files.all { File(directory, it.name).length() == it.bytes }

    suspend fun install(folder: Uri?, progress: (Float) -> Unit) {
        if (isInstalled()) return
        val documents = folder?.let { uri ->
            val contents = DocumentFile.fromTreeUri(context, uri)?.listFiles()?.associateBy { it.name }
                ?: throw IOException("Unable to read the lyrics model folder")
            for (file in files) {
                if (contents[file.name]?.isFile != true) throw IOException("Missing model file: ${file.name}")
            }
            contents
        }
        val coroutine = currentCoroutineContext()
        val parent = checkNotNull(directory.parentFile)
        Files.createDirectories(parent.toPath())
        val bytes = files.sumOf { it.bytes }
        if (parent.usableSpace < bytes) throw IOException("Insufficient space for lyrics models")
        val hfEndpoint = if (documents == null) preferences.huggingFaceEndpointFlow.first() else null
        val staging = Files.createTempDirectory(parent.toPath(), "lyrics-model-").toFile()
        try {
            var done = 0L
            for (file in files) {
                coroutine.ensureActive()
                val target = File(staging, file.name)
                val onFileProgress: (Float) -> Unit = { progress((done + file.bytes * it) / bytes) }
                if (documents == null) {
                    val url = resolveLyricModelUrl(file.url, checkNotNull(hfEndpoint))
                    downloadScoreModelArchive(client, target, url, file.bytes, file.sha256, onFileProgress)
                } else {
                    val source = context.contentResolver.openInputStream(documents.getValue(file.name).uri)
                        ?: throw IOException("Unable to open model file: ${file.name}")
                    source.use { input ->
                        target.outputStream().buffered().use { output ->
                            copyVerifiedScoreModel(input, output, file.bytes, file.sha256,
                                checkCancellation = { coroutine.ensureActive() }, onProgress = onFileProgress)
                        }
                    }
                }
                done += file.bytes
            }
            coroutine.ensureActive()
            directory.deleteRecursively()
            Files.move(staging.toPath(), directory.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            staging.deleteRecursively()
        }
    }

    private data class ModelFile(val name: String, val url: String, val bytes: Long, val sha256: String)

    private companion object {
        const val SENSEVOICE = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07"
        val files = listOf(
            ModelFile("model.int8.onnx", "$SENSEVOICE/model.int8.onnx", 239_233_841,
                "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"),
            ModelFile("tokens.txt", "$SENSEVOICE/tokens.txt", 315_894,
                "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"),
            ModelFile("silero_vad.onnx",
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx", 643_854,
                "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"),
        )
    }
}
