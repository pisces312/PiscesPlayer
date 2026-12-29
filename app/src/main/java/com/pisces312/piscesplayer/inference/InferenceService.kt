package com.pisces312.piscesplayer.inference

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Debug
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.pisces312.piscesplayer.data.chords.encodeChordTimeline
import com.pisces312.piscesplayer.data.chords.ChordMiniSmoothing
import com.pisces312.piscesplayer.data.lyrics.lyricModelDirectory
import io.github.pisces312.inference.game.VocalNoteProfile
import io.github.pisces312.inference.game.gameModelNames
import io.github.pisces312.inference.game.inferGame
import io.github.pisces312.inference.game.inferVocalGame
import io.github.pisces312.inference.score.PianoPcm
import io.github.pisces312.inference.score.Transkun
import io.github.pisces312.inference.score.detectPianoSolo
import io.github.pisces312.inference.score.inferOriginalPitches
import io.github.pisces312.inference.stems.separateStems
import io.github.pisces312.inference.stems.separationPcm
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class InferenceService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serial = Mutex()
    private val jobs = mutableMapOf<IBinder, Job>()

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private val binder = object : IInferenceService.Stub() {
        override fun run(
            task: Int, parameters: Bundle, inputs: Array<ParcelFileDescriptor>,
            outputs: Array<ParcelFileDescriptor>, callback: IInferenceCallback,
        ) {
            val token = callback.asBinder()
            val files = inputs + outputs
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val check = { ensureActive() }
                    serial.withLock {
                        val prefix = if (task == EngineTask.CHORD_MINI) {
                            if (chordScratchScanned.compareAndSet(false, true)) {
                                val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                                cacheDir.listFiles { file ->
                                    file.isDirectory && file.name.matches(chordScratchName) && file.lastModified() in 1 until cutoff
                                }?.forEach { it.deleteRecursively() }
                            }
                            "chord-mini-engine-"
                        } else "inference-"
                        val scratch = Files.createTempDirectory(cacheDir.toPath(), prefix).toFile()
                        val result = try {
                            execute(task, parameters, inputs, outputs, scratch, callback, check)
                        } finally {
                            scratch.deleteRecursively()
                        }
                        check()
                        callback.finished(result)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w("PiscesInference", "Inference failed", failure)
                    runCatching { callback.failed(failure.javaClass.simpleName) }
                } catch (failure: LinkageError) {
                    Log.e("PiscesInference", "Runtime could not be loaded", failure)
                    runCatching { callback.failed(failure.javaClass.simpleName) }
                }
            }
            val death = IBinder.DeathRecipient { job.cancel() }
            synchronized(jobs) { jobs.put(token, job)?.cancel() }
            job.invokeOnCompletion {
                files.forEach { runCatching(it::close) }
                runCatching { token.unlinkToDeath(death, 0) }
                synchronized(jobs) { if (jobs[token] === job) jobs.remove(token) }
            }
            try {
                token.linkToDeath(death, 0)
                job.start()
            } catch (_: android.os.RemoteException) {
                job.cancel()
            }
        }

        override fun cancel(callback: IInferenceCallback) {
            synchronized(jobs) { jobs[callback.asBinder()] }?.cancel()
        }
    }

    private suspend fun execute(
        task: Int, parameters: Bundle, inputs: Array<ParcelFileDescriptor>,
        outputs: Array<ParcelFileDescriptor>, scratch: File, callback: IInferenceCallback,
        check: () -> Unit,
    ): Bundle {
        fun input(index: Int, name: String): File = File(scratch, name).also { file ->
            ParcelFileDescriptor.AutoCloseInputStream(inputs[index]).use { from ->
                file.outputStream().use { to -> transfer(from, to, check) }
            }
        }
        fun output(index: Int, write: (DataOutputStream) -> Unit) {
            DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(outputs[index]).buffered()).use(write)
        }
        fun source() = ParcelFileDescriptor.AutoCloseInputStream(inputs[0])
        val rate = parameters.getInt("rate")
        val channels = parameters.getInt("channels")
        fun progress(value: Float) = callback.progress(1, (value * 10_000).toInt(), 10_000)

        return Bundle().apply {
            when (task) {
                EngineTask.STEMS -> {
                    val frames = source().use { audio ->
                        separateStems(separationPcm(audio.channel, rate, channels), input(1, "vocals.onnx"),
                            input(2, "backing.onnx"), { ParcelFileDescriptor.AutoCloseOutputStream(outputs[0]) },
                            { ParcelFileDescriptor.AutoCloseOutputStream(outputs[1]) }, check, ::progress) {
                            callback.progress(0, 0, 0)
                        }
                    }
                    putLong("frames", frames)
                }
                EngineTask.BASIC_PITCH -> {
                    val notes = source().use { audio ->
                        inferOriginalPitches(input(1, "basic-pitch.onnx"), audio.channel, rate, channels, check, ::progress)
                    }
                    output(0) { it.writeNotes(notes) }
                }
                EngineTask.TRANSKUN -> {
                    transkunInputs.forEachIndexed { i, name -> input(i + 1, name) }
                    val events = source().use { audio ->
                        Transkun.run(scratch, parameters.getInt("threads").coerceIn(1, 4)) {
                            it.transcribe(PianoPcm(audio.channel, rate, channels), ::progress)
                        }
                    }
                    output(0) { it.writePianoEvents(events) }
                }
                EngineTask.GAME_VOCAL, EngineTask.GAME_BENCHMARK -> {
                    gameModelNames.forEachIndexed { i, name -> input(i + 1, "$name.onnx") }
                    val onProgress: (Int, Int) -> Unit = { done, total -> callback.progress(1, done, total) }
                    val result = if (task == EngineTask.GAME_VOCAL) {
                        val profile = VocalNoteProfile.valueOf(requireNotNull(parameters.getString("profile")))
                        source().use { inferVocalGame(scratch, it.channel, check, profile, onProgress) }
                    } else {
                        val samples = DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(inputs[0]).buffered())
                            .use { it.readSamples() }
                        coroutineScope {
                            val base = Debug.getPss()
                            val peak = AtomicLong(base)
                            val sampler = launch {
                                while (true) {
                                    peak.accumulateAndGet(Debug.getPss(), ::maxOf)
                                    delay(250)
                                }
                            }
                            try {
                                val inference = inferGame(scratch, samples, check, onProgress)
                                inference.copy(engineBaselinePssKiB = base,
                                    enginePeakPssKiB = peak.accumulateAndGet(Debug.getPss(), ::maxOf))
                            } finally {
                                sampler.cancel()
                            }
                        }
                    }
                    output(0) { it.writeNotes(result.notes) }
                    putLong("loadMs", result.loadMs)
                    putLong("inferenceMs", result.inferenceMs)
                    putInt("windowCount", result.windowCount)
                    putBoolean("fixedSampling", result.fixedSampling)
                    putLong("engineBaselinePss", result.engineBaselinePssKiB)
                    putLong("enginePeakPss", result.enginePeakPssKiB)
                }
                EngineTask.CHORD_MINI -> {
                    val plan = assets.open("models/chord-mini/cqt-plan.bin").use { it.readBytes() }
                    val vocabulary = assets.open("models/chord-mini/vocab.txt").bufferedReader().use { it.readLines() }
                    val model = input(1, "chordnet.onnx")
                    val timeline = source().use {
                        val smoothing = ChordMiniSmoothing.fromFrames(parameters.getInt("smoothingFrames"))
                        inferChordMini(it.channel, rate, channels, plan, vocabulary, model, smoothing, check)
                    }
                    output(0) { it.write(encodeChordTimeline(timeline).toString().toByteArray(Charsets.UTF_8)) }
                }
                EngineTask.LYRICS -> {
                    val lines = source().use { audio ->
                        ParcelFileDescriptor.AutoCloseInputStream(inputs[1]).use { vocals ->
                            inferLyrics(audio.channel, rate, channels, vocals.channel,
                                lyricModelDirectory(this@InferenceService), parameters.getString("language").orEmpty(),
                                check, ::progress)
                        }
                    }
                    output(0) { result ->
                        result.writeInt(lines.size)
                        lines.forEach { line ->
                            result.writeUTF(line.text)
                            result.writeInt(requireNotNull(line.timeMs))
                        }
                    }
                }
                EngineTask.SPEECH -> {
                    val text = source().use {
                        inferSpeech(it.channel, rate, channels, lyricModelDirectory(this@InferenceService), check)
                    }
                    putString("text", text)
                }
                EngineTask.PIANO_SOLO -> {
                    val clips = DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(inputs[0]).buffered())
                        .use { stream -> List(3) { stream.readSamples() } }
                    val model = assets.open("models/giantmidi-piano-solo.onnx").use { it.readBytes() }
                    detectPianoSolo(model, clips, check)?.let { putBoolean("piano", it) }
                }
                else -> error("Unknown inference task")
            }
        }
    }

    private companion object {
        val chordScratchScanned = AtomicBoolean()
        val chordScratchName = Regex("chord-mini-engine-[0-9]+")
    }
}

private fun transfer(from: java.io.InputStream, to: java.io.OutputStream, check: () -> Unit) {
    val buffer = ByteArray(128 * 1024)
    while (true) {
        check()
        val count = from.read(buffer)
        if (count < 0) return
        to.write(buffer, 0, count)
    }
}
