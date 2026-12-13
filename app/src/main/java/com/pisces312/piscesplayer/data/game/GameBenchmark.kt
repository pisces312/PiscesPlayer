package com.pisces312.piscesplayer.data.game

import com.pisces312.piscesplayer.inference.inferenceEntryPoint
import com.pisces312.piscesplayer.inference.writeSamples
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import androidx.documentfile.provider.DocumentFile
import io.github.pisces312.inference.game.GAME_SAMPLE_RATE
import io.github.pisces312.inference.game.gameModelNames
import io.github.pisces312.inference.game.readGameWav
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class GameStage { IMPORT, AUDIO, LOAD, INFERENCE }

private val benchmarkLock = Mutex()

internal fun gameBenchmarkReport(context: Context) = File(context.cacheDir, "last-game-benchmark.json")

internal data class GameBenchmarkResult(
    val noteCount: Int,
    val loadMs: Long,
    val inferenceMs: Long,
    val totalMs: Long,
    val peakPssKiB: Long,
)

internal suspend fun runGameBenchmark(
    context: Context,
    modelTree: Uri,
    wav: Uri,
    originMs: Long,
    onProgress: (GameStage, Int, Int) -> Unit,
): GameBenchmarkResult = benchmarkLock.withLock {
    withContext(Dispatchers.IO) {
        val inferenceClient = inferenceEntryPoint(context).inferenceClient()
        inferenceClient.requireEngine()
        val start = SystemClock.elapsedRealtime()
        val baselinePss = Debug.getPss()
        val peakPss = AtomicLong(baselinePss)
        val sampler = launch {
            while (true) {
                peakPss.accumulateAndGet(Debug.getPss(), ::maxOf)
                delay(250)
            }
        }
        val work = Files.createTempDirectory(context.cacheDir.toPath(), "game-benchmark-").toFile()
        val jobContext = currentCoroutineContext()
        val checkCancellation = { jobContext.ensureActive() }
        try {
            onProgress(GameStage.IMPORT, 0, 0)
            val models = requireNotNull(DocumentFile.fromTreeUri(context, modelTree))
                .listFiles().associateBy { it.name }
            val modelHashes = JSONObject()
            for (name in gameModelNames) {
                checkCancellation()
                val filename = "$name.onnx"
                val model = requireNotNull(models[filename]) { "Missing $filename" }
                val digest = MessageDigest.getInstance("SHA-256")
                requireNotNull(context.contentResolver.openInputStream(model.uri)).use { input ->
                    File(work, filename).outputStream().buffered().use { output ->
                        val buffer = ByteArray(65_536)
                        var size = 0L
                        while (true) {
                            checkCancellation()
                            val count = input.read(buffer)
                            if (count == -1) break
                            size += count
                            require(size <= 24 * 1024 * 1024) { "Unexpected model size: $filename" }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                    }
                }
                modelHashes.put(filename, digest.digest().hex())
            }
            onProgress(GameStage.AUDIO, 0, 0)
            val pcm = requireNotNull(context.contentResolver.openInputStream(wav)).use {
                readGameWav(it, checkCancellation)
            }
            val pcmHash = hashGamePcm(pcm, checkCancellation)
            onProgress(GameStage.LOAD, 0, 0)
            val samples = File(work, "input.f32")
            java.io.DataOutputStream(samples.outputStream().buffered()).use { it.writeSamples(pcm) }
            val inference = inferenceClient.game(work, samples, null) { done, total ->
                onProgress(GameStage.INFERENCE, done, total)
            }
            peakPss.accumulateAndGet(Debug.getPss(), ::maxOf)
            val totalMs = SystemClock.elapsedRealtime() - start
            val peak = peakPss.get()
            val json = JSONObject()
                .put("model", "GAME 1.0.3-small ONNX")
                .put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
                .put("android_api", Build.VERSION.SDK_INT)
                .put("supported_abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
                .put("model_sha256", modelHashes)
                .put("pcm_sha256", pcmHash)
                .put("sample_rate", GAME_SAMPLE_RATE)
                .put("sample_count", pcm.size)
                .put("language", "zh")
                .put("steps", 8)
                .put("fixed_sampling", inference.fixedSampling)
                .put("origin_ms", originMs)
                .put("window_count", inference.windowCount)
                .put("session_load_ms", inference.loadMs)
                .put("inference_ms", inference.inferenceMs)
                .put("total_ms", totalMs)
                .put("baseline_pss_kib", baselinePss + inference.engineBaselinePssKiB)
                .put("sampled_peak_pss_kib", peak + inference.enginePeakPssKiB)
                .put("player_baseline_pss_kib", baselinePss)
                .put("player_sampled_peak_pss_kib", peak)
                .put("engine_baseline_pss_kib", inference.engineBaselinePssKiB)
                .put("engine_sampled_peak_pss_kib", inference.enginePeakPssKiB)
                .put("notes", JSONArray(inference.notes.map {
                    JSONObject()
                        .put("start", it.start)
                        .put("end", it.end)
                        .put("pitch", it.pitch)
                        .put("song_start_ms", originMs + (it.start * 1000).roundToLong())
                        .put("song_end_ms", originMs + (it.end * 1000).roundToLong())
                }))
            val report = File(work, "report.json").apply { writeText(json.toString(2)) }
            checkCancellation()
            Files.move(
                report.toPath(), gameBenchmarkReport(context).toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
            GameBenchmarkResult(inference.notes.size, inference.loadMs, inference.inferenceMs, totalMs, peak + inference.enginePeakPssKiB)
        } finally {
            sampler.cancel()
            work.deleteRecursively()
        }
    }
}

private fun hashGamePcm(pcm: FloatArray, checkCancellation: () -> Unit): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteBuffer.allocate(16_384).order(ByteOrder.LITTLE_ENDIAN)
    for (start in pcm.indices step buffer.capacity() / Float.SIZE_BYTES) {
        checkCancellation()
        buffer.clear()
        val end = minOf(pcm.size, start + buffer.capacity() / Float.SIZE_BYTES)
        for (index in start until end) buffer.putFloat(pcm[index])
        digest.update(buffer.array(), 0, buffer.position())
    }
    return digest.digest().hex()
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
