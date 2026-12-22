package com.pisces312.piscesplayer.data.chords

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pisces312.piscesplayer.data.rhythm.RhythmAnalysisPcm
import com.pisces312.piscesplayer.data.rhythm.RhythmBeatGridCache
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.rhythm.RhythmRepository
import com.pisces312.piscesplayer.data.rhythm.analyzeMasterPcm
import io.github.pisces312.inference.pcm.RhythmPcmAudio
import io.github.pisces312.inference.pcm.RhythmPcmFile
import io.github.pisces312.rhythm.RhythmAnalysisParams
import io.github.pisces312.rhythm.RhythmChart
import io.github.pisces312.rhythm.RhythmChartGenerator
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChordRhythmBenchmark {
    private var wakeLock: PowerManager.WakeLock? = null

    @After
    fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    private fun keepCpuAwake(context: Context) {
        wakeLock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PiscesPlayer:analysis-benchmark")
            .apply { acquire(5 * 60_000L) }
    }

    @Test
    fun profileSharedFixture() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val name = arguments.getString("sharedFixture")
        assumeTrue("Supply a sharedFixture in files/analysis-ab", !name.isNullOrBlank())
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        keepCpuAwake(target)
        val source = File(target.filesDir, "analysis-ab/${requireNotNull(name)}")
        check(source.isFile) { "Missing fixture: $source" }
        val uri = Uri.fromFile(source)
        val params = RhythmAnalysisParams()
        val fixture = pcmFixture(source, arguments)
        val firstMode = arguments.getString("sharedFirst")
        val step = arguments.getString("sharedStep")?.toInt()
        require((firstMode == null && step == null) ||
            (firstMode in listOf("chord", "master") && step != null && step in 0..1))
        val inputDigest = fixture?.file?.inputStream()?.use { stream ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest().toHexString()
        }
        val memory = arguments.getString("analysisMemory") == "true"
        val budget = minOf(6_000_000L, Runtime.getRuntime().maxMemory() / (10 * Float.SIZE_BYTES))
        val root = if (step == null) {
            Files.createTempDirectory(target.cacheDir.toPath(), "shared-ab-").toFile()
        } else {
            File(target.cacheDir, "analysis-ab-shared/${source.name}/$firstMode")
        }
        if (step == 0) root.deleteRecursively()
        val observed = mutableMapOf<String, String>()
        try {
            for (first in if (firstMode == null) listOf("chord", "master") else listOf(firstMode)) {
                val orderRoot = File(root, first)
                val context = object : ContextWrapper(target) {
                    override fun getCacheDir() = File(orderRoot, "cache").apply { mkdirs() }
                    override fun getFilesDir() = File(orderRoot, "files").apply { mkdirs() }
                }
                val cache = RhythmBeatGridCache(context)
                val rhythm = RhythmRepository(context)
                fun readGrid() = context.cacheDir.walkTopDown()
                    .filter { it.isFile && it.extension == "json" }.single().readText()
                var evidence = if (step == 1) readGrid() else null
                for ((index, mode) in listOf(first, if (first == "chord") "master" else "chord").withIndex()) {
                    if (step != null && index != step) continue
                    val warm = index == 1
                    val row = JSONObject().put("fixture", name).put("mode", mode).put("first", first)
                        .put("device", Build.MODEL).put("arch", System.getProperty("os.arch"))
                        .put("process64Bit", Process.is64Bit()).put("sourceGridCached", warm)
                        .put("pcmInput", fixture != null)
                    val finish = if (memory) startMemorySampling(row) else null
                    val result = try {
                        stage(row, "total") {
                            if (mode == "chord") {
                                val decodeStart = System.nanoTime()
                                suspend fun analyzeChord(input: RhythmAnalysisPcm): String {
                                    row.put("decodeMs", if (fixture == null) (System.nanoTime() - decodeStart) / 1e6 else 0)
                                    val mix = stage(row, "mono") { readChordPcm(input.pcm, budget) {} }
                                    val beats = stage(row, "beats") { estimateSharedChordBeats(input, mix, cache) {} }
                                    row.put("beatsSha256", hash(beats.toString())).put("beatCount", beats.size)
                                    val timeline = withContext(Dispatchers.Default) {
                                        stage(row, "chords") { ChordAnalyzer.analyze(mix.samples, mix.rate, beats) }
                                    }
                                    row.put("segments", timeline.segments.size)
                                    return encodeChordTimeline(timeline).toString()
                                }
                                if (fixture == null) RhythmPcmDecoder.withAnalysisPcm(context, uri, action = ::analyzeChord)
                                else analyzeChord(RhythmAnalysisPcm(fixture, requireNotNull(inputDigest)))
                            } else {
                                var ranTiming = false
                                val progress: (Float) -> Unit = {
                                    if (it in 0.93f..0.96f) ranTiming = true
                                }
                                val master = if (fixture == null) {
                                    rhythm.generateMaster("analysis-ab", uri, params, onProgress = progress).chart
                                } else {
                                    val analysis = analyzeMasterPcm(
                                        RhythmAnalysisPcm(fixture, requireNotNull(inputDigest)), cache, params, progress,
                                    )
                                    row.put("onsetSha256", hash(analysis.onsetTimesMs.contentToString()))
                                    RhythmChartGenerator.renderMaster(analysis)
                                }
                                row.put("ranTiming", ranTiming).put("onsets", master.notes.size)
                                    .put("trackedAnchors", master.timing.size)
                                    .put("timingSha256", hash(master.timing.toString()))
                                    .put("timingVariantsSha256", hash(master.timingVariants.toString()))
                                if (warm) check(!ranTiming)
                                Json.encodeToString(RhythmChart.serializer(), master)
                            }
                        }
                    } finally {
                        finish?.invoke()
                    }
                    val grid = readGrid()
                    if (warm) check(evidence == grid) else evidence = grid
                    val digest = hash(result)
                    val previous = observed.put(mode, digest)
                    if (previous != null) check(previous == digest) { "$mode changed with generation order" }
                    row.put("sha256", digest).put("sharedGridSha256", hash(grid))
                    report(SHARED_TAG, row)
                }
            }
        } finally {
            if (step == null) root.deleteRecursively()
        }
    }

    @Test
    fun profileFixture() {
        val arguments = InstrumentationRegistry.getArguments()
        val name = arguments.getString("analysisFixture")
        assumeTrue("Supply an analysisFixture in files/analysis-ab", !name.isNullOrBlank())
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        keepCpuAwake(context)
        val source = File(context.filesDir, "analysis-ab/${requireNotNull(name)}")
        check(source.isFile) { "Missing fixture: $source" }
        val mode = arguments.getString("analysisMode") ?: "chord"
        val fixture = pcmFixture(source, arguments)
        val repeatCount = arguments.getString("analysisRepeats")?.toInt() ?: 1
        val memory = arguments.getString("analysisMemory") == "true"
        require(mode in setOf("chord", "master", "beat-profile"))
        repeat(repeatCount) { iteration ->
            val row = JSONObject().put("fixture", name).put("mode", mode).put("iteration", iteration)
                .put("device", Build.MODEL).put("arch", System.getProperty("os.arch"))
                .put("process64Bit", Process.is64Bit()).put("heapBudgetBytes", Runtime.getRuntime().maxMemory())
                .put("pcmInput", fixture != null)
            val finish = if (memory) startMemorySampling(row) else null
            val serialized = try {
                when (mode) {
                    "chord", "beat-profile" -> {
                        val temporary = File.createTempFile("analysis-ab-", ".pcm", context.cacheDir)
                        val audio = try {
                            val pcm = fixture ?: stage(row, "decode") {
                                RhythmPcmDecoder.decodeToFile(context, Uri.fromFile(source), null, temporary) {}
                            }
                            val budget = minOf(6_000_000L, Runtime.getRuntime().maxMemory() / (10 * Float.SIZE_BYTES))
                            stage(row, "mono") { readChordPcm(pcm, budget) {} }
                        } finally {
                            temporary.delete()
                        }
                        row.put("rate", audio.rate).put("durationMs", audio.durationMs)
                        if (mode == "beat-profile") {
                            analyze(row, audio.samples, audio.rate, audio.durationMs.toInt()).timing.toString()
                        } else {
                            val beats = stage(row, "beats") { estimateChordBeats(audio) }
                            row.put("beatCount", beats.size).put("beatsSha256", hash(beats.toString()))
                            val result = stage(row, "chords") { ChordAnalyzer.analyze(audio.samples, audio.rate, beats) }
                            row.put("segments", result.segments.size)
                            encodeChordTimeline(result).toString()
                        }
                    }
                    else -> {
                        val pcm = if (fixture == null) {
                            stage(row, "decode") { RhythmPcmDecoder.decode(context, Uri.fromFile(source)) }
                        } else {
                            stage(row, "pcmRead") {
                                RhythmPcmAudio(fixture.file.readBytes(), fixture.sampleRate, fixture.channels)
                                    .downmixToStereo()
                            }
                        }
                        val duration = pcm.durationMs.roundToInt()
                        val mono = stage(row, "mono") { pcm.toMonoFloat() }
                        val analysis = analyze(row, mono, pcm.sampleRate, duration)
                        val master = stage(row, "render") { RhythmChartGenerator.renderMaster(analysis) }
                        row.put("rate", pcm.sampleRate).put("durationMs", duration)
                            .put("onsets", master.notes.size).put("trackedAnchors", master.timing.size)
                            .put("onsetSha256", hash(analysis.onsetTimesMs.contentToString()))
                        Json.encodeToString(RhythmChart.serializer(), master)
                    }
                }
            } finally {
                finish?.invoke()
            }
            row.put("sha256", hash(serialized))
            report(TAG, row)
        }
    }

    private fun pcmFixture(source: File, arguments: Bundle): RhythmPcmFile? {
        val rate = arguments.getString("analysisPcmRate")?.toInt() ?: return null
        val channels = requireNotNull(arguments.getString("analysisPcmChannels")).toInt()
        val file = File(source.parentFile, "${source.name}.pcm16")
        check(file.isFile) { "Missing PCM fixture: $file" }
        return RhythmPcmFile(file, rate, channels)
    }

    private fun report(tag: String, row: JSONObject) {
        Log.i(tag, row.toString())
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
            putString(tag, row.toString())
        })
    }

    private fun analyze(row: JSONObject, samples: FloatArray, rate: Int, duration: Int) =
        stage(row, "rhythmAnalysis") {
            val started = System.nanoTime()
            val checkpoints = linkedMapOf(
                0.85f to "novelty8", 0.90f to "peaks", 0.93f to "tempo", 0.96f to "novelty64",
            )
            RhythmChartGenerator.analyze(samples, rate, duration, onProgress = { progress ->
                val reached = checkpoints.keys.filter { it <= progress }
                for (threshold in reached) {
                    row.put("${checkpoints.remove(threshold)}AtMs", (System.nanoTime() - started) / 1e6)
                }
            })
        }

    private fun startMemorySampling(row: JSONObject): () -> Unit {
        val start = Debug.getPss()
        val running = AtomicBoolean(true)
        var peak = start
        var samples = 1
        val sampler = thread(name = "analysis-pss") {
            while (running.get()) {
                peak = maxOf(peak, Debug.getPss())
                samples++
                Thread.sleep(20)
            }
        }
        return {
            running.set(false)
            sampler.join()
            row.put("startPssKiB", start).put("peakPssKiB", maxOf(peak, Debug.getPss()))
                .put("pssSamples", samples + 1)
        }
    }

    private inline fun <T> stage(row: JSONObject, name: String, block: () -> T): T {
        val started = System.nanoTime()
        return block().also { row.put("${name}Ms", (System.nanoTime() - started) / 1e6) }
    }

    private fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "ChordRhythmAB"
        const val SHARED_TAG = "SharedBeatGridAB"
    }
}
