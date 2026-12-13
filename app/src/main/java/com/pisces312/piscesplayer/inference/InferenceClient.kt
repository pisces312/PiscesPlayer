package com.pisces312.piscesplayer.inference

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.pisces312.piscesplayer.data.game.GameInference
import com.pisces312.piscesplayer.data.game.VocalNoteProfile
import com.pisces312.piscesplayer.data.game.gameModelNames
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal class InferenceEngineRequired : IOException("PiscesPlayer inference engine is required")

@Singleton
internal class InferenceClient @Inject constructor(
    @ApplicationContext private val context: Context,
    val installer: InferenceInstaller,
) {
    suspend fun requireEngine() {
        if (!installer.awaitEngine()) throw InferenceEngineRequired()
    }

    suspend fun separate(
        pcm: RhythmPcmFile, models: List<File>, vocals: File, backing: File,
        onProgress: (Float) -> Unit, onModelLoaded: () -> Unit,
    ): Long = execute(EngineTask.STEMS, pcm.parameters(), listOf(pcm.file) + models,
        listOf(vocals, backing)) { phase, done, total ->
        if (phase == 0) onModelLoaded() else onProgress(done.toFloat() / total)
    }.getLong("frames")

    suspend fun basicPitch(pcm: RhythmPcmFile, model: File, progress: (Float) -> Unit) =
        readResult { output ->
            execute(EngineTask.BASIC_PITCH, pcm.parameters(), listOf(pcm.file, model), listOf(output)) { _, done, total ->
                progress(done.toFloat() / total)
            }
            output.inputStream().buffered().let(::DataInputStream).use { it.readNotes() }
        }

    suspend fun piano(pcm: RhythmPcmFile, folder: File, threads: Int, progress: (Float) -> Unit) =
        readResult { output ->
            val params = pcm.parameters().apply { putInt("threads", threads) }
            execute(EngineTask.TRANSKUN, params, listOf(pcm.file) + transkunInputs.map { File(folder, it) },
                listOf(output)) { _, done, total -> progress(done.toFloat() / total) }
            output.inputStream().buffered().let(::DataInputStream).use { it.readPianoEvents() }
        }

    suspend fun game(
        folder: File, audio: File, profile: VocalNoteProfile?, progress: (Int, Int) -> Unit,
    ) = readResult { output ->
        val type = if (profile == null) EngineTask.GAME_BENCHMARK else EngineTask.GAME_VOCAL
        val params = Bundle().apply { putString("profile", profile?.name) }
        val result = execute(type, params, listOf(audio) + gameModelNames.map { File(folder, "$it.onnx") },
            listOf(output)) { _, done, total -> progress(done, total) }
        val notes = output.inputStream().buffered().let(::DataInputStream).use { it.readNotes() }
        GameInference(notes, result.getLong("loadMs"), result.getLong("inferenceMs"), result.getInt("windowCount"),
            result.getBoolean("fixedSampling"), result.getLong("engineBaselinePss"), result.getLong("enginePeakPss"))
    }

    suspend fun pianoSolo(clips: List<FloatArray>): Boolean? = readResult { input ->
        DataOutputStream(input.outputStream().buffered()).use { stream ->
            clips.forEach { stream.writeSamples(it) }
        }
        val result = execute(EngineTask.PIANO_SOLO, Bundle.EMPTY, listOf(input), emptyList())
        if (result.containsKey("piano")) result.getBoolean("piano") else null
    }

    private suspend fun <T> readResult(block: suspend (File) -> T): T {
        val file = File.createTempFile("inference-", ".tmp", context.cacheDir)
        try {
            return block(file)
        } finally {
            file.delete()
        }
    }

    private suspend fun execute(
        task: Int, params: Bundle, inputs: List<File>, outputs: List<File>,
        onProgress: (Int, Int, Int) -> Unit = { _, _, _ -> },
    ): Bundle = withContext(Dispatchers.IO) {
        if (installer.installed() == null) throw InferenceEngineRequired()
        val connected = CompletableDeferred<IBinder>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                connected.complete(service)
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
            override fun onNullBinding(name: ComponentName) {
                connected.completeExceptionally(IOException("Engine refused the connection"))
            }
            override fun onBindingDied(name: ComponentName) {
                connected.completeExceptionally(IOException("Engine connection was lost"))
            }
        }
        val intent = Intent().setClassName(installer.packageName, "$ENGINE_PACKAGE.InferenceService")
        if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) throw InferenceEngineRequired()
        try {
            val binder = withTimeout(8_000) { connected.await() }
            val service = IInferenceService.Stub.asInterface(binder)
            val descriptors = mutableListOf<ParcelFileDescriptor>()
            try {
                val input = inputs.map {
                    ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY).also(descriptors::add)
                }.toTypedArray()
                val output = outputs.map {
                    ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_WRITE_ONLY or
                        ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE).also(descriptors::add)
                }.toTypedArray()
                val result = CompletableDeferred<Bundle>()
                val callback = object : IInferenceCallback.Stub() {
                    override fun progress(phase: Int, done: Int, total: Int) {
                        if (result.isActive) onProgress(phase, done, total)
                    }
                    override fun finished(response: Bundle) { result.complete(response) }
                    override fun failed(message: String) {
                        result.completeExceptionally(IOException("Inference failed: $message"))
                    }
                }
                val death = IBinder.DeathRecipient {
                    result.completeExceptionally(IOException("Inference engine stopped"))
                }
                binder.linkToDeath(death, 0)
                try {
                    service.run(task, params, input, output, callback)
                    result.await()
                } finally {
                    runCatching { binder.unlinkToDeath(death, 0) }
                    if (result.isActive) {
                        result.cancel()
                        runCatching { service.cancel(callback) }
                    }
                }
            } finally {
                descriptors.forEach { runCatching(it::close) }
            }
        } finally {
            context.unbindService(connection)
        }
    }
}

private fun RhythmPcmFile.parameters() = Bundle().apply {
    putInt("rate", sampleRate)
    putInt("channels", channels)
}
