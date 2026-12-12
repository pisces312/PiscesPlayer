/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work, adapted in 2026 from the author's local RhythmChartLab prototype
 * (MediaExtractor + MediaCodec one-shot PCM decode).
 */
package com.pisces312.piscesplayer.data.rhythm

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteOrder
import kotlin.math.roundToInt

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

/**
 * Compressed audio -> PCM one-shot decode.
 *
 * MVP trade-off: decode the whole song into memory (~40MB per 5 minutes stereo
 * 44.1kHz) to keep a low-latency AudioTrack and a reliable output frame clock.
 * Streaming decode is a later performance milestone.
 */
object RhythmPcmDecoder {
    class DecodeException(message: String, cause: Throwable? = null) : IOException(message, cause)

    private const val SCHEME_PISCESMIDI = "piscesmidi"

    /**
     * One-shot decode for gameplay.
     *
     * [mimeType] is the song's declared mime (nullable); MIDI is not decodable through
     * MediaExtractor, so MIDI uris (by mime, extension or the `piscesmidi` scheme of the
     * built-in classical library) branch into [RhythmMidiPcmRenderer], which renders the
     * file through the same Media3/Sonivox engine the main player uses.
     */
    fun decode(
        context: Context,
        uri: Uri,
        mimeType: String? = null,
        checkCancellation: () -> Unit = {},
    ): RhythmPcmAudio {
        checkCancellation()
        if (isMidi(uri, mimeType)) return decodeMidi(context, uri)
        val output = ByteArrayOutputStream()
        val (rate, channels) = decodeAudio(context, uri, output, pcm16 = false, checkCancellation)
        val bytes = output.toByteArray()
        if (bytes.isEmpty()) throw DecodeException("Audio decode produced no data")
        return RhythmPcmAudio(bytes, rate, channels).downmixToStereo(checkCancellation)
    }

    internal fun decodeToFile(
        context: Context,
        uri: Uri,
        mimeType: String?,
        outputFile: File,
        checkCancellation: () -> Unit,
    ): RhythmPcmFile {
        require(!isMidi(uri, mimeType))
        val (rate, channels) = outputFile.outputStream().buffered().use { output ->
            decodeAudio(context, uri, output, pcm16 = true, checkCancellation)
        }
        if (channels <= 0 || rate <= 0 || outputFile.length() == 0L || outputFile.length() % (channels * 2) != 0L) {
            throw DecodeException("Audio decode produced invalid PCM")
        }
        return RhythmPcmFile(outputFile, rate, channels)
    }

    internal fun decodeClip(
        context: Context,
        uri: Uri,
        mimeType: String?,
        startMs: Long,
        durationMs: Long,
        checkCancellation: () -> Unit,
    ): RhythmPcmAudio {
        require(!isMidi(uri, mimeType))
        val output = ByteArrayOutputStream()
        val clip = AudioClip(startMs * 1_000, (startMs + durationMs) * 1_000)
        val (rate, channels) = decodeAudio(context, uri, output, pcm16 = true, checkCancellation, clip)
        return RhythmPcmAudio(output.toByteArray(), rate, channels)
    }

    private data class AudioClip(val startUs: Long, val endUs: Long)

