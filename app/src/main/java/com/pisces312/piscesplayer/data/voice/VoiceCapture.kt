package com.pisces312.piscesplayer.data.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

internal class VoiceCapture(private val context: Context, private val scope: CoroutineScope) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private var session: Session? = null
    private var workerJob: Job? = null
    @Volatile private var wakeThreshold: Float = VOICE_DEFAULT_WAKE_THRESHOLD
    @Volatile private var commandThreshold: Float = VOICE_DEFAULT_COMMAND_THRESHOLD
    private val mutableCommandLevels = MutableStateFlow(VOICE_ZERO_LEVELS)
    val commandLevels: StateFlow<List<Float>> = mutableCommandLevels.asStateFlow()

    fun start(
        model: File,
        wakePhrase: String,
        wakeThreshold: Float = VOICE_DEFAULT_WAKE_THRESHOLD,
        commandThreshold: Float = VOICE_DEFAULT_COMMAND_THRESHOLD,
        onReady: () -> Unit,
        onWake: () -> Unit,
        onCommand: (VoiceCommand) -> Unit,
        onInputUnavailable: (Boolean) -> Unit,
        onFailure: () -> Unit,
    ) {
        stop()
        this.wakeThreshold = sanitizeWakeThreshold(wakeThreshold)
        this.commandThreshold = sanitizeCommandThreshold(commandThreshold)
        val capture = Session()
        session = capture
        workerJob = scope.launch(worker) {
            try {
                listen(capture, model, wakePhrase,
                    ready = { deliver(capture, onReady) },
                    wake = { deliver(capture, onWake) },
                    command = { hit -> deliver(capture) { onCommand(hit) } },
                    inputUnavailable = { blocked -> deliver(capture) { onInputUnavailable(blocked) } },
                )
            } catch (error: Exception) {
                if (!capture.stopped) {
                    Timber.w(error, "Voice capture ended")
                    deliver(capture, onFailure)
                }
            } catch (error: LinkageError) {
                Timber.w(error, "Voice detector could not load")
                deliver(capture, onFailure)
            }
        }
    }

    /** Updates threshold fields; call [refreshActiveStream] to apply them to a running stream immediately. */
    fun updateThresholds(wakeThreshold: Float, commandThreshold: Float) {
        this.wakeThreshold = sanitizeWakeThreshold(wakeThreshold)
        this.commandThreshold = sanitizeCommandThreshold(commandThreshold)
    }

    /** Rebuilds the active KeywordSpotter stream without reopening AudioRecord. */
    fun refreshActiveStream() {
        session?.graphGeneration?.incrementAndGet()
    }

    fun awaitCommand() { session?.phase?.set(Phase(Mode.COMMAND)) }
    fun awaitWake() { session?.phase?.set(Phase(Mode.WAKE)) }
    suspend fun awaitStopped() { workerJob?.join() }

    fun stop() {
        mutableCommandLevels.value = VOICE_ZERO_LEVELS
        val capture = session ?: return
        session = null
        synchronized(capture) {
            capture.stopped = true
            capture.record?.let { runCatching { it.stop() } }
        }
    }

    private fun deliver(capture: Session, action: () -> Unit) {
        main.post { if (session === capture) action() }
    }

    @SuppressLint("MissingPermission")
    private fun listen(
        capture: Session,
        model: File,
        wakePhrase: String,
        ready: () -> Unit,
        wake: () -> Unit,
        command: (VoiceCommand) -> Unit,
        inputUnavailable: (Boolean) -> Unit,
    ) {
        if (capture.stopped) return
        val tokens = File(model, "tokens.txt")
        val vocabulary = tokens.useLines { VoiceWakePhrase.vocabulary(it) }
        val wakePronunciation = checkNotNull(
            VoiceWakePhrase.pronounce(wakePhrase, vocabulary)
                ?: VoiceWakePhrase.pronounce(VoiceWakePhrase.DEFAULT, vocabulary),
        )
        // Sherpa appends default keywords to every stream. An empty file lets
        // standby and playback commands use separate graphs on one model.
        val emptyKeywords = File.createTempFile("voice-keywords-", ".txt", context.cacheDir)
        try {
            val commandLines = context.assets.open("voice/commands.txt").bufferedReader().useLines { lines ->
                lines.map(String::trim).filter(String::isNotEmpty).toList()
            }
            val detector = KeywordSpotter(config = KeywordSpotterConfig(
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(model, "encoder.onnx").absolutePath,
                        decoder = File(model, "decoder.onnx").absolutePath,
                        joiner = File(model, "joiner.onnx").absolutePath,
                    ),
                    tokens = tokens.absolutePath,
                    modelType = "zipformer2",
                    numThreads = 1,
                ),
                keywordsFile = emptyKeywords.absolutePath,
                // Wake keywords carry '#wakeThreshold' and positive commands carry '#commandThreshold';
                // this global value only backs REJECT-less fallbacks. blanks=5 prevents prefix words
                // such as 播放 from firing inside 播放器 / 播放音乐 before REJECT can match.
                keywordsThreshold = VOICE_DEFAULT_COMMAND_THRESHOLD,
                keywordsScore = 1.5f,
                numTrailingBlanks = 5,
            ))
            try {
                readMicrophone(capture, detector, wakePronunciation, commandLines, ready, wake, command, inputUnavailable)
            } finally {
                detector.release()
            }
        } finally {
            emptyKeywords.delete()
        }
    }

    @SuppressLint("MissingPermission")
    private fun readMicrophone(
        capture: Session,
        detector: KeywordSpotter,
        wakePronunciation: VoiceWakePhrase.Pronunciation,
        commandLines: List<String>,
        ready: () -> Unit,
        wake: () -> Unit,
        command: (VoiceCommand) -> Unit,
        inputUnavailable: (Boolean) -> Unit,
    ) {
        if (capture.stopped) return
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0)
        val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum * 2, FRAMES * 4))
        var inputDeviceId: Int? = null
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                val config = configs.firstOrNull() ?: return
                val inputId = config.audioDevice?.id
                if (inputId != inputDeviceId && inputDeviceId != null && !capture.blocked) {
                    inputUnavailable(true)
                    if (!config.isClientSilenced) inputUnavailable(false)
                }
                inputDeviceId = inputId
                if (capture.blocked != config.isClientSilenced) {
                    capture.blocked = config.isClientSilenced
                    inputUnavailable(capture.blocked)
                }
            }
        }
        val recentLevels = ArrayList<Float>(VOICE_LEVEL_BARS)
        var smoothedLevel = 0f
        var frameParity = 0
        fun clearLevels() {
            if (mutableCommandLevels.value != VOICE_ZERO_LEVELS) mutableCommandLevels.value = VOICE_ZERO_LEVELS
        }
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED)
            record.registerAudioRecordingCallback(Executor { main.post(it) }, callback)
            synchronized(capture) {
                if (capture.stopped) return
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                capture.record = record
            }
            ready()
            val pcm = ShortArray(FRAMES)
            val samples = FloatArray(FRAMES)
            while (!capture.stopped) {
                val phase = capture.phase.get()
                val mode = phase.mode.takeUnless { capture.blocked }
                if (mode == null || mode == Mode.IDLE) {
                    clearLevels()
                    readFrame(record, pcm, capture)
                    continue
                }
                val generationAtStart = capture.graphGeneration.get()
                val graph = if (mode == Mode.COMMAND) {
                    buildVoiceCommandGraph(commandLines, commandThreshold)
                } else {
                    wakePronunciation.keyword(wakeThreshold)
                }
                recentLevels.clear()
                repeat(VOICE_LEVEL_BARS) { recentLevels.add(0f) }
                smoothedLevel = 0f
                frameParity = 0
                mutableCommandLevels.value = VOICE_ZERO_LEVELS
                detector.createStream(graph).use { stream ->
                    check(stream.ptr != 0L)
                    while (!capture.stopped && !capture.blocked && capture.phase.get() === phase &&
                        capture.graphGeneration.get() == generationAtStart) {
                        val count = readFrame(record, pcm, capture)
                        if (capture.stopped || capture.phase.get() !== phase || capture.blocked ||
                            capture.graphGeneration.get() != generationAtStart) break
                        var sumSquares = 0.0
                        for (index in 0 until count) {
                            val sample = pcm[index] / 32768f
                            samples[index] = sample
                            if (mode == Mode.COMMAND) sumSquares += sample * sample
                        }
                        if (mode == Mode.COMMAND) {
                            frameParity = (frameParity + 1) and 1
                            if (frameParity == 0 && count > 0) {
                                smoothedLevel = voiceLevelFromRms(sqrt(sumSquares / count), smoothedLevel)
                                recentLevels.removeAt(0)
                                recentLevels.add(smoothedLevel)
                                mutableCommandLevels.value = recentLevels.toList()
                            }
                        }
                        stream.acceptWaveform(if (count == FRAMES) samples else samples.copyOf(count), RATE)
                        while (detector.isReady(stream) && capture.phase.get() === phase &&
                            capture.graphGeneration.get() == generationAtStart && !capture.blocked && !capture.stopped) {
                            detector.decode(stream)
                            val hit = detector.getResult(stream).keyword
                            if (hit.isEmpty()) continue
                            // Fixed label only (WAKE/NEXT/REJECT...); never logs audio or transcribed phrases.
                            Log.i(TAG, "Spotter match: tag=$hit mode=${mode.name} wakeThr=$wakeThreshold cmdThr=$commandThreshold")
                            detector.reset(stream)
                            if (mode == Mode.WAKE && hit == "WAKE") {
                                dispatchHit(capture, phase, wake)
                            } else if (mode == Mode.COMMAND) {
                                VoiceCommand.fromKeyword(hit)?.let {
                                    dispatchHit(capture, phase) { command(it) }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            clearLevels()
            runCatching { record.unregisterAudioRecordingCallback(callback) }
            synchronized(capture) {
                capture.record = null
                runCatching { record.stop() }
                record.release()
            }
        }
    }

    private fun readFrame(record: AudioRecord, pcm: ShortArray, capture: Session): Int {
        val count = record.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
        check(count > 0 || capture.stopped) { "AudioRecord.read returned $count" }
        return count
    }

    private fun dispatchHit(capture: Session, phase: Phase, action: () -> Unit) {
        val idle = Phase(Mode.IDLE)
        if (capture.phase.compareAndSet(phase, idle)) {
            deliver(capture) { if (capture.phase.get() === idle && !capture.blocked) action() }
        }
    }

    private enum class Mode { WAKE, COMMAND, IDLE }
    private class Phase(val mode: Mode)

    private class Session {
        @Volatile var stopped = false
        @Volatile var blocked = false
        val phase = AtomicReference(Phase(Mode.WAKE))
        val graphGeneration = AtomicInteger(0)
        var record: AudioRecord? = null
    }

    private companion object {
        const val TAG = "OfflineVoice"
        const val RATE = 16_000
        const val FRAMES = 640
    }
}
