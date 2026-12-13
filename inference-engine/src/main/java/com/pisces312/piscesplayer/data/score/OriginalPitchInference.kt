package com.pisces312.piscesplayer.data.score

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.pisces312.piscesplayer.data.game.GameNote
import java.io.File
import java.nio.channels.FileChannel
import java.nio.FloatBuffer
import kotlin.math.ceil

private const val PITCH_RATE = 22_050
private const val PITCH_HOP = 256
private const val WINDOW_SAMPLES = 43_844
private const val EDGE_FRAMES = 15
private const val CORE_FRAMES = 142
private const val PITCH_COUNT = 88
private const val MODEL_INPUT = "serving_default_input_2:0"
private const val FRAME_OUTPUT = "StatefulPartitionedCall:1"
private const val ONSET_OUTPUT = "StatefulPartitionedCall:2"

internal fun inferOriginalPitches(
    model: File,
    audio: FileChannel,
    sampleRate: Int,
    channels: Int,
    checkCancellation: () -> Unit,
    progress: (Float) -> Unit,
): List<GameNote> {
    val duration = (audio.size() / (channels * 2)).toDouble() / sampleRate
    val frameCount = ceil(duration * PITCH_RATE / PITCH_HOP).toLong()
    val decoder = OriginalPitchDecoder(duration)
    val ort = OrtEnvironment.getEnvironment()
    val window = FloatArray(WINDOW_SAMPLES)
    val inputShape = longArrayOf(1, WINDOW_SAMPLES.toLong(), 1)
    val outputs = setOf(FRAME_OUTPUT, ONSET_OUTPUT)
    val frames = FloatArray((CORE_FRAMES + 2 * EDGE_FRAMES) * PITCH_COUNT)
    val onsets = FloatArray(frames.size)
    OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)
        ort.createSession(model.absolutePath, options).use { session ->
            val reader = PitchPcmReader(audio, sampleRate, channels)
            for (offset in 0L until frameCount step CORE_FRAMES.toLong()) {
                checkCancellation()
                reader.read((offset - EDGE_FRAMES) * PITCH_HOP, window)
                OnnxTensor.createTensor(ort, FloatBuffer.wrap(window), inputShape).use { tensor ->
                    session.run(mapOf(MODEL_INPUT to tensor), outputs).use { result ->
                        (result.get(FRAME_OUTPUT).get() as OnnxTensor).floatBuffer.get(frames)
                        (result.get(ONSET_OUTPUT).get() as OnnxTensor).floatBuffer.get(onsets)
                    }
                }
                val count = minOf(CORE_FRAMES.toLong(), frameCount - offset).toInt()
                repeat(count) { decoder.accept(frames, onsets, (it + EDGE_FRAMES) * PITCH_COUNT) }
                progress((offset + count).toFloat() / frameCount)
            }
        }
    }
    checkCancellation()
    return decoder.finish()
}
