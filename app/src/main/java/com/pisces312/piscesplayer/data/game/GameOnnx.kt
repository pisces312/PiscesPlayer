package com.pisces312.piscesplayer.data.game

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.round
import kotlin.system.measureNanoTime

internal val gameModelNames = listOf("encoder", "dur2bd", "segmenter", "bd2dur", "estimator")

internal data class GameInference(
    val notes: List<GameNote>,
    val loadMs: Long,
    val inferenceMs: Long,
    val windowCount: Int,
    val fixedSampling: Boolean,
)

internal fun inferGame(
    directory: File,
    audio: FloatArray,
    checkCancellation: () -> Unit,
    onProgress: (done: Int, total: Int) -> Unit,
): GameInference = inferGame(directory, audio.size, audio::copyOfRange, { _, notes -> notes }, checkCancellation, onProgress)

internal fun inferGame(
    directory: File,
    frames: Int,
    readWindow: (start: Int, end: Int) -> FloatArray,
    filterNotes: (FloatArray, List<GameNote>) -> List<GameNote>,
    checkCancellation: () -> Unit,
    onProgress: (done: Int, total: Int) -> Unit,
): GameInference {
    val environment = OrtEnvironment.getEnvironment()
    val windows = gameWindows(frames)
    val sessions = mutableListOf<OrtSession>()
    val notes = mutableListOf<GameNote>()
    try {
        val loadNs = measureNanoTime {
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(4)
                for (name in gameModelNames) {
                    checkCancellation()
                    sessions += environment.createSession(File(directory, "$name.onnx").absolutePath, options)
                }
            }
        }
        val fixedSampling = "sampling_noise" in sessions[2].inputNames
        onProgress(0, windows.size)
        val inferenceNs = measureNanoTime {
            windows.forEachIndexed { index, window ->
                checkCancellation()
                val wave = readWindow(window.inputStart, window.inputEnd)
                val local = GameWindowInference(environment, sessions, fixedSampling, checkCancellation).run(wave)
                stitchGameNotes(notes, window, filterNotes(wave, local))
                onProgress(index + 1, windows.size)
            }
        }
        return GameInference(notes, loadNs / 1_000_000, inferenceNs / 1_000_000, windows.size, fixedSampling)
    } finally {
        sessions.asReversed().forEach { it.close() }
    }
}

private class GameWindowInference(
    private val environment: OrtEnvironment,
    sessions: List<OrtSession>,
    private val fixedSampling: Boolean,
    private val checkCancellation: () -> Unit,
) {
    private val encoder = sessions[0]
    private val durationToBoundaries = sessions[1]
    private val segmenter = sessions[2]
    private val boundariesToDurations = sessions[3]
    private val estimator = sessions[4]

    fun run(samples: FloatArray): List<GameNote> {
        val duration = samples.size / GAME_SAMPLE_RATE.toFloat()
        floats(samples, 1, samples.size.toLong()).use { waveform ->
            floats(floatArrayOf(duration), 1).use { length ->
                encoder.run(mapOf("waveform" to waveform, "duration" to length)).use { encoded ->
                    return decode(encoded, duration)
                }
            }
        }
    }

    private fun decode(encoded: OrtSession.Result, duration: Float): List<GameNote> {
        checkCancellation()
        val mask = encoded.tensor("maskT")
        floats(floatArrayOf(duration), 1, 1).use { durations ->
            durationToBoundaries.run(mapOf("durations" to durations, "maskT" to mask)).use { known ->
                floats(floatArrayOf(0.2f)).use { threshold ->
                    return segment(encoded, known.tensor("boundaries"), mask, threshold, duration)
                }
            }
        }
    }

    private fun segment(
        encoded: OrtSession.Result,
        known: OnnxTensor,
        mask: OnnxTensor,
        threshold: OnnxTensor,
        duration: Float,
    ): List<GameNote> {
        var previous: OrtSession.Result? = null
        try {
            longs(longArrayOf(4), 1).use { language ->
                longs(longArrayOf(2)).use { radius ->
                    repeat(8) { step ->
                        checkCancellation()
                        floats(floatArrayOf(step / 8f), 1).use { timestep ->
                            val inputs = mutableMapOf(
                                "x_seg" to encoded.tensor("x_seg"),
                                "language" to language,
                                "known_boundaries" to known,
                                "prev_boundaries" to (previous?.tensor("boundaries") ?: known),
                                "t" to timestep,
                                "maskT" to mask,
                                "threshold" to threshold,
                                "radius" to radius,
                            )
                            val shape = mask.info.shape
                            val noise = if (fixedSampling) {
                                floats(samplingNoise(step, shape[1].toInt()), *shape)
                            } else null
                            val next = noise.use {
                                if (it != null) inputs["sampling_noise"] = it
                                segmenter.run(inputs)
                            }
                            val old = previous
                            previous = next
                            old?.close()
                        }
                    }
                }
            }
            checkCancellation()
            val boundaries = checkNotNull(previous).tensor("boundaries")
            val inputs = mapOf("boundaries" to boundaries, "maskT" to mask)
            boundariesToDurations.run(inputs).use { decoded ->
                checkCancellation()
                val noteMask = decoded.tensor("maskN")
                estimator.run(inputs + mapOf(
                    "x_est" to encoded.tensor("x_est"), "maskN" to noteMask, "threshold" to threshold,
                )).use { estimated ->
                    checkCancellation()
                    val durations = decoded.tensor("durations").floatBuffer
                    val valid = noteMask.boolRow()
                    val presence = estimated.tensor("presence").boolRow()
                    val scores = estimated.tensor("scores").floatBuffer
                    var start = 0.0
                    return buildList {
                        for (i in valid.indices) {
                            val end = start + durations.get(i)
                            if (valid[i] && presence[i] && end > start) {
                                add(GameNote(start, end, round(scores.get(i)).toInt()))
                            }
                            start = end
                        }
                        check(abs(start - duration) < 0.03) {
                            "GAME duration mismatch: $start s vs. $duration s"
                        }
                    }
                }
            }
        } finally {
            previous?.close()
        }
    }

    private fun floats(values: FloatArray, vararg shape: Long) =
        OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), shape)

    private fun longs(values: LongArray, vararg shape: Long) =
        OnnxTensor.createTensor(environment, LongBuffer.wrap(values), shape)

    private fun OrtSession.Result.tensor(name: String) = get(name).orElseThrow() as OnnxTensor

    @Suppress("UNCHECKED_CAST")
    private fun OnnxTensor.boolRow() = (value as Array<BooleanArray>)[0]
}

// Fixed inputs for cross-platform numerical diagnosis, mirrored by the benchmark script.
private fun samplingNoise(step: Int, count: Int): FloatArray {
    var state = step
    return FloatArray(count) {
        state = state * 1_664_525 + 1_013_904_223
        (state ushr 8) / 16_777_216f
    }
}
