package com.pisces312.piscesplayer.inference

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.pisces312.piscesplayer.data.chords.decodeChordTimeline
import com.pisces312.piscesplayer.data.chords.ChordMiniSmoothing
import com.pisces312.piscesplayer.data.lyrics.LyricDraftLine
import com.pisces312.piscesplayer.data.lyrics.LyricModels
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.pisces312.inference.game.GameInference
import io.github.pisces312.inference.game.VocalNoteProfile
import io.github.pisces312.inference.game.gameModelNames
import io.github.pisces312.inference.pcm.RhythmPcmFile
import io.github.pisces312.inference.pcm.RhythmPcmAudio
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal class InferenceEngineConnectionFailed(message: String) : IOException(message)

@Singleton
internal class InferenceClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val lyricModels: LyricModels,
) {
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

    suspend fun chordMini(pcm: RhythmPcmFile, model: File, smoothing: ChordMiniSmoothing) =
        readResult(prefix = "chord-mini-result-") { output ->
            val params = pcm.parameters().apply { putInt("smoothingFrames", smoothing.frames) }
            execute(EngineTask.CHORD_MINI, params, listOf(pcm.file, model), listOf(output))
            decodeChordTimeline(JSONObject(output.readText()))
        }

    suspend fun lyrics(pcm: RhythmPcmFile, vocals: File, language: String, progress: (Float) -> Unit) =
        readResult(prefix = "lyrics-result-") { output ->
            val params = pcm.parameters().apply { putString("language", language) }
            execute(EngineTask.LYRICS, params, listOf(pcm.file, vocals), listOf(output)) { _, done, total ->
                progress(done.toFloat() / total)
            }
            DataInputStream(output.inputStream().buffered()).use { input ->
                List(input.readInt()) { LyricDraftLine(input.readUTF(), input.readInt()) }
            }
        }

    suspend fun speechIfInstalled(pcm: RhythmPcmAudio): String? = withContext(Dispatchers.IO) {
        if (!lyricModels.isInstalled()) return@withContext null
        readResult(prefix = "speech-input-") { input ->
            input.writeBytes(pcm.bytes)
            val params = Bundle().apply {
                putInt("rate", pcm.sampleRate)
                putInt("channels", pcm.channels)
            }
            execute(EngineTask.SPEECH, params, listOf(input), emptyList()).getString("text")
        }
    }

    suspend fun pianoSolo(clips: List<FloatArray>): Boolean? = readResult { input ->
        DataOutputStream(input.outputStream().buffered()).use { stream ->
            clips.forEach { stream.writeSamples(it) }
        }
        val result = execute(EngineTask.PIANO_SOLO, Bundle.EMPTY, listOf(input), emptyList())
        if (result.containsKey("piano")) result.getBoolean("piano") else null
    }

    private suspend fun <T> readResult(prefix: String = "inference-", block: suspend (File) -> T): T {
        val file = File.createTempFile(prefix, ".tmp", context.cacheDir)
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
        val connected = CompletableDeferred<IBinder>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                connected.complete(service)
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
            override fun onNullBinding(name: ComponentName) {
                connected.completeExceptionally(InferenceEngineConnectionFailed("Engine refused the connection"))
            }
            override fun onBindingDied(name: ComponentName) {
                connected.completeExceptionally(InferenceEngineConnectionFailed("Engine connection was lost"))
            }
        }
        val intent = Intent(context, InferenceService::class.java)
        try {
            if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
                throw InferenceEngineConnectionFailed("Android refused to bind the inference service")
            }
            val binder = withTimeoutOrNull(8_000) { connected.await() }
                ?: throw InferenceEngineConnectionFailed("Inference service connection timed out")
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
            runCatching { context.unbindService(connection) }
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface InferenceEntryPoint {
    fun inferenceClient(): InferenceClient
}

internal fun inferenceEntryPoint(context: Context): InferenceEntryPoint =
    EntryPointAccessors.fromApplication(context, InferenceEntryPoint::class.java)

private fun RhythmPcmFile.parameters() = Bundle().apply {
    putInt("rate", sampleRate)
    putInt("channels", channels)
}
