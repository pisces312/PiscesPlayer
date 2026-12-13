package com.pisces312.piscesplayer.data.stems

import com.pisces312.piscesplayer.data.audio.STEM_MP3_KBPS
import com.pisces312.piscesplayer.data.audio.audioFileSha256
import com.pisces312.piscesplayer.data.audio.encodePcmMp3
import com.pisces312.piscesplayer.data.audio.readStoredMp3
import io.github.pisces312.inference.stems.PCM_FRAME_BYTES
import io.github.pisces312.inference.stems.STEM_SAMPLE_RATE
import io.github.pisces312.inference.stems.wavHeader
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject


internal const val SPLEETER_MODEL_ID = "sherpa-spleeter-2stems-fp16"
internal val spleeterWeightsSha256 = listOf(
    "24cef84aedcd1fe87c0b743ef3370ad34dc1fabf6c9014d6128a75a538c7b668",
    "d14cea55793cc531a5875f5f4da08207d1c5ab9292e8e0099a104eecb014fcc0",
)
internal val stemWriteLock = Any()
private val inUse = mutableMapOf<File, Int>()

internal fun retainStemFiles(vararg files: File): AutoCloseable = synchronized(stemWriteLock) {
    check(files.all(File::isFile)) { "Stem files changed" }
    val directories = files.mapNotNull(File::getParentFile).distinct()
    directories.forEach { inUse[it] = (inUse[it] ?: 0) + 1 }
    AutoCloseable {
        synchronized(stemWriteLock) {
            directories.forEach { directory ->
                val remaining = checkNotNull(inUse[directory]) - 1
                if (remaining == 0) inUse.remove(directory) else inUse[directory] = remaining
            }
        }
    }
}

private const val SPLEETER_PIPELINE_VERSION = 1
private const val MANIFEST = "manifest.json"
private const val LEGACY_MANIFEST = "manifest-high.json"
private const val GENERATION_PREFIX = "result-"
private const val LEGACY_GENERATION_PREFIX = "result-high-"

internal data class StemSource(val uri: String, val fileName: String, val size: Long, val modified: Long) {
    val key: String = stemKey(uri)
}

private fun stemKey(uri: String): String = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray()).stemHex()

internal data class StemOutput(val directory: File, val vocals: File, val accompaniment: File)

internal data class StemResult(val vocals: File, val accompaniment: File, val frames: Long)

internal data class CompressedStems(val output: StemOutput, val originalHashes: Map<String, String>)

internal fun setCompressedStemNames(manifest: JSONObject, compressed: CompressedStems) {
    manifest.put("audioFormat", "mp3").put("vocals", compressed.output.vocals.name)
        .put("accompaniment", compressed.output.accompaniment.name)
        .put("originalWavSha256", JSONObject(compressed.originalHashes))
}

internal fun compressStemPair(source: StemResult, destination: File, check: () -> Unit): CompressedStems {
    val tracks = mapOf("vocals" to source.vocals, "accompaniment" to source.accompaniment)
    val targets = tracks.mapValues { (_, file) -> File(destination, file.nameWithoutExtension + ".mp3") }
    val hashes = tracks.mapValues { (name, file) ->
        require(file.length() == 44 + source.frames * PCM_FRAME_BYTES)
        val header = ByteArray(44)
        DataInputStream(file.inputStream()).use { it.readFully(header) }
        require(header.contentEquals(wavHeader(source.frames)))
        audioFileSha256(file, check).also {
            encodePcmMp3(file, targets.getValue(name), 44, 2, source.frames, STEM_MP3_KBPS, check)
        }
    }
    return CompressedStems(StemOutput(destination, targets.getValue("vocals"), targets.getValue("accompaniment")), hashes)
}

internal class StemStore(private val root: File) {
    fun createOutput(source: StemSource): StemOutput {
        val parent = File(root, source.key)
        check(parent.isDirectory || parent.mkdirs()) { "Cannot create song stem directory" }
        val directory = Files.createTempDirectory(parent.toPath(), GENERATION_PREFIX).toFile()
        val prefix = source.fileName.replace(Regex("""[\p{Cntrl}/\\:*?"<>|]"""), "_")
            .take(50).trim('.', ' ').ifBlank { "audio" }
        return StemOutput(directory, File(directory, "$prefix.vocals.wav"), File(directory, "$prefix.accompaniment.wav"))
    }

