package com.pisces312.piscesplayer.data.karaoke

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import com.pisces312.piscesplayer.data.stems.putSample
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

private const val ALIGNMENT_WINDOW_NANOS = 400_000_000L

internal class UnsupportedKaraokeInput : IOException("Input route is unavailable for synchronized recording")

internal class KaraokeCapture {
    @Volatile var outputClock: KaraokePlaybackClock? = null
    @Volatile var isAligning = true
    val end = AtomicReference<End?>(null)

    data class End(val timeNanos: Long, val interrupted: Boolean, val lastBackingPositionMs: Long?)

    fun stop(interrupted: Boolean, timeNanos: Long = System.nanoTime(), lastBackingPositionMs: Long? = null) {
        end.compareAndSet(null, End(timeNanos, interrupted, lastBackingPositionMs))
    }
}

internal data class KaraokeVoice(
    val playbackClock: KaraokePlaybackClock,
    val startNanos: Long,
    val frames: Long,
)

@SuppressLint("MissingPermission")
internal fun captureKaraokeVoice(
    output: File,
    capture: KaraokeCapture,
    checkCancellation: () -> Unit,
    onMicrophoneStarted: () -> Unit = {},
    onStarted: () -> Unit,
): KaraokeVoice {
    val frameCount = STEM_SAMPLE_RATE / 50
    val minBuffer = AudioRecord.getMinBufferSize(
        STEM_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
    )
    check(minBuffer > 0) { "PCM capture is unavailable" }
    val recorder = AudioRecord.Builder()
        .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        .setAudioFormat(
            AudioFormat.Builder()
                .setSampleRate(STEM_SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build(),
        )
        .setBufferSizeInBytes(maxOf(minBuffer, frameCount * 16))
        .build()
    try {
        check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Microphone failed to initialize" }
        val micSamples = ShortArray(frameCount)
        val bytes = ByteArray(frameCount * 2)
        val timestamp = AudioTimestamp()
        var route: Int? = null
        var clock: KaraokePlaybackClock? = null
        var startNanos: Long? = null
        var alignmentDeadline = Long.MAX_VALUE
        var frames = 0L
        output.outputStream().buffered().use { stream ->
            check(capture.end.get() == null) { "Recording was stopped before it started" }
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone failed to start" }
            onMicrophoneStarted()
            val deadline = System.nanoTime() + 1_000_000_000L
            while (capture.end.get() == null) {
                checkCancellation()
                val blockStarted = System.nanoTime()
                val count = recorder.read(micSamples, 0, micSamples.size, AudioRecord.READ_BLOCKING)
                val device = recorder.routedDevice
                if (count < 0 || recorder.activeRecordingConfiguration?.isClientSilenced == true ||
                    (route != null && device?.id != route)
                ) {
                    capture.stop(interrupted = true, timeNanos = blockStarted)
                    break
                }
                if (route == null && device != null) {
                    when (device.type) {
                        AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
                        AudioDeviceInfo.TYPE_USB_ACCESSORY -> route = device.id
                        else -> throw UnsupportedKaraokeInput()
                    }
                }
                val observedAt = System.nanoTime()
                if (route == null && observedAt >= deadline) throw UnsupportedKaraokeInput()
                if (startNanos == null) {
                    if (recorder.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS &&
                        timestamp.framePosition > 0 && timestamp.nanoTime > 0 &&
                        abs(timestamp.nanoTime - observedAt) < 150_000_000L
                    ) {
                        startNanos = karaokeCaptureStart(timestamp.nanoTime, timestamp.framePosition)
                        alignmentDeadline = observedAt + ALIGNMENT_WINDOW_NANOS
                    } else if (observedAt >= deadline) {
                        throw IOException("No synchronized microphone timestamp")
                    }
                }
                if (clock == null && route != null && observedAt >= alignmentDeadline) {
                    clock = capture.outputClock
                    check(clock != null || observedAt < deadline) { "No advancing playback clock" }
                    if (clock != null) {
                        capture.isAligning = false
                        onStarted()
                    }
                }
                for (index in 0 until count) putSample(bytes, index * 2, micSamples[index].toInt())
                stream.write(bytes, 0, count * 2)
                frames += count
            }
        }
        if (route == null) throw UnsupportedKaraokeInput()
        return KaraokeVoice(
            checkNotNull(capture.outputClock) { "No advancing playback clock" },
            checkNotNull(startNanos) { "No aligned microphone frames" },
            frames,
        )
    } finally {
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } finally {
            recorder.release()
        }
    }
}
