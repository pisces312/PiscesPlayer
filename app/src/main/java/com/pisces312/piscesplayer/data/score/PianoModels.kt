package com.pisces312.piscesplayer.data.score

import java.io.File
import java.io.InputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient

internal const val PIANO_MODEL = "transkun-2.0.1-16s-76479c28-ce8b71ca"
internal const val PIANO_ZIP_URL =
    "https://github.com/pisces312/PiscesPlayer/releases/download/model-transkun-2.0.1-16s/transkun-2.0.1-16s.zip"
private const val PIANO_ZIP_BYTES = 50_808_313L
private const val PIANO_ZIP_SHA256 = "51c67ea0ade9f2d094b67dc7d30737a3be3839f04414dfa0a71ce429de4257a5"

private data class ModelFile(val size: Long, val sha256: String)
private val weights = mapOf(
    "attributes.onnx" to ModelFile(3423803L, "42096d491302c736b3dea393478ad62ab350bfe27bbb0047a415fd213c7a4bee"),
    "encoder.onnx" to ModelFile(50859939L, "76479c28d6b7c4b01be6a3d452275177b212932cd50c38e3b5dfb9b889eac58b"),
    "LICENSE" to ModelFile(1066L, "7662b6b4acfb7090612b946c1f427d8c7b591cda7d7a16139aed4eb66d20b066"),
    "mel.f32" to ModelFile(1876884L, "449f2a5269cde41f6705cfde7157240ce7c8930f20b50909d57e633395bbf0f4"),
    "projection.onnx" to ModelFile(4348458L, "ce8b71ca77df51d4f0cb5dda0b4381474d6d6d684ac2432af9382e93fbaa7938"),
    "windows.f32" to ModelFile(98304L, "780ed3adf1fa181885fe45d537488aea82295b57ab7f5c55e66ba1caff7f37f8"),
)

internal class PianoModels(private val root: File) {
    val folder = File(root, PIANO_MODEL)

    fun hasWeights(): Boolean = weights.all { (name, weight) -> File(folder, name).length() == weight.size }

    suspend fun download(
        client: OkHttpClient,
        scratch: File,
        onDownload: (Float) -> Unit,
        onInstall: (Float) -> Unit,
    ) {
        val job = currentCoroutineContext()
        val check = { job.ensureActive() }
        if (verified(check)) return
        root.mkdirs()
        val total = weights.values.sumOf { it.size }
        if (root.usableSpace < PIANO_ZIP_BYTES + total) {
            throw IOException("Not enough space for the piano model")
        }
        val archive = File.createTempFile("piano-model-", ".zip.part", scratch)
        try {
            downloadScoreModelArchive(client, archive, PIANO_ZIP_URL, PIANO_ZIP_BYTES, PIANO_ZIP_SHA256, onDownload)
            check()
            onInstall(0f)
            archive.inputStream().use { install(it, check, onInstall) }
        } finally {
            archive.delete()
        }
    }

    fun verified(check: () -> Unit): Boolean {
        val sink = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }
        return try {
            weights.all { (name, weight) ->
                val file = File(folder, name)
                if (!file.isFile || file.length() != weight.size) return false
                file.inputStream().use {
                    copyVerifiedScoreModel(it, sink, weight.size, weight.sha256, check) {}
                }
                true
            }
        } catch (_: java.io.IOException) {
            false
        }
    }

    fun install(input: InputStream, check: () -> Unit, progress: (Float) -> Unit) {
        root.mkdirs()
        val staging = Files.createTempDirectory(root.toPath(), "piano-").toFile()
        val remaining = weights.toMutableMap()
        val total = weights.values.sumOf { it.size }
        var done = 0L
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    check()
                    val entry = zip.nextEntry ?: break
                    val weight = requireNotNull(remaining.remove(entry.name))
                    File(staging, entry.name).outputStream().buffered().use { out ->
                        copyVerifiedScoreModel(zip, out, weight.size, weight.sha256, check) {
                            progress((done + it * weight.size) / total)
                        }
                    }
                    done += weight.size
                }
            }
            require(remaining.isEmpty())
            check()
            if (folder.exists()) {
                if (verified(check)) return
                folder.deleteRecursively()
            }
            Files.move(staging.toPath(), folder.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            staging.deleteRecursively()
        }
    }
}
