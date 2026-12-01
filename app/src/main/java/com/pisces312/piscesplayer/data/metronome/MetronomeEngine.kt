package com.pisces312.piscesplayer.data.metronome

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

@Singleton
class MetronomeEngine @Inject constructor() {
    internal enum class Phase { STOPPED, PLAYING, SUSPENDED }

    private class Tempo(val bpm: Int, val anchorNanos: Long?)

    private class Session(val initialTempo: Tempo) {
        @Volatile var cancelled = false
        var track: AudioTrack? = null
    }

    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "metronome-audio") }
    private var session: Session? = null
    @Volatile private var tempo = Tempo(TempoPreset.DEFAULT_BPM, null)
    private val mutablePhase = MutableStateFlow(Phase.STOPPED)
    private val mutableTick = MutableStateFlow<Long?>(null)
    private val mutableFailure = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val phase = mutablePhase.asStateFlow()
    internal val tick = mutableTick.asStateFlow()
    internal val failure = mutableFailure.asSharedFlow()

    internal fun reportFailure() { mutableFailure.tryEmit(Unit) }

    internal fun start(bpm: Int) = synchronized(lock) {
        if (mutablePhase.value != Phase.STOPPED) return@synchronized
        tempo = Tempo(bpm, null)
        startSession()
    }

    internal fun setTempo(bpm: Int, anchorNanos: Long? = null) = synchronized(lock) {
        if (mutablePhase.value != Phase.STOPPED) tempo = Tempo(bpm, anchorNanos)
    }

    internal fun suspendPlayback() = synchronized(lock) {
        if (mutablePhase.value == Phase.PLAYING) endSession(Phase.SUSPENDED)
    }

    internal fun resumePlayback() = synchronized(lock) {
        if (mutablePhase.value != Phase.SUSPENDED) return@synchronized
        tempo = Tempo(tempo.bpm, null)
        startSession()
    }

    fun stop() = synchronized(lock) { endSession(Phase.STOPPED) }

    private fun startSession() {
        val next = Session(tempo)
        session = next
        mutablePhase.value = Phase.PLAYING
        writer.execute { writeAudio(next) }
    }

    private fun endSession(phase: Phase) {
        session?.let {
            it.cancelled = true
            it.track?.let { track -> runCatching { track.pause() } }
        }
        session = null
        mutableTick.value = null
        mutablePhase.value = phase
    }

    private fun writeAudio(current: Session) {
        var track: AudioTrack? = null
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            if (current.cancelled) return
            val sampleRate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
                .takeIf { it > 0 } ?: 48_000
            val minimum = AudioTrack.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            check(minimum > 0)
            val output = AudioTrack.Builder()
                .setAudioAttributes(attributes())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minimum * 4)
                .build()
            track = output
            synchronized(lock) {
                if (current.cancelled) return
                current.track = output
                output.play()
            }
            stream(current, output, sampleRate, (minimum / 2).coerceIn(64, sampleRate / 40))
        } catch (error: RuntimeException) {
            if (!current.cancelled) {
                Timber.w(error, "Metronome audio stopped")
                reportFailure()
            }
        } finally {
            synchronized(lock) {
                current.track = null
                if (session === current) endSession(Phase.STOPPED)
            }
            track?.let {
                runCatching { it.pause() }
                runCatching { it.flush() }
                it.release()
            }
        }
    }

    private fun stream(current: Session, track: AudioTrack, sampleRate: Int, chunkSize: Int) {
        val clock = MetronomeClock(sampleRate)
        val timestamp = AudioTimestamp()
        val clickSize = sampleRate / 70
        val click = ShortArray(clickSize) { i ->
            val progress = i.toDouble() / clickSize
            val envelope = (1 - cos(2 * PI * progress)) / 2
            (sin(2 * PI * 1350 * i / sampleRate) * envelope * 13_000).toInt().toShort()
        }
        val buffer = ShortArray(chunkSize)
        var frame = 0L
        var headEpoch = 0L
        var previousHead = 0L
        var command = current.initialTempo
        var grid = BeatGrid(sampleRate, command.bpm, 0.0)
        var beatIndex = 0L
        var lastBeat = -click.size.toLong()
        while (!current.cancelled) {
            val head = Integer.toUnsignedLong(track.playbackHeadPosition)
            if (previousHead - head > 0x80000000L) headEpoch += 0x100000000L
            previousHead = head
            val validTimestamp = track.getTimestamp(timestamp)
            val resetClock = clock.update(track.routedDevice?.id, headEpoch + head, System.nanoTime(),
                timestamp.framePosition.takeIf { validTimestamp }, timestamp.nanoTime.takeIf { validTimestamp })
            if (resetClock) synchronized(lock) {
                if (session === current) mutableTick.value = null
            }
            val desired = tempo
            if (command !== desired) {
                val anchor = desired.anchorNanos?.let(clock::frameAt) ?: grid.frameAt(beatIndex).toDouble()
                grid = BeatGrid(sampleRate, desired.bpm, anchor)
                beatIndex = grid.firstBeatAtOrAfter(maxOf(frame, lastBeat + click.size))
                command = desired
            }
            var tick: Long? = null
            for (index in buffer.indices) {
                val position = frame + index
                if (position == grid.frameAt(beatIndex)) {
                    lastBeat = position
                    tick = position
                    beatIndex++
                }
                val clickIndex = position - lastBeat
                buffer[index] = if (clickIndex in 0 until click.size.toLong()) click[clickIndex.toInt()] else 0
            }
            var offset = 0
            while (offset < buffer.size && !current.cancelled) {
                val count = track.write(buffer, offset, buffer.size - offset, AudioTrack.WRITE_BLOCKING)
                check(count > 0 || current.cancelled) { "AudioTrack write returned $count" }
                offset += count
            }
            tick?.let { position ->
                synchronized(lock) {
                    if (session === current) mutableTick.value = clock.nanosAt(position)
                }
            }
            frame += offset
        }
    }

    internal companion object {
        fun attributes(): AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }
}
