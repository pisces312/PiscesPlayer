package com.pisces312.piscesplayer.data.rhythm

import java.io.File
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal fun FileChannel.readPcmBytes(offset: Long, bytes: ByteArray, count: Int) {
    val target = ByteBuffer.wrap(bytes, 0, count)
    position(offset)
    while (target.hasRemaining()) if (read(target) < 0) throw EOFException("Truncated PCM")
}

internal data class RhythmPcmFile(val file: File, val sampleRate: Int, val channels: Int) {
    val frames: Long get() = file.length() / (channels * 2)
}

/**
 * Progressive-fill state of a streaming decode ([RhythmPcmDecoder.decodeStreaming]).
 *
 * The owning [RhythmPcmAudio.bytes] is preallocated at full size and filled by a background
 * render thread; readers must stay at or below [readyBytes]. Completion (success or failure)
 * publishes the whole buffer so a consumer never waits on bytes that will never come.
 */
class RhythmPcmFill {
    private val lock = Object()

    /** Bytes of the buffer that currently hold rendered audio. */
    @Volatile
    var readyBytes: Int = 0
        private set

    @Volatile
    var done: Boolean = false
        private set

    /** Set when the render died mid-way; the tail past the failure point is silence. */
    @Volatile
    var failure: Exception? = null
        private set

    @Volatile
    var cancelled: Boolean = false

    /** Publish newly rendered bytes and wake readers. */
    fun publish(ready: Int) {
        synchronized(lock) {
            readyBytes = ready
            lock.notifyAll()
        }
    }

    /** Mark the render finished ([error] = null on success) and wake readers. */
    fun complete(error: Exception?) {
        synchronized(lock) {
            failure = error
            done = true
            lock.notifyAll()
        }
    }

    /** Block until at least [minBytes] are rendered or the render finished. */
    fun await(minBytes: Int) {
        synchronized(lock) {
            while (!done && readyBytes < minBytes) lock.wait()
        }
    }

    /** Ask the render thread to stop early (screen exit). */
    fun cancel() {
        cancelled = true
    }
}

/** Decoded PCM audio (16-bit little-endian interleaved). */
data class RhythmPcmAudio(
    val bytes: ByteArray,
    val sampleRate: Int,
    val channels: Int,
    /**
     * Effective frame count when [bytes] carries trailing capacity slack (streaming MIDI
     * render); -1 derives it from the buffer size as usual.
     */
    val frameCount: Long = -1L,
    /** Non-null while a background render is still filling [bytes]; null = complete. */
    val fill: RhythmPcmFill? = null,
) {
    val frames: Long
        get() = if (frameCount >= 0) frameCount else bytes.size.toLong() / 2 / channels

    val durationMs: Double get() = frames * 1000.0 / sampleRate

    /**
     * Bytes of [bytes] that may be consumed right now. While a render is running this is its
     * watermark; once it completes (success or failure) the whole buffer is consumable — the
     * tail past a failure point is silence and must still drain so playback can end cleanly.
     */
    fun renderedBytes(): Int {
        val fill = fill ?: return bytes.size
        return if (fill.done) bytes.size else fill.readyBytes
    }

    /** Block until at least [minBytes] (clamped to the buffer) are rendered; no-op when complete. */
    fun awaitRendered(minBytes: Int) {
        fill?.await(minOf(minBytes, bytes.size))
    }

    override fun equals(other: Any?): Boolean =
        other is RhythmPcmAudio &&
            other.sampleRate == sampleRate &&
            other.channels == channels &&
            other.bytes.contentEquals(bytes)

    override fun hashCode(): Int = bytes.contentHashCode() * 31 + sampleRate

    /**
     * AudioTrack is opened as mono/stereo only, so surround sources must be folded
     * down here; otherwise the interleaved data plays at the wrong speed.
     */
    /** Mono floats in [-1, 1] for spectrum analysis; matches `ffmpeg -ac 1` downmixing. */
    fun toMonoFloat(checkCancellation: () -> Unit = {}): FloatArray {
        checkCancellation()
        val frameCount = frames.toInt()
        val output = FloatArray(frameCount)
        val scale = 1f / (channels * 32768f)
        var source = 0
        for (frame in 0 until frameCount) {
            if (frame % 16_384 == 0) checkCancellation()
            var sum = 0
            for (channel in 0 until channels) {
                val low = bytes[source].toInt() and 0xFF
                val high = bytes[source + 1].toInt()
                sum += ((high shl 8) or low).toShort()
                source += 2
            }
            output[frame] = sum * scale
        }
        return output
    }

    fun downmixToStereo(checkCancellation: () -> Unit = {}): RhythmPcmAudio {
        if (channels <= 2) return this
        val frameCount = frames.toInt()
        val out = ByteArray(frameCount * 4)
        var src = 0
        var dst = 0
        repeat(frameCount) { frame ->
            if (frame % 16_384 == 0) checkCancellation()
            out[dst] = bytes[src]
            out[dst + 1] = bytes[src + 1]
            out[dst + 2] = bytes[src + 2]
            out[dst + 3] = bytes[src + 3]
            dst += 4
            src += 2 * channels
        }
        return RhythmPcmAudio(out, sampleRate, 2)
    }
}
