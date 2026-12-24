package com.pisces312.piscesplayer.data.rhythm

import android.content.Context
import io.github.pisces312.rhythm.RhythmAnalysisParams
import io.github.pisces312.rhythm.RhythmBeatGrid
import io.github.pisces312.rhythm.RhythmTimingPoint
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import timber.log.Timber

internal data class RhythmBeatGridKey(
    val pcmDigest: String,
    val sampleRate: Int,
    val channels: Int,
    val reduction: Int,
    val params: RhythmAnalysisParams,
) {
    val fileName: String get() {
        val identity = "$pcmDigest/$sampleRate/$channels/$reduction/${params.bpmOverride}/${params.extraOffsetMs}"
        return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).toHexString() + ".json"
    }
}

internal class RhythmBeatGridCache(private val directory: File) {
    constructor(context: Context) : this(File(context.cacheDir, "rhythm-beat-grid-v2"))

    suspend fun <T> reuse(
        key: RhythmBeatGridKey,
        onAnalyze: suspend (RhythmBeatGrid?) -> T,
        beatGrid: (T) -> RhythmBeatGrid,
        saveOnMiss: Boolean = true,
    ): T {
        val name = key.fileName
        val mutex = locks[name[0].digitToInt(16)]
        return mutex.withLock {
            val file = File(directory, name)
            val cached = withContext(Dispatchers.IO) { read(file) }
            val result = onAnalyze(cached)
            if (cached == null && saveOnMiss) withContext(Dispatchers.IO) {
                ensureActive()
                try {
                    write(file, beatGrid(result))
                } catch (error: IOException) {
                    Timber.w(error, "Could not save the beat grid cache")
                } catch (error: JSONException) {
                    Timber.w(error, "Could not encode the beat grid cache")
                }
            }
            result
        }
    }

    private fun read(file: File): RhythmBeatGrid? = runCatching {
        val data = JSONObject(file.readText())
        val usedBpm = data.getDouble("usedBpm")
        val detectedBpm = data.getString("detectedBpm").toDouble()
        val octaveCorrection = data.getDouble("octaveCorrection")
        require(usedBpm.isFinite() && usedBpm > 0 && octaveCorrection.isFinite() && octaveCorrection > 0)
        RhythmBeatGrid(
            readTiming(data.getJSONArray("timing")),
            readTiming(data.getJSONArray("classicTiming")),
            detectedBpm, usedBpm, octaveCorrection,
        )
    }.getOrNull()

    private fun write(file: File, grid: RhythmBeatGrid) {
        Files.createDirectories(directory.toPath())
        val data = JSONObject()
            .put("timing", encodeTiming(grid.timing))
            .put("classicTiming", encodeTiming(grid.classicTiming))
            .put("detectedBpm", grid.detectedBpm.toString())
            .put("usedBpm", grid.usedBpm)
            .put("octaveCorrection", grid.octaveCorrection)
        val staging = Files.createTempFile(directory.toPath(), "beat-grid-", ".tmp")
        try {
            staging.toFile().writeText(data.toString())
            Files.move(staging, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(staging)
        }
    }

    private fun readTiming(data: JSONArray): List<RhythmTimingPoint> =
        List(data.length()) { index ->
            val point = data.getJSONArray(index)
            val beatMs = point.getDouble(1)
            require(beatMs.isFinite() && beatMs > 0)
            RhythmTimingPoint(point.getInt(0), beatMs)
        }.also { timing ->
            require(timing.isNotEmpty() && timing.zipWithNext().all { (a, b) -> a.timeMs < b.timeMs })
        }

    private fun encodeTiming(timing: List<RhythmTimingPoint>): JSONArray =
        JSONArray(timing.map { listOf(it.timeMs, it.beatMs) })

    private companion object {
        val locks = Array(16) { Mutex() }
    }
}
