package com.pisces312.piscesplayer.data.stems

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal const val STEM_SAMPLE_RATE = 44_100

internal enum class StemQuality(val modelId: String, val weightsSha256: List<String>, val pipelineVersion: Int) {
    FAST(
        "sherpa-spleeter-2stems-fp16",
        listOf(
            "24cef84aedcd1fe87c0b743ef3370ad34dc1fabf6c9014d6128a75a538c7b668",
            "d14cea55793cc531a5875f5f4da08207d1c5ab9292e8e0099a104eecb014fcc0",
        ),
        1,
    ),
    HIGH(
        "mel-band-roformer-kj-60cb6b4",
        listOf("64a4f3bee48fbe7d971b23875adc924ed004c3533f49672592641dddc0f6f561"),
        1,
    );

    val generationPrefix: String get() = if (this == HIGH) "result-high-" else "result-"
}

internal data class StemSource(val uri: String, val fileName: String, val size: Long, val modified: Long) {
    val key: String = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray()).stemHex()
}

internal data class StemOutput(val directory: File, val vocals: File, val accompaniment: File)

internal data class StemResult(val vocals: File, val accompaniment: File, val frames: Long)

internal class StemStore(private val root: File) {
    fun createOutput(source: StemSource, quality: StemQuality = StemQuality.FAST): StemOutput {
        val parent = File(root, source.key)
        check(parent.isDirectory || parent.mkdirs()) { "Cannot create song stem directory" }
        val directory = Files.createTempDirectory(parent.toPath(), quality.generationPrefix).toFile()
        val prefix = source.fileName.replace(Regex("""[\p{Cntrl}/\\:*?"<>|]"""), "_")
            .take(50).trim('.', ' ').ifBlank { "audio" }
        return StemOutput(directory, File(directory, "$prefix.vocals.wav"), File(directory, "$prefix.accompaniment.wav"))
    }

    fun find(source: StemSource, quality: StemQuality = StemQuality.FAST): StemResult? = runCatching {
        val parent = File(root, source.key)
        val manifest = JSONObject(File(parent, quality.manifestName).readText())
        if (manifest.getString("uri") != source.uri || manifest.getLong("size") != source.size ||
            manifest.getLong("modified") != source.modified ||
            manifest.getString("model") != quality.modelId ||
            manifest.getInt("sampleRate") != STEM_SAMPLE_RATE
        ) return null
        if (!matchesProfile(manifest, quality)) return null
        val generation = manifest.getString("generation")
        if (!quality.matchesGeneration(generation)) return null
        val directory = File(parent, generation)
        val vocals = manifest.getString("vocals")
        val accompaniment = manifest.getString("accompaniment")
        if (File(vocals).name != vocals || !vocals.endsWith(".vocals.wav") ||
            File(accompaniment).name != accompaniment || !accompaniment.endsWith(".accompaniment.wav")
        ) return null
        val result = StemResult(File(directory, vocals), File(directory, accompaniment), manifest.getLong("frames"))
        result.takeIf(::isComplete)
    }.getOrNull()

    fun publish(
        source: StemSource,
        output: StemOutput,
        frames: Long,
        quality: StemQuality = StemQuality.FAST,
    ): StemResult {
        val result = StemResult(output.vocals, output.accompaniment, frames)
        check(isComplete(result)) { "Incomplete stem WAV files" }
        check(quality.matchesGeneration(output.directory.name)) { "Stem output belongs to a different quality" }
        val parent = File(root, source.key)
        val manifest = JSONObject()
            .put("uri", source.uri)
            .put("size", source.size)
            .put("modified", source.modified)
            .put("profile", quality.name)
            .put("model", quality.modelId)
            .put("weightsSha256", JSONArray(quality.weightsSha256))
            .put("pipelineVersion", quality.pipelineVersion)
            .put("sampleRate", STEM_SAMPLE_RATE)
            .put("originMs", 0)
            .put("frames", frames)
            .put("generation", output.directory.name)
            .put("vocals", output.vocals.name)
            .put("accompaniment", output.accompaniment.name)
        val staging = File.createTempFile("manifest-", ".json", parent)
        try {
            staging.writeText(manifest.toString())
            Files.move(staging.toPath(), File(parent, quality.manifestName).toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            staging.delete()
        }
        return result
    }

    fun remove(source: StemSource): Boolean = File(root, source.key).deleteRecursively()

    fun prune(source: StemSource, playingDirectory: File?) {
        val parent = File(root, source.key)
        val files = parent.listFiles() ?: return
        val keep = buildSet {
            for (quality in StemQuality.entries) {
                add(quality.manifestName)
                runCatching { JSONObject(File(parent, quality.manifestName).readText()).getString("generation") }
                    .getOrNull()?.let(::add)
            }
        }
        files.forEach { file ->
            if (file == playingDirectory || file.name in keep) return@forEach
            if (file.name.startsWith("result-") || file.name.startsWith("manifest-")) file.deleteRecursively()
        }
    }

    private val StemQuality.manifestName: String
        get() = if (this == StemQuality.HIGH) "manifest-high.json" else "manifest.json"

    private fun StemQuality.matchesGeneration(name: String): Boolean {
        val suffix = name.removePrefix(generationPrefix)
        return suffix.length < name.length && suffix.isNotEmpty() && suffix.all { it in '0'..'9' }
    }

    private fun matchesProfile(manifest: JSONObject, quality: StemQuality): Boolean {
        if (quality == StemQuality.FAST && quality.pipelineVersion == 1 &&
            !manifest.has("profile") && !manifest.has("weightsSha256") && !manifest.has("pipelineVersion")
        ) return true
        if (manifest.getString("profile") != quality.name ||
            manifest.getInt("pipelineVersion") != quality.pipelineVersion
        ) return false
        val weights = manifest.getJSONArray("weightsSha256")
        return weights.length() == quality.weightsSha256.size &&
            quality.weightsSha256.indices.all { weights.getString(it) == quality.weightsSha256[it] }
    }

    private fun isComplete(result: StemResult): Boolean {
        if (result.frames !in 1..1_073_741_814) return false
        val expectedBytes = 44L + result.frames * 4
        return result.vocals.length() == expectedBytes && result.accompaniment.length() == expectedBytes
    }
}

internal fun ByteArray.stemHex(): String = joinToString("") { "%02x".format(it) }