    fun find(source: StemSource): StemResult? = runCatching {
        val parent = File(root, source.key)
        val manifest = JSONObject(File(parent, MANIFEST).readText())
        if (manifest.getString("uri") != source.uri || manifest.getLong("size") != source.size ||
            manifest.getLong("modified") != source.modified ||
            manifest.getString("model") != SPLEETER_MODEL_ID ||
            manifest.getInt("sampleRate") != STEM_SAMPLE_RATE
        ) return null
        if (!matchesProfile(manifest)) return null
        val generation = manifest.getString("generation")
        if (!matchesGeneration(generation)) return null
        val directory = File(parent, generation)
        val vocals = manifest.getString("vocals")
        val accompaniment = manifest.getString("accompaniment")
        val extension = manifest.optString("audioFormat", "wav")
        if (extension !in setOf("wav", "mp3") || File(vocals).name != vocals || !vocals.endsWith(".vocals.$extension") ||
            File(accompaniment).name != accompaniment || !accompaniment.endsWith(".accompaniment.$extension")) return null
        val result = StemResult(File(directory, vocals), File(directory, accompaniment), manifest.getLong("frames"))
        result.takeIf(::isComplete)
    }.getOrNull()

    fun publish(
        source: StemSource,
        output: StemOutput,
        frames: Long,
        originalHashes: Map<String, String> = emptyMap(),
    ): StemResult = synchronized(stemWriteLock) {
        val result = StemResult(output.vocals, output.accompaniment, frames)
        check(isComplete(result)) { "Incomplete stem audio files" }
        check(matchesGeneration(output.directory.name)) { "Unexpected stem output directory" }
        val parent = File(root, source.key)
        val manifest = JSONObject()
            .put("uri", source.uri)
            .put("size", source.size)
            .put("modified", source.modified)
            .put("profile", "FAST")
            .put("model", SPLEETER_MODEL_ID)
            .put("weightsSha256", JSONArray(spleeterWeightsSha256))
            .put("pipelineVersion", SPLEETER_PIPELINE_VERSION)
            .put("sampleRate", STEM_SAMPLE_RATE)
            .put("originMs", 0)
            .put("frames", frames)
            .put("generation", output.directory.name)
            .put("vocals", output.vocals.name)
            .put("accompaniment", output.accompaniment.name)
        if (output.vocals.extension == "mp3") setCompressedStemNames(manifest, CompressedStems(output, originalHashes))
        writeManifest(File(parent, MANIFEST), manifest)
        result
    }

    fun savedWaveManifests(): List<File> = root.listFiles(File::isDirectory).orEmpty().flatMap { directory ->
        listOf(MANIFEST, LEGACY_MANIFEST).map { File(directory, it) }.filter { file ->
            file.isFile && runCatching { JSONObject(file.readText()).optString("audioFormat", "wav") == "wav" }
                .getOrDefault(false)
        }
    }

