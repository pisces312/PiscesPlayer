package com.pisces312.piscesplayer.data.karaoke

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRouting
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import com.pisces312.piscesplayer.data.stems.PCM_FRAME_BYTES
import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException

private const val BLOCK_FRAMES = STEM_SAMPLE_RATE / 100
private const val NANOS_PER_SECOND = 1_000_000_000L
private const val TIMESTAMP_AGE_NANOS = 300_000_000L
private const val OUTPUT_STALL_NANOS = 2_000_000_000L

@MainThread
internal class KaraokeOutput(
    context: Context,
    private val scope: CoroutineScope,
    private val source: KaraokePcmSource,
    private val onEnd: () -> Unit,
    private val onInterrupted: () -> Unit,
) : Closeable {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change ->
            if (change < 0 && isPlaying) finish(interrupted = true)
        }, handler)
        .build()
    private val trackLock = Any()
    private var track: AudioTrack? = null
    private var stream: Job? = null
    private var hasFocus = false
    private var closed = false
    private var firstFrame = 0L
    private var routeIds = emptySet<Int>()
    private val routingListener = AudioRouting.OnRoutingChangedListener { changed ->
        val audio = track
        if (audio != null && changed === audio && started && observeRoute(audio)) finish(interrupted = true)
    }
    private var started = false
    private val timestamp = AudioTimestamp()
    private var timestampFrame = 0L
    private var timestampNanos = 0L
    private var timestampAdvanced = false

    var position = 0L
        private set
    val isPlaying: Boolean get() = track != null
    var canRecord = false
        private set

    fun clock(): KaraokePlaybackClock? {
        if (!started || !timestampAdvanced || System.nanoTime() - timestampNanos !in 0..TIMESTAMP_AGE_NANOS) {
            return null
        }
        val positionNanos = (firstFrame + timestampFrame) * NANOS_PER_SECOND / STEM_SAMPLE_RATE
        return KaraokePlaybackClock(positionNanos / 1_000_000L, timestampNanos - positionNanos % 1_000_000L)
    }

    fun start(frame: Long): Boolean {
        if (closed || track != null || frame !in 0 until source.frames) return false
        firstFrame = frame
        position = frame
        try {
            if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                close()
                return false
            }
            hasFocus = true
            val audio = createTrack()
            synchronized(trackLock) { track = audio }
            check(audio.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack did not initialize" }
            audio.addOnRoutingChangedListener(routingListener, handler)
            stream = scope.launch(Dispatchers.Main.immediate) { play(audio) }
            return true
        } catch (_: RuntimeException) {
            close()
            return false
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        stream?.cancel()
        stream = null
        started = false
        canRecord = false
        synchronized(trackLock) {
            val audio = track
            track = null
            if (audio != null) {
                runCatching { audio.removeOnRoutingChangedListener(routingListener) }
                runCatching { audio.pause() }
                runCatching { audio.release() }
            }
        }
        if (hasFocus) {
            hasFocus = false
            runCatching { manager.abandonAudioFocusRequest(focus) }
        }
        runCatching { source.close() }
    }

    private suspend fun play(audio: AudioTrack) {
        try {
            val writer = PcmWriter(audio, firstFrame)
            withContext(Dispatchers.IO) {
                // Prime before play(), also for a seek close to the end of the song.
                while (writer.writeAvailable()) ensureActive()
            }
            audio.play()
            started = true
            val initialUnderruns = audio.underrunCount
            coroutineScope {
                val feeder = launch(Dispatchers.IO) {
                    while (isActive) {
                        if (!writer.writeAvailable()) delay(4)
                    }
                }
                var lastMovement = System.nanoTime()
                while (true) {
                    val now = System.nanoTime()
                    if (observeRoute(audio) || audio.underrunCount > initialUnderruns) {
                        finish(interrupted = true)
                        break
                    }
                    val next = observePosition(audio, now)
                    if (next > position) {
                        position = next
                        lastMovement = now
                    }
                    if (position >= source.frames) {
                        finish(interrupted = false)
                        break
                    }
                    if (now - lastMovement > OUTPUT_STALL_NANOS) {
                        finish(interrupted = true)
                        break
                    }
                    delay(15)
                }
                feeder.cancel()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            finish(interrupted = true)
        } finally {
            close()
        }
    }

    private fun finish(interrupted: Boolean) {
        if (closed) return
        close()
        if (interrupted) onInterrupted() else onEnd()
    }

    private fun observeRoute(audio: AudioTrack): Boolean {
        val devices = if (Build.VERSION.SDK_INT >= 36) audio.routedDevices else listOfNotNull(audio.routedDevice)
        val next = devices.mapTo(mutableSetOf()) { it.id }
        if (routeIds.isNotEmpty() && routeIds != next) return true
        routeIds = next
        canRecord = devices.isNotEmpty() && devices.all { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> true
                else -> false
            }
        }
        return false
    }

    private fun observePosition(audio: AudioTrack, now: Long): Long {
        if (audio.getTimestamp(timestamp) && timestamp.framePosition > timestampFrame &&
            timestamp.nanoTime > timestampNanos && now - timestamp.nanoTime in 0..TIMESTAMP_AGE_NANOS
        ) {
            timestampAdvanced = timestampNanos != 0L
            timestampFrame = timestamp.framePosition
            timestampNanos = timestamp.nanoTime
        }
        val head = audio.playbackHeadPosition.toLong() and 0xffffffffL
        val age = now - timestampNanos
        val elapsed = if (timestampAdvanced && age in 0..TIMESTAMP_AGE_NANOS) {
            minOf(head, timestampFrame + age * STEM_SAMPLE_RATE / NANOS_PER_SECOND)
        } else head
        return (firstFrame + elapsed).coerceAtMost(source.frames)
    }

    private fun createTrack(): AudioTrack {
        val minimum = AudioTrack.getMinBufferSize(
            STEM_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minimum > 0) { "PCM playback is unavailable" }
        return AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(STEM_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minimum * 2, BLOCK_FRAMES * PCM_FRAME_BYTES * 8))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private inner class PcmWriter(private val audio: AudioTrack, private var next: Long) {
        private val samples = ShortArray(BLOCK_FRAMES * 2)
        private var offset = 0
        private var limit = 0
        private var padding = false

        fun writeAvailable(): Boolean {
            if (offset == limit) {
                if (!padding) {
                    val frames = source.read(next, samples, BLOCK_FRAMES)
                    next += frames
                    limit = frames * 2
                    if (frames == 0) {
                        // Keep the track fed until its clock has presented the last song frame.
                        samples.fill(0)
                        padding = true
                    }
                }
                if (padding) limit = samples.size
                offset = 0
            }
            val count = synchronized(trackLock) {
                if (track !== audio) throw CancellationException()
                audio.write(samples, offset, limit - offset, AudioTrack.WRITE_NON_BLOCKING)
            }
            if (count < 0) throw IOException("AudioTrack write failed ($count)")
            offset += count
            return count > 0
        }
    }
}
