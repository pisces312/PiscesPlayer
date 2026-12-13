package com.pisces312.piscesplayer.data.stems

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.OutputStream
import java.io.File
import java.nio.FloatBuffer

internal fun separateStems(
    pcm: SeparationPcm,
    vocalsModel: File,
    accompanimentModel: File,
    vocalsWav: () -> OutputStream,
    accompanimentWav: () -> OutputStream,
    checkCancellation: () -> Unit,
    onProgress: (Float) -> Unit,
    onModelLoaded: () -> Unit = {},
): Long {
    val environment = OrtEnvironment.getEnvironment()
    checkCancellation()
    OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setCPUArenaAllocator(false)
        options.addConfigEntry("session.intra_op.allow_spinning", "0")
        environment.createSession(vocalsModel.absolutePath, options).use { vocals ->
            checkCancellation()
            environment.createSession(accompanimentModel.absolutePath, options).use { accompaniment ->
                checkCancellation()
                onModelLoaded()
                return writeSeparatedPcm(
                    pcm, vocalsWav, accompanimentWav, checkCancellation, onProgress,
                ) { magnitude, mask ->
                    OnnxTensor.createTensor(
                        environment,
                        FloatBuffer.wrap(magnitude),
                        longArrayOf(CHANNELS.toLong(), 1, BATCH_FRAMES.toLong(), MODEL_BINS.toLong()),
                    ).use { input ->
                        val inputs = mapOf("x" to input)
                        vocals.run(inputs).use { voice ->
                            checkCancellation()
                            accompaniment.run(inputs).use { backing ->
                                checkCancellation()
                                val voicePower = (voice[0] as OnnxTensor).floatBuffer
                                val backingPower = (backing[0] as OnnxTensor).floatBuffer
                                check(voicePower.remaining() == MODEL_SIZE && backingPower.remaining() == MODEL_SIZE) {
                                    "Unexpected Spleeter output size"
                                }
                                for (index in mask.indices) {
                                    val v = voicePower.get()
                                    val a = backingPower.get()
                                    mask[index] = (v * v + 5e-11f) / (v * v + a * a + 1e-10f)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