    fun compressSaved(manifestFile: File, playing: () -> File?, check: () -> Unit): Boolean {
        val parent = requireNotNull(manifestFile.parentFile)
        val before = manifestFile.readText()
        val manifest = JSONObject(before)
        val source = StemSource(manifest.getString("uri"), "", manifest.getLong("size"), manifest.getLong("modified"))
        require(source.key == parent.name)
        val prefix = if (manifestFile.name == MANIFEST) GENERATION_PREFIX else LEGACY_GENERATION_PREFIX
        val generation = manifest.getString("generation")
        require(matchesGeneration(generation, prefix))
        require(manifest.optString("audioFormat", "wav") == "wav" && manifest.getInt("sampleRate") == STEM_SAMPLE_RATE)
        val directory = File(parent, generation)
        val vocals = manifest.getString("vocals")
        val backing = manifest.getString("accompaniment")
        require(File(vocals).name == vocals && vocals.endsWith(".vocals.wav"))
        require(File(backing).name == backing && backing.endsWith(".accompaniment.wav"))
        val audio = StemResult(File(directory, vocals), File(directory, backing), manifest.getLong("frames"))
        require(isComplete(audio))
        fun busy() = directory in inUse || directory == playing()
        if (synchronized(stemWriteLock) { busy() }) return false
        val staging = Files.createTempDirectory(parent.toPath(), ".compress-").toFile()
        try {
            val packed = compressStemPair(audio, staging, check)
            return synchronized(stemWriteLock) {
                check()
                if (busy() || !manifestFile.isFile || manifestFile.readText() != before) return@synchronized false
                val moved = mutableListOf<File>()
                try {
                    for (file in listOf(packed.output.vocals, packed.output.accompaniment)) {
                        val destination = File(directory, file.name)
                        Files.move(file.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
                        moved += destination
                    }
                    setCompressedStemNames(manifest, packed)
                    writeManifest(manifestFile, manifest)
                } catch (error: Exception) {
                    moved.forEach(File::delete)
                    throw error
                }
                audio.vocals.delete()
                audio.accompaniment.delete()
                true
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun writeManifest(target: File, manifest: JSONObject) {
        val staging = File.createTempFile("manifest-", ".json", target.parentFile)
        try {
            staging.writeText(manifest.toString())
            Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            staging.delete()
        }
    }

    fun remove(uri: String): Boolean = synchronized(stemWriteLock) {
        File(root, stemKey(uri)).deleteRecursively()
    }

    fun hasSavedTracks(uri: String): Boolean {
        val parent = File(root, stemKey(uri))
        return hasSavedTracks(parent, uri, MANIFEST, GENERATION_PREFIX) ||
            hasSavedTracks(parent, uri, LEGACY_MANIFEST, LEGACY_GENERATION_PREFIX)
    }

    private fun hasSavedTracks(parent: File, uri: String, manifestName: String, generationPrefix: String): Boolean =
        runCatching {
            val manifestFile = File(parent, manifestName)
            if (!manifestFile.isFile) return false
            val manifest = JSONObject(manifestFile.readText())
            if (manifest.getString("uri") != uri) return false
            val generation = manifest.getString("generation")
            if (!matchesGeneration(generation, generationPrefix)) return false
            val directory = File(parent, generation)
            listOf("vocals", "accompaniment").any { track ->
                val name = manifest.optString(track)
                val file = File(directory, name)
                val extension = manifest.optString("audioFormat", "wav")
                extension in setOf("wav", "mp3") && file.name == name && name.endsWith(".$track.$extension") &&
                    file.isFile && file.length() > 44L
            }
        }.getOrDefault(false)

    fun prune(source: StemSource, playingDirectory: File?): Unit = synchronized(stemWriteLock) {
        val parent = File(root, source.key)
        val files = parent.listFiles() ?: return
        val currentGeneration = runCatching { JSONObject(File(parent, MANIFEST).readText()).getString("generation") }
            .getOrNull()
        files.forEach { file ->
            if (file == playingDirectory || file in inUse || file.name == currentGeneration || file.name == LEGACY_MANIFEST) return@forEach
            if (matchesGeneration(file.name) || file.name.startsWith("manifest-")) file.deleteRecursively()
        }
    }

    private fun matchesGeneration(name: String, prefix: String = GENERATION_PREFIX): Boolean {
        val suffix = name.removePrefix(prefix)
        return suffix.length < name.length && suffix.isNotEmpty() && suffix.all { it in '0'..'9' }
    }

    private fun matchesProfile(manifest: JSONObject): Boolean {
        if (SPLEETER_PIPELINE_VERSION == 1 &&
            !manifest.has("profile") && !manifest.has("weightsSha256") && !manifest.has("pipelineVersion")
        ) return true
        if (manifest.getString("profile") != "FAST" ||
            manifest.getInt("pipelineVersion") != SPLEETER_PIPELINE_VERSION
        ) return false
        val weights = manifest.getJSONArray("weightsSha256")
        return weights.length() == spleeterWeightsSha256.size &&
            spleeterWeightsSha256.indices.all { weights.getString(it) == spleeterWeightsSha256[it] }
    }

    private fun isComplete(result: StemResult): Boolean {
        if (result.frames !in 1..1_073_741_814) return false
        if (result.vocals.extension == "mp3" && result.accompaniment.extension == "mp3") {
            return listOf(result.vocals, result.accompaniment).all { file ->
                runCatching { readStoredMp3(file).let { it.channels == 2 && it.frames == result.frames } }
                    .getOrDefault(false)
            }
        }
        val expectedBytes = 44L + result.frames * 4
        return result.vocals.length() == expectedBytes && result.accompaniment.length() == expectedBytes
    }
}

internal fun ByteArray.stemHex(): String = joinToString("") { "%02x".format(it) }
