package com.pisces312.piscesplayer.data.score

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.pisces312.piscesplayer.data.game.gameModelNames
import com.pisces312.piscesplayer.data.stems.stemHex
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient

internal const val GAME_MODEL_ID = "game-1.0.3-small"

internal class MelodyModelMissing : IOException("GAME model is not installed")

internal class MelodyModels(private val context: Context) {
    val directory = File(context.noBackupFilesDir, "models/$GAME_MODEL_ID")

    private data class Weight(val bytes: Long, val digest: String)
    private val weights = mapOf(
        "encoder" to Weight(10_805_372, "a6868a702d9c88ccc06b19e54f49d88b7f8cba4a68517f20806bd81ef6f94e06"),
        "dur2bd" to Weight(2_632, "49d10d1ea186e43c51fd2c51cedb01a3852d363f1c7056ae77df50f7e8dd0996"),
        "segmenter" to Weight(20_906_659, "7724db4ba59a388fff5aba2f08f0ac025d4ca59caef80e7f474053a1455c88e5"),
        "bd2dur" to Weight(4_569, "6672d56b00f27a20e9bfaa92801c15e394bb520e49031d3ed2515b0a6cf27402"),
        "estimator" to Weight(19_335_163, "a84738b2504472a1f22773cc6b0eccad1353a8f36229ad490b8fea85388bb5e1"),
    )

    fun isInstalled(): Boolean = gameModelNames.all { name -> File(directory, "$name.onnx").length() == weights.getValue(name).bytes }

    fun install(tree: Uri, checkCancellation: () -> Unit, onProgress: (Float) -> Unit) {
        val picked = DocumentFile.fromTreeUri(context, tree)?.listFiles()?.associateBy { it.name }
            ?: throw IOException("Unable to read GAME model folder")
        installWeights({ filename ->
            picked[filename]?.let { context.contentResolver.openInputStream(it.uri) }
        }, checkCancellation, onProgress)
    }

    suspend fun download(client: OkHttpClient, onDownload: (Float) -> Unit, onInstall: (Float) -> Unit) {
        val archive = File(context.cacheDir, "$GAME_MODEL_ID.zip.part")
        Files.deleteIfExists(archive.toPath())
        if (isInstalled()) return
        val parent = modelParent()
        if (parent.usableSpace < GAME_MODEL_ZIP_BYTES + weights.values.sumOf { it.bytes }) {
            throw IOException("Not enough space for the GAME model")
        }
        try {
            val job = currentCoroutineContext()
            downloadGameModelArchive(client, archive, onDownload)
            job.ensureActive()
            onInstall(0f)
            ZipFile(archive).use { zip ->
                installWeights({ filename ->
                    zip.getEntry("GAME-1.0.3-small-onnx/$filename")?.let(zip::getInputStream)
                }, { job.ensureActive() }, onInstall)
            }
        } finally {
            archive.delete()
        }
    }

    private fun modelParent(): File = requireNotNull(directory.parentFile).also { parent ->
        check(parent.isDirectory || parent.mkdirs() || parent.isDirectory)
    }

    private fun installWeights(
        openModel: (String) -> InputStream?,
        checkCancellation: () -> Unit,
        onProgress: (Float) -> Unit,
    ) {
        val parent = modelParent()
        val staging = Files.createTempDirectory(parent.toPath(), "game-install-").toFile()
        try {
            val total = weights.values.sumOf { it.bytes }
            var copied = 0L
            for (name in gameModelNames) {
                checkCancellation()
                val weight = weights.getValue(name)
                val filename = "$name.onnx"
                val digest = MessageDigest.getInstance("SHA-256")
                val input = openModel(filename) ?: throw IOException("Unable to open $filename")
                input.use {
                    File(staging, filename).outputStream().buffered().use { output ->
                        val buffer = ByteArray(65_536)
                        var size = 0L
                        while (true) {
                            checkCancellation()
                            val count = input.read(buffer)
                            if (count == -1) break
                            size += count
                            if (size > weight.bytes) throw IOException("Unexpected model size: $filename")
                            output.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            copied += count
                            onProgress(copied.toFloat() / total)
                        }
                        if (size != weight.bytes || digest.digest().stemHex() != weight.digest) {
                            throw IOException("Expected the official GAME 1.0.3 small model: $filename")
                        }
                    }
                }
            }
            checkCancellation()
            if (!directory.exists()) {
                Files.move(staging.toPath(), directory.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } else {
                // All inputs are verified, and the repository holds its lock while replacing weights.
                for (name in gameModelNames) {
                    Files.move(
                        File(staging, "$name.onnx").toPath(), File(directory, "$name.onnx").toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            }
        } finally {
            staging.deleteRecursively()
        }
    }
}
