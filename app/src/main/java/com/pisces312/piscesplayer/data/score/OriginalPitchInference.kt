package com.pisces312.piscesplayer.data.score

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.pisces312.piscesplayer.data.game.GameNote
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.floor

private const val PITCH_RATE = 22_050
private const val PITCH_HOP = 256
private const val WINDOW_SAMPLES = 43_844
private const val EDGE_FRAMES = 15
private const val CORE_FRAMES = 142
private const val PITCH_COUNT = 88
private const val PITCH_FLOOR = 21
private const val MIN_ONSET_SCORE = 0.55f
private const val REATTACK_SCORE = 0.70f
private const val ACTIVE_SCORE = 0.38f
private const val MIN_NOTE_FRAMES = 8
private const val RELEASE_FRAMES = 5
private const val MODEL_INPUT = "serving_default_input_2:0"
private const val FRAME_OUTPUT = "StatefulPartitionedCall:1"
private const val ONSET_OUTPUT = "StatefulPartitionedCall:2"

internal fun inferOriginalPitches(
    model: File,
    pcm: RhythmPcmFile,
    checkCancellation: () -> Unit,
    dataOffset: Int = 0,
    progress: (Float) -> Unit,
): List<GameNote> {
    val duration = (pcm.file.length() - dataOffset) / (pcm.channels * 2) / pcm.sampleRate.toDouble()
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
            RandomAccessFile(pcm.file, "r").use { file ->
                val reader = PitchPcmReader(file, pcm, dataOffset)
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
    }
    checkCancellation()
    return decoder.finish()
}

internal class OriginalPitchDecoder(private val durationSeconds: Double) {
    private val starts = LongArray(PITCH_COUNT) { -1 }
    private val gaps = IntArray(PITCH_COUNT)
    private val strongOnsets = BooleanArray(PITCH_COUNT)
    private val peakOnsets = FloatArray(PITCH_COUNT)
    private val notes = mutableListOf<GameNote>()
    private var index = 0L

    fun accept(frames: FloatArray, onsets: FloatArray, offset: Int) {
        for (pitch in 0 until PITCH_COUNT) {
            val active = frames[offset + pitch] >= ACTIVE_SCORE
            val onset = onsets[offset + pitch]
            val attacked = onset >= REATTACK_SCORE
            val newAttack = attacked && !strongOnsets[pitch] && index - starts[pitch] >= MIN_NOTE_FRAMES
            val released = !active && !attacked && gaps[pitch] + 1 >= RELEASE_FRAMES
            if (starts[pitch] >= 0 && (released || attacked && (newAttack || gaps[pitch] > 0))) {
                close(pitch)
            }
            strongOnsets[pitch] = attacked
            if (active || attacked) {
                if (starts[pitch] < 0) starts[pitch] = index
                gaps[pitch] = 0
            } else if (starts[pitch] >= 0) {
                gaps[pitch]++
            }
            if (starts[pitch] >= 0) peakOnsets[pitch] = maxOf(peakOnsets[pitch], onset)
        }
        index++
    }

    fun finish(): List<GameNote> {
        for (pitch in 0 until PITCH_COUNT) if (starts[pitch] >= 0) close(pitch)
        return notes.sortedWith(compareBy(GameNote::start, GameNote::pitch))
    }

    private fun close(pitch: Int) {
        val end = index - gaps[pitch]
        val start = starts[pitch]
        if (end - start >= MIN_NOTE_FRAMES && peakOnsets[pitch] >= MIN_ONSET_SCORE) {
            val from = start * PITCH_HOP.toDouble() / PITCH_RATE
            val to = minOf(end * PITCH_HOP.toDouble() / PITCH_RATE, durationSeconds)
            if (to > from) notes += GameNote(from, to, PITCH_FLOOR + pitch)
        }
        starts[pitch] = -1
        gaps[pitch] = 0
        peakOnsets[pitch] = 0f
    }
}

/** Reads a fixed-size mono window on the model clock, averaging source samples over each output sample. */
internal class PitchPcmReader(
    private val file: RandomAccessFile, pcm: RhythmPcmFile, private val dataOffset: Int = 0,
) {
    private val sourceRate = pcm.sampleRate
    private val channels = pcm.channels
    private val frameBytes = channels * 2
    private val totalFrames = (file.length() - dataOffset) / frameBytes
    private val ratio = sourceRate.toDouble() / PITCH_RATE
    private val bytes = ByteBuffer.allocate((ceil(WINDOW_SAMPLES * ratio).toInt() + 2) * frameBytes)
        .order(ByteOrder.LITTLE_ENDIAN)

    fun read(start: Long, output: FloatArray) {
        val firstFrame = floor(start * ratio).toLong().coerceIn(0, totalFrames)
        val lastFrame = ceil((start + output.size) * ratio).toLong().coerceIn(0, totalFrames)
        file.seek(dataOffset + firstFrame * frameBytes)
        file.readFully(bytes.array(), 0, ((lastFrame - firstFrame) * frameBytes).toInt())
        for (i in output.indices) {
            val from = (start + i) * ratio
            val to = (start + i + 1) * ratio
            val first = floor(from).toLong().coerceAtLeast(firstFrame)
            val last = ceil(to).toLong().coerceAtMost(lastFrame)
            var sample = 0.0
            for (frame in first until last) {
                val base = ((frame - firstFrame) * frameBytes).toInt()
                val width = minOf(to, frame + 1.0) - maxOf(from, frame.toDouble())
                var mono = 0f
                repeat(channels) { mono += bytes.getShort(base + it * 2) }
                sample += mono * width
            }
            output[i] = (sample / (channels * 32768.0 * ratio)).toFloat()
        }
    }
}
