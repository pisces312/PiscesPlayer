package com.pisces312.piscesplayer.data.stems

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// Waveform contract of smank/mel-band-roformer-vocals-onnx revision 60cb6b4.
private const val BLOCK_FRAMES = 352_800
private const val HOP_FRAMES = BLOCK_FRAMES / 2
private const val FADE_FRAMES = BLOCK_FRAMES / 10
private const val STEREO_CHANNELS = 2
private const val STEMS = 2
private const val MIX_SAMPLES = STEREO_CHANNELS * BLOCK_FRAMES
private const val SOURCE_SAMPLES = STEMS * MIX_SAMPLES

internal val roFormerSegmentation get() = "block=$BLOCK_FRAMES hop=$HOP_FRAMES fade=$FADE_FRAMES"

internal fun separateRoFormerStems(
    pcm: RhythmPcmFile,
    model: File,
    vocalsWav: File,
    accompanimentWav: File,
    checkCancellation: () -> Unit,
    onProgress: (Float) -> Unit,
    onModelLoaded: () -> Unit = {},
): Long {
    checkCancellation()
    val environment = OrtEnvironment.getEnvironment()
    OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setCPUArenaAllocator(false)
        options.setMemoryPatternOptimization(false)
        options.addConfigEntry("session.intra_op.allow_spinning", "0")
        environment.createSession(model.absolutePath, options).use { session ->
            checkCancellation()
            onModelLoaded()
            val mixShape = longArrayOf(1, 2, BLOCK_FRAMES.toLong())
            val sourcesShape = longArrayOf(1, 2, 2, BLOCK_FRAMES.toLong())
            return writeRoFormerPcm(pcm, vocalsWav, accompanimentWav, checkCancellation, onProgress) { mix, sources ->
                OnnxTensor.createTensor(environment, mix, mixShape).use { input ->
                    OnnxTensor.createTensor(environment, sources, sourcesShape).use { output ->
                        OrtSession.RunOptions().use { runOptions ->
                            runRoFormerWithCancellation(checkCancellation, { runOptions.setTerminate(true) }) {
                                session.run(mapOf("mix" to input), emptySet(), mapOf("sources" to output), runOptions)
                                    .use { }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun writeRoFormerPcm(
    pcm: RhythmPcmFile,
    vocalsWav: File,
    accompanimentWav: File,
    checkCancellation: () -> Unit,
    onProgress: (Float) -> Unit,
    processBlock: (mix: FloatBuffer, sources: FloatBuffer) -> Unit,
): Long = withSeparationPcm(pcm) { input ->
    checkCancellation()
    val frames = input.frameCount
    val header = wavHeader(frames)
    val mix = directFloats(MIX_SAMPLES)
    var current = directFloats(SOURCE_SAMPLES)
    var previous = directFloats(SOURCE_SAMPLES)
    val voiceBytes = ByteArray(HOP_FRAMES * PCM_FRAME_BYTES)
    val backingBytes = ByteArray(HOP_FRAMES * PCM_FRAME_BYTES)
    val currentWeights = FloatArray(HOP_FRAMES) { frame ->
        val fadeIn = minOf(1f, frame / (FADE_FRAMES - 1f))
        val fadeOut = minOf(1f, (HOP_FRAMES - 1 - frame) / (FADE_FRAMES - 1f))
        fadeIn / (fadeIn + fadeOut)
    }
    // A short track fits in one centered block. Longer tracks use a reflected
    // half-block before the first sample so every emitted hop has two estimates.
    val singleBlock = frames <= HOP_FRAMES
    val blockCount = if (singleBlock) 1L else 1 + (frames + HOP_FRAMES - 1) / HOP_FRAMES
    var completedBlocks = 0L
    var start = if (singleBlock) -(BLOCK_FRAMES - frames) / 2 else -HOP_FRAMES.toLong()
    var written = 0L
    vocalsWav.outputStream().buffered().use { voice ->
        accompanimentWav.outputStream().buffered().use { backing ->
            voice.write(header)
            backing.write(header)
            while (written < frames) {
                for (frame in 0 until BLOCK_FRAMES) {
                    if (frame % 4096 == 0) checkCancellation()
                    val source = reflectedFrame(start + frame, frames)
                    mix.put(frame, input.sample(source, 0))
                    mix.put(frame + BLOCK_FRAMES, input.sample(source, 1))
                }
                checkCancellation()
                processBlock(mix, current)
                checkCancellation()

                if (singleBlock || start >= 0) {
                    val count = minOf(HOP_FRAMES.toLong(), frames - written).toInt()
                    val offset = (written - start).toInt()
                    for (frame in 0 until count) {
                        if (frame % 4096 == 0) checkCancellation()
                        for (channel in 0 until STEREO_CHANNELS) {
                            val sample = channel * BLOCK_FRAMES + offset + frame
                            val voiceSample = current.get(sample)
                            val backingSample = current.get(MIX_SAMPLES + sample)
                            val byteIndex = frame * PCM_FRAME_BYTES + channel * 2
                            if (singleBlock) {
                                putSample(voiceBytes, byteIndex, pcm16(voiceSample))
                                putSample(backingBytes, byteIndex, pcm16(backingSample))
                            } else {
                                val weight = currentWeights[frame]
                                val oldVoice = previous.get(sample + HOP_FRAMES)
                                val oldBacking = previous.get(MIX_SAMPLES + sample + HOP_FRAMES)
                                putSample(voiceBytes, byteIndex, pcm16(oldVoice + (voiceSample - oldVoice) * weight))
                                putSample(backingBytes, byteIndex, pcm16(oldBacking + (backingSample - oldBacking) * weight))
                            }
                        }
                    }
                    voice.write(voiceBytes, 0, count * PCM_FRAME_BYTES)
                    backing.write(backingBytes, 0, count * PCM_FRAME_BYTES)
                    written += count
                }

                val completed = current
                current = previous
                previous = completed
                start += HOP_FRAMES
                completedBlocks++
                if (completedBlocks < blockCount) onProgress(completedBlocks.toFloat() / blockCount)
            }
        }
    }
    checkCancellation()
    onProgress(1f)
    written
}

private fun reflectedFrame(frame: Long, frames: Long): Long {
    if (frame in 0 until frames) return frame
    if (frames == 1L) return 0L
    val end = frames - 1
    val position = Math.floorMod(frame, 2 * end)
    return minOf(position, 2 * end - position)
}

private fun directFloats(samples: Int): FloatBuffer =
    ByteBuffer.allocateDirect(samples * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

internal fun runRoFormerWithCancellation(
    checkCancellation: () -> Unit,
    terminate: () -> Unit,
    run: () -> Unit,
) {
    checkCancellation()
    val done = CountDownLatch(1)
    var cancellation: CancellationException? = null
    val watcher = thread(name = "RoFormer cancellation", isDaemon = true) {
        try {
            while (!done.await(50, TimeUnit.MILLISECONDS)) checkCancellation()
        } catch (cancelled: CancellationException) {
            cancellation = cancelled
            try {
                terminate()
            } catch (failure: Exception) {
                cancelled.addSuppressed(failure)
            }
        }
    }
    try {
        run()
    } finally {
        done.countDown()
        // The watcher might still be in setTerminate. Keep RunOptions alive
        // until it exits, even if this thread was interrupted.
        var interrupted = false
        while (watcher.isAlive) {
            try {
                watcher.join()
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
        cancellation?.let { throw it }
        checkCancellation()
    }
}