    private fun decodeAudio(
        context: Context,
        uri: Uri,
        output: OutputStream,
        pcm16: Boolean,
        checkCancellation: () -> Unit,
        clip: AudioClip? = null,
    ): Pair<Int, Int> {
        checkCancellation()
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
        } catch (e: Exception) {
            extractor.release()
            throw DecodeException("Unable to open the song for gameplay: ${e.message}", e)
        }
        try {
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = candidate
                    break
                }
            }
            val audioFormat = format ?: throw DecodeException("The song has no audio track")
            extractor.selectTrack(trackIndex)
            val clipTimestamps = clip?.let {
                val originUs = extractor.sampleTime.coerceAtLeast(0L)
                AudioClip(originUs + it.startUs, originUs + it.endUs).also { range ->
                    // Decode a short lead-in for formats with a bit reservoir.
                    extractor.seekTo((range.startUs - 100_000).coerceAtLeast(originUs), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }
            }
            val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
            val decoder = MediaCodec.createDecoderByType(mime)
            try {
                if (pcm16) audioFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                decoder.configure(audioFormat, null, null, 0)
                decoder.start()
                return drain(decoder, extractor, output, pcm16, checkCancellation, clipTimestamps)
            } finally {
                decoder.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun isMidi(uri: Uri, mimeType: String?): Boolean {
        if (mimeType?.contains("midi", ignoreCase = true) == true) return true
        val last = uri.lastPathSegment ?: return uri.scheme == SCHEME_PISCESMIDI
        return last.endsWith(".mid", ignoreCase = true) ||
            last.endsWith(".midi", ignoreCase = true) ||
            uri.scheme == SCHEME_PISCESMIDI
    }

    /**
     * Streaming decode for the game start path.
     *
     * MIDI synthesis is the slow half of a game start (the whole song is software-rendered,
     * roughly 10x real time), so [RhythmMidiPcmRenderer.renderStreaming] runs it on a
     * background thread and this returns once [minReadyMs] of PCM is buffered — the clock
     * then streams from the buffer while the render keeps filling it (see [RhythmPcmFill]).
     * The MediaCodec path stays one-shot (hardware decode, seconds at most).
     */
    @OptIn(UnstableApi::class)
    fun decodeStreaming(
        context: Context,
        uri: Uri,
        mimeType: String? = null,
        minReadyMs: Long = 8_000,
    ): RhythmPcmAudio {
        if (!isMidi(uri, mimeType)) return decode(context, uri, mimeType)
        val audio = try {
            RhythmMidiPcmRenderer.renderStreaming(context, readMidiBytes(context, uri))
        } catch (e: DecodeException) {
            throw e
        } catch (e: Exception) {
            throw DecodeException("MIDI render failed: ${e.message}", e)
        }
        val fill = audio.fill!!
        audio.awaitRendered((minReadyMs * audio.sampleRate * audio.channels * 2 / 1000).toInt())
        if (fill.readyBytes == 0) {
            fill.failure?.let { throw DecodeException("MIDI render failed: ${it.message}", it) }
            throw DecodeException("MIDI render produced no audio")
        }
        return audio
    }

    @OptIn(UnstableApi::class)
    private fun decodeMidi(context: Context, uri: Uri): RhythmPcmAudio {
        val bytes = readMidiBytes(context, uri)
        try {
            return RhythmMidiPcmRenderer.render(context, bytes)
        } catch (e: DecodeException) {
            throw e
        } catch (e: Exception) {
            throw DecodeException("MIDI render failed: ${e.message}", e)
        }
    }

    /** Resolve a MIDI uri (including the `piscesmidi` built-in scheme) to file bytes. */
    private fun readMidiBytes(context: Context, uri: Uri): ByteArray {
        // Built-in classical library: piscesmidi://<songId> -> extracted file
        // (same resolution as DualPlayerEngine's ResolvingDataSource).
        val resolved = if (uri.scheme == SCHEME_PISCESMIDI) {
            val id = uri.authority ?: uri.lastPathSegment
            val file = id?.toLongOrNull()?.let { java.io.File(context.filesDir, "classical/$it.mid") }
            if (file == null || !file.isFile) {
                throw DecodeException("Built-in MIDI not extracted yet: $uri")
            }
            Uri.fromFile(file)
        } else {
            uri
        }
        return try {
            when (resolved.scheme) {
                "content" -> context.contentResolver.openInputStream(resolved)?.use { it.readBytes() }
                else -> resolved.path?.let { java.io.File(it).readBytes() }
            }
        } catch (e: Exception) {
            throw DecodeException("Unable to read the MIDI file: ${e.message}", e)
        } ?: throw DecodeException("Unable to read the MIDI file")
    }

    private fun drain(
        decoder: MediaCodec,
        extractor: MediaExtractor,
        output: OutputStream,
        pcm16: Boolean,
        checkCancellation: () -> Unit,
        clip: AudioClip?,
    ): Pair<Int, Int> {
        val chunk = ByteArray(16_384)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var sampleRate = 44100
        var channels = 2
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var emitted = false
        try {
            while (!outputDone) {
                checkCancellation()
                if (!inputDone) {
                    val inIndex = decoder.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buffer = decoder.getInputBuffer(inIndex)!!
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex >= 0 -> {
                        val buffer = decoder.getOutputBuffer(outIndex)!!
                        if (info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            if (clip != null) {
                                val frameBytes = channels * if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                                val frames = info.size / frameBytes
                                fun frameAt(timeUs: Long) =
                                    (((timeUs - info.presentationTimeUs) * sampleRate + 999_999) / 1_000_000)
                                        .coerceIn(0L, frames.toLong()).toInt()
                                buffer.limit(info.offset + frameAt(clip.endUs) * frameBytes)
                                buffer.position(info.offset + frameAt(clip.startUs) * frameBytes)
                                outputDone = info.presentationTimeUs + frames * 1_000_000L / sampleRate >= clip.endUs
                            }
                            if (pcm16 && encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                buffer.order(ByteOrder.LITTLE_ENDIAN)
                                var size = 0
                                while (buffer.remaining() >= 4) {
                                    val sample = (buffer.float.coerceIn(-1f, 1f) * 32768f).roundToInt().coerceIn(-32768, 32767)
                                    chunk[size++] = sample.toByte()
                                    chunk[size++] = (sample shr 8).toByte()
                                    if (size == chunk.size) {
                                        output.write(chunk)
                                        size = 0
                                    }
                                }
                                output.write(chunk, 0, size)
                            } else {
                                while (buffer.hasRemaining()) {
                                    val count = minOf(buffer.remaining(), chunk.size)
                                    buffer.get(chunk, 0, count)
                                    output.write(chunk, 0, count)
                                }
                            }
                            emitted = true
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val decoded = decoder.outputFormat
                        val newRate = decoded.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        val newChannels = decoded.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (pcm16 && emitted && (newRate != sampleRate || newChannels != channels)) {
                            throw DecodeException("The audio format changed during decode")
                        }
                        sampleRate = newRate
                        channels = newChannels
                        encoding = decoded.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        if (pcm16 && encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT) {
                            throw DecodeException("Unsupported decoded PCM encoding: $encoding")
                        }
                    }
                }
            }
        } finally {
            decoder.stop()
        }
        return sampleRate to channels
    }
}
