/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work, adapted in 2026 from the author's local RhythmChartLab prototype
 * (AudioTrack MODE_STREAM playback clock).
 */
package com.pisces312.piscesplayer.data.rhythm

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRouting
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import io.github.pisces312.inference.pcm.RhythmPcmAudio
import java.util.Locale
import kotlin.math.roundToLong

internal val RHYTHM_AUDIO_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_GAME)
    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
    .build()

/** Song clock abstraction is defined in RhythmSongClock.kt. */

/**
 * AudioTrack output clock: audible song time is derived from audio output frames
 * (AudioTimestamp, falling back to the playback head), not from a UI progress poll.
 *
 * Real timestamps arrive at limited precision and are missing entirely on some devices, so
 * the clock interpolates with a monotonic clock between reports and is continuously nudged
 * back onto the output position — following the audio rather than drifting away from it.
 * MODE_STATIC cannot hold full-song PCM on common devices, so MODE_STREAM feeds PCM from a
 * dedicated writer thread while play control shares [streamLock]. The buffer is primed
 * before `play()` so the first audible frame is not delayed by a startup underrun.
 */
class RhythmAudioClock(
    private val audio: RhythmPcmAudio,
    override var offsetMs: Double = 0.0,
) : RhythmSongClock {

    private val track: AudioTrack = createTrack().also {
        check(it.state == AudioTrack.STATE_INITIALIZED) {
            "AudioTrack init failed: ${audio.bytes.size} bytes, ${audio.sampleRate} Hz"
        }
    }

    /** Startup recorder: estimator decisions plus per-frame clock reads for the first seconds. */
    private val startupTrace = RhythmStartupTrace()
    private val estimator = RhythmFrameEstimator(audio.sampleRate, audio.frames, startupTrace)
    private val streamLock = java.lang.Object()

    @Volatile private var streamPlaying = false
    @Volatile private var released = false
    @Volatile var playbackFailed = false
        private set
    private var started = false
    private val bytesPerFrame = audio.channels * 2
    private var streamStartFrame = 0L
    private var writeOffsetBytes = 0
    private var cachedRoute: AudioDeviceInfo? = null
    private val routingListener = AudioRouting.OnRoutingChangedListener {
        synchronized(streamLock) { cachedRoute = null }
    }

    init {
        track.addOnRoutingChangedListener(routingListener, null)
    }

    val routedDevice: AudioDeviceInfo?
        get() = synchronized(streamLock) {
            if (released || !streamPlaying) return@synchronized null
            cachedRoute ?: track.routedDevice.also { cachedRoute = it }
        }
    /** Start of the per-frame read-trace window; refreshed by start()/resume(). */
    @Volatile private var traceWindowStartNs = Long.MIN_VALUE

    private val writerThread = Thread(::writerLoop, "PixelRhythmAudioWriter").apply {
        isDaemon = true
        start()
    }

    override val durationMs: Double get() = audio.durationMs
    override val isPlaying: Boolean get() = estimator.isPlaying
    private val timestamp = AudioTimestamp()
    @Volatile private var lastSample = RhythmClockSample(0.0, 0.0, Double.NaN, ClockSource.WALL)

    override fun start() = resetStream(frame = 0L, play = true, padTail = false)

    override fun seekTo(positionMs: Double): Double {
        require(positionMs.isFinite())
        val frame = (positionMs.coerceIn(0.0, durationMs) * audio.sampleRate / 1000.0)
            .roundToLong().coerceAtMost(audio.frames)
        resetStream(frame, play = isPlaying, padTail = true)
        return frame * 1000.0 / audio.sampleRate
    }

    private fun resetStream(frame: Long, play: Boolean, padTail: Boolean) {
        synchronized(streamLock) {
            if (released) return
            streamPlaying = false
            playbackFailed = false
            cachedRoute = null
            track.pause()
            track.flush()
            track.stop()
            streamStartFrame = frame
            writeOffsetBytes = (frame * bytesPerFrame).toInt()
            val startOffsetBytes = writeOffsetBytes
            // Prime before play(): starting on an empty buffer underruns immediately, so the
            // first audible frame lands tens of ms after the clock anchor and every note jumps.
            primeBuffer()
            if (padTail && !playbackFailed && writeOffsetBytes >= audio.renderedBytes()) {
                // A seek near EOF may have too little PCM to meet AudioTrack's start threshold.
                // Prime the rest with silence; the clock still ends at the last real audio frame.
                val paddingBytes = track.bufferSizeInFrames * bytesPerFrame -
                    (writeOffsetBytes - startOffsetBytes)
                if (paddingBytes > 0) {
                    val result = track.write(ByteArray(paddingBytes), 0, paddingBytes, AudioTrack.WRITE_NON_BLOCKING)
                    if (result < 0) reportWriteFailure(result)
                }
            }
            val bootNs = SystemClock.elapsedRealtimeNanos()
            startupTrace.reset(bootNs)
            traceWindowStartNs = bootNs
            if (frame == 0L) estimator.start(bootNs) else estimator.resumeFrom(frame.toDouble(), bootNs)
            started = !play && !playbackFailed
            if (!play) estimator.pauseAt(frame.toDouble())
            if (play && !playbackFailed) playTrack()
            startupTrace.add(SystemClock.elapsedRealtimeNanos(), "clock.start: frame=$frame, primed ${writeOffsetBytes - startOffsetBytes}B, playing=$streamPlaying")
            streamLock.notifyAll()
        }
    }

    /** Fill the track buffer while stopped so `play()` starts on real data, not silence. */
    private fun primeBuffer() {
        while (writeOffsetBytes < audio.renderedBytes()) {
            val count = minOf(WRITE_CHUNK_BYTES, audio.renderedBytes() - writeOffsetBytes)
            val result = track.write(
                audio.bytes,
                writeOffsetBytes,
                count,
                AudioTrack.WRITE_NON_BLOCKING,
            )
            if (result < 0) reportWriteFailure(result)
            if (result <= 0) break
            writeOffsetBytes += result
        }
    }

    override fun pause() {
        if (!estimator.isPlaying) return
        synchronized(streamLock) {
            estimator.pauseAt(readFrame())
            streamPlaying = false
            track.pause()
            startupTrace.add(SystemClock.elapsedRealtimeNanos(), "clock.pause")
            streamLock.notifyAll()
        }
    }

    override fun resume() {
        if (estimator.isPlaying || released) return
        synchronized(streamLock) {
            if (!started || playbackFailed) return
            val bootNs = SystemClock.elapsedRealtimeNanos()
            estimator.resumeFrom(estimator.frozenFrame, bootNs)
            traceWindowStartNs = bootNs
            cachedRoute = null
            playTrack()
            startupTrace.add(bootNs, "clock.resume: track.play() issued")
            streamLock.notifyAll()
        }
    }

    override fun restart() = start()

    override fun stop() {
        synchronized(streamLock) {
            if (released) return
            streamPlaying = false
            started = false
            cachedRoute = null
            track.pause()
            track.flush()
            track.stop()
            streamStartFrame = 0L
            writeOffsetBytes = 0
            estimator.pauseAt(0.0)
            streamLock.notifyAll()
        }
    }

    /**
     * The output has drained the audio once the device confirms the final frame.
     * Draining the PCM stops neither the AudioTrack nor the estimator's `playing` flag,
     * so gating this on "paused at the end" made it a dead condition: the run kept
     * polling it while unpaused and stopped polling the moment anything paused the
     * clock — a full-combo run could play to the end and never settle.
     */
    override val finished: Boolean
        get() = estimator.reachedEnd

    override fun nowMs(): Double = readFrame() / audio.sampleRate * 1000.0 + offsetMs

    override fun release() {
        synchronized(streamLock) {
            if (released) return
            released = true
            streamPlaying = false
            streamLock.notifyAll()
        }
        writerThread.join(500)
        synchronized(streamLock) {
            track.removeOnRoutingChangedListener(routingListener)
            track.pause()
            track.stop()
            track.release()
        }
    }

    private fun readFrame(): Double {
        val bootNs = SystemClock.elapsedRealtimeNanos()
        // After release() the AudioTrack native pointer is gone; getTimestamp()/
        // getPlaybackHeadPosition() then throw IllegalStateException. The game loop can still
        // read one more frame on the Choreographer callback after exitGame() released the track,
        // so bail onto the pure estimator (no device access) instead of crashing.
        if (released) return estimator.currentFrame(bootNs)
        // Hold streamLock across the device reads so they are mutually exclusive with
        // track.release() in release(); re-check released inside, since it may have flipped
        // between the guard above and acquiring the lock. Reentrant: pause() calls readFrame()
        // while already holding this lock.
        synchronized(streamLock) {
            if (released) return estimator.currentFrame(bootNs)
            var timestampMs = Double.NaN
            var source = ClockSource.WALL
            if (track.getTimestamp(timestamp) && timestamp.nanoTime > 0) {
                val timestampFrame = (streamStartFrame + timestamp.framePosition).toDouble()
                timestampMs = timestampFrame / audio.sampleRate * 1000.0
                val accepted = estimator.offerTimestamp(
                    frame = timestampFrame,
                    timestampNs = timestamp.nanoTime,
                    monoNs = System.nanoTime(),
                    bootNs = bootNs,
                )
                if (accepted) source = ClockSource.TIMESTAMP
            }
            // Always sample the playback head too: it is the one position every device reports
            // and it stops advancing on an underrun, so it is what keeps the clock locked to the
            // audio instead of drifting further behind it every second. The estimator ignores it
            // while a precise AudioTimestamp is still fresh.
            val headFrame = (streamStartFrame + (track.playbackHeadPosition.toLong() and HEAD_MASK)).toDouble()
            val headMoved = estimator.offerHeadPosition(headFrame, bootNs)
            if (source == ClockSource.WALL && headMoved) source = ClockSource.HEAD
            val frame = estimator.currentFrame(bootNs)
            lastSample = RhythmClockSample(
                songMs = frame / audio.sampleRate * 1000.0 + offsetMs,
                headMs = headFrame / audio.sampleRate * 1000.0,
                timestampMs = timestampMs,
                source = source,
            )
            if (bootNs - traceWindowStartNs in 0..TRACE_WINDOW_NS) {
                startupTrace.add(
                    bootNs,
                    "read songMs=%.1f headMs=%.1f ts=%s src=%s".format(
                        Locale.US,
                        lastSample.songMs,
                        lastSample.headMs,
                        if (timestampMs.isNaN()) "none"
                        else String.format(Locale.US, "%.1f", timestampMs),
                        source,
                    ),
                )
            }
            return frame
        }
    }

    /** The startup recorder's text, for the diagnostics export. */
    fun startupTraceText(): String = startupTrace.dump()

    /**
     * The raw clock reading captured by the most recent [nowMs]: what the game clock reported
     * against what the output device actually rendered. Diagnostics only; does not touch the
     * device again, so calling it per frame is free.
     */
    fun diagnosticsSample(): RhythmClockSample = lastSample

    private fun writerLoop() {
        while (true) {
            var wrote = 0
            synchronized(streamLock) {
                // `renderedBytes` rather than `bytes.size`: a streaming MIDI render keeps
                // filling the buffer after playback starts, and writing past the rendered
                // watermark would feed the track silence that can never be un-played.
                while (!released && (!streamPlaying || writeOffsetBytes >= audio.renderedBytes())) {
                    if (!streamPlaying || writeOffsetBytes >= audio.bytes.size) {
                        streamLock.wait()
                    } else {
                        // Caught up with a still-running render: poll for the next chunk.
                        streamLock.wait(2)
                    }
                }
                if (released) return

                val count = minOf(WRITE_CHUNK_BYTES, audio.renderedBytes() - writeOffsetBytes)
                val result = track.write(
                    audio.bytes,
                    writeOffsetBytes,
                    count,
                    AudioTrack.WRITE_NON_BLOCKING,
                )
                if (result > 0) {
                    writeOffsetBytes += result
                    wrote = result
                } else if (result < 0) {
                    reportWriteFailure(result)
                }
            }
            if (wrote == 0) {
                Thread.sleep(2)
            }
        }
    }

    private fun playTrack() {
        try {
            track.play()
            started = true
            streamPlaying = true
        } catch (e: IllegalStateException) {
            Log.e(TAG, "AudioTrack play failed", e)
            playbackFailed = true
        }
    }

    private fun reportWriteFailure(result: Int) {
        Log.e(TAG, "AudioTrack write failed: $result")
        playbackFailed = true
        streamPlaying = false
    }

    private fun createTrack(): AudioTrack {
        val mask = channelMask(audio.channels)
        val minBuffer = AudioTrack.getMinBufferSize(audio.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0) { "AudioTrack params invalid: minBuffer=$minBuffer" }
        return AudioTrack.Builder()
            .setAudioAttributes(RHYTHM_AUDIO_ATTRIBUTES)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(audio.sampleRate)
                    .setChannelMask(mask)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minBuffer * 4, STREAM_BUFFER_MIN_BYTES))
            .build()
    }

    private fun channelMask(channels: Int): Int =
        if (channels >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO

    companion object {
        private const val TAG = "RhythmAudioClock"
        private const val STREAM_BUFFER_MIN_BYTES = 64 * 1024
        private const val WRITE_CHUNK_BYTES = 64 * 1024

        /** `playbackHeadPosition` is an unsigned 32-bit frame count. */
        private const val HEAD_MASK = 0xFFFFFFFFL

        /** How long after start()/resume() per-frame `read` lines are recorded. */
        private const val TRACE_WINDOW_NS = 3_000_000_000L
    }
}
