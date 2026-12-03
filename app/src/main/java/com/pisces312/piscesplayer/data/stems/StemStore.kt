package com.pisces312.piscesplayer.data.stems

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.json.JSONObject

internal const val STEM_SAMPLE_RATE = 44_100
internal const val STEM_MODEL_VERSION = "sherpa-spleeter-2stems-fp16"

internal data class StemSource(val uri: String, val fileName: String, val size: Long, val modified: Long) {
    val key: String = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray()).stemHex()
}

internal data class StemOutput(val directory: File, val vocals: File, val accompaniment: File)

internal data class StemResult(val vocals: File, val accompaniment: File, val frames: Long)

internal class StemStore(private val root: File) {
    fun createOutput(source: StemSource): StemOutput {
        val parent = File(root, source.key)
        check(parent.isDirectory || parent.mkdirs()) { "Cannot create song stem directory" }
        val directory = Files.createTempDirectory(parent.toPath(), "result-").toFile()
        val prefix = source.fileName.replace(Regex("""[\p{Cntrl}/\\:*?"<>|]"""), "_")
            .take(50).trim('.', ' ').ifBlank { "audio" }
        return StemOutput(directory, File(directory, "$prefix.vocals.wav"), File(directory, "$prefix.accompaniment.wav"))
    }

    fun find(source: StemSource): StemResult? = runCatching {
        val parent = File(root, source.key)
        val manifest = JSONObject(File(parent, "manifest.json").readText())
        if (manifest.getString("uri") != source.uri || manifest.getLong("size") != source.size ||
            manifest.getLong("modified") != source.modified ||
            manifest.getString("model") != STEM_MODEL_VERSION ||
            manifest.getInt("sampleRate") != STEM_SAMPLE_RATE
        ) return null
        val generation = manifest.getString("generation")
        if (!generation.matches(Regex("result-[0-9]+"))) return null
        val directory = File(parent, generation)
        val vocals = manifest.getString("vocals")
        val accompaniment = manifest.getString("accompaniment")
        if (File(vocals).name != vocals || !vocals.endsWith(".vocals.wav") ||
            File(accompaniment).name != accompaniment || !accompaniment.endsWith(".accompaniment.wav")
        ) return null
        val result = StemResult(File(directory, vocals), File(directory, accompaniment), manifest.getLong("frames"))
        result.takeIf(::isComplete)
    }.getOrNull()

    fun publish(source: StemSource, output: StemOutput, frames: Long): StemResult {
        val result = StemResult(output.vocals, output.accompaniment, frames)
        check(isComplete(result)) { "Incomplete stem WAV files" }
        val parent = File(root, source.key)
        val manifest = JSONObject()
            .put("uri", source.uri)
            .put("size", source.size)
            .put("modified", source.modified)
            .put("model", STEM_MODEL_VERSION)
            .put("sampleRate", STEM_SAMPLE_RATE)
            .put("originMs", 0)
            .put("frames", frames)
            .put("generation", output.directory.name)
            .put("vocals", output.vocals.name)
            .put("accompaniment", output.accompaniment.name)
        val staging = File.createTempFile("manifest-", ".json", parent)
        try {
            staging.writeText(manifest.toString())
            Files.move(staging.toPath(), File(parent, "manifest.json").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            staging.delete()
        }
        return result
    }

    fun remove(source: StemSource): Boolean = File(root, source.key).deleteRecursively()

    fun prune(source: StemSource, playingDirectory: File?) {
        val parent = File(root, source.key)
        val published = runCatching { JSONObject(File(parent, "manifest.json").readText()).getString("generation") }
            .getOrNull()
        parent.listFiles()?.forEach { file ->
            if (file == playingDirectory || file.name == published) return@forEach
            if (file.name.startsWith("result-") || file.name.startsWith("manifest-")) file.deleteRecursively()
        }
    }

    private fun isComplete(result: StemResult): Boolean {
        if (result.frames !in 1..1_073_741_814) return false
        val expectedBytes = 44L + result.frames * 4
        return result.vocals.length() == expectedBytes && result.accompaniment.length() == expectedBytes
    }
}

internal fun ByteArray.stemHex(): String = joinToString("") { "%02x".format(it) }
