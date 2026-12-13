package com.pisces312.piscesplayer.data.audio

import androidx.annotation.Keep
import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import com.pisces312.piscesplayer.data.stems.wavHeader
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

internal const val MP3_BLOCK_FRAMES = 4096
internal const val STEM_MP3_KBPS = 128
internal const val KARAOKE_MP3_KBPS = 192
private const val MP3_FRAME_SAMPLES = 1152
private const val MPEG_DECODER_DELAY = 529
private val decoderLock = Any()

internal val mp3StorageAvailable: Boolean by lazy {
    try {
        System.loadLibrary("karaoke_mp3")
        true
    } catch (_: LinkageError) {
        false
    }
}

internal data class StoredMp3(val channels: Int, val codedFrames: Long, val delay: Int, val padding: Int) {
    val frames get() = codedFrames - delay - padding
}

internal fun readStoredMp3(file: File): StoredMp3 {
    val header = ByteArray(192)
    DataInputStream(file.inputStream()).use { it.readFully(header) }
    val data = ByteBuffer.wrap(header)
    val mpeg = data.int
    require(mpeg and 0xfffe0c00.toInt() == 0xfffa0000.toInt())
    val mono = mpeg ushr 6 and 3 == 3
    val hasCrc = mpeg ushr 16 and 1 == 0
    data.position(4 + (if (hasCrc) 2 else 0) + if (mono) 17 else 32)
    require(data.int in setOf(0x58696e67, 0x496e666f)) // Xing or Info
    val fields = data.int
    require(fields and 3 == 3)
    val codedFrames = data.int.toLong() * MP3_FRAME_SAMPLES
    require(data.int.toLong() == file.length())
    if (fields and 4 != 0) data.position(data.position() + 100)
    if (fields and 8 != 0) data.int
    data.position(data.position() + 21)
    val trims = ((data.get().toInt() and 255) shl 16) or (data.short.toInt() and 65535)
    val result = StoredMp3(if (mono) 1 else 2, codedFrames, trims ushr 12, trims and 4095)
    require(result.frames in 1..1_073_741_814 && result.padding >= MPEG_DECODER_DELAY)
    return result
}

internal fun writeStoredMp3(
    file: File,
    channels: Int,
    bitrate: Int,
    abr: Boolean,
    frames: Long,
    check: () -> Unit,
    read: (Long, ShortArray, Int) -> Int,
) {
    check(mp3StorageAvailable) { "MP3 codec unavailable" }
    require(channels in 1..2 && frames in 1..1_073_741_814)
    val encoder = Mp3Native.open(STEM_SAMPLE_RATE, bitrate, channels, abr)
    check(encoder != 0L)
    try {
        val bytes = ByteArray(MP3_BLOCK_FRAMES * 5 / 4 + 7200)
        val samples = ShortArray(MP3_BLOCK_FRAMES * channels)
        RandomAccessFile(file, "rw").use { output ->
            output.setLength(0)
            var position = 0L
            while (position < frames) {
                check()
                val wanted = minOf(MP3_BLOCK_FRAMES.toLong(), frames - position).toInt()
                val count = read(position, samples, wanted)
                check(count in 1..wanted)
                val written = Mp3Native.encode(encoder, samples, count, bytes)
                check(written in 0..bytes.size)
                output.write(bytes, 0, written)
                position += count
            }
            val written = Mp3Native.flush(encoder, bytes)
            check(written in 0..bytes.size)
            output.write(bytes, 0, written)
            val tag = Mp3Native.tag(encoder, bytes)
            check(tag in 1..bytes.size && tag <= output.length())
            output.seek(0)
            output.write(bytes, 0, tag)
            output.fd.sync()
        }
    } finally {
        Mp3Native.close(encoder)
    }
}

internal fun encodePcmMp3(
    source: File,
    destination: File,
    offset: Long,
    channels: Int,
    frames: Long,
    bitrate: Int,
    check: () -> Unit,
) {
    val bytes = ByteBuffer.allocate(MP3_BLOCK_FRAMES * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
    RandomAccessFile(source, "r").use { input ->
        input.seek(offset)
        writeStoredMp3(destination, channels, bitrate, abr = true, frames, check) { _, samples, count ->
            input.readFully(bytes.array(), 0, count * channels * 2)
            bytes.asShortBuffer().get(samples, 0, count * channels)
            count
        }
    }
    decodeStoredMp3(destination, frames, channels, null, check)
}

internal fun decodeStoredMp3(file: File, frames: Long, channels: Int, output: OutputStream?, check: () -> Unit) {
    check(mp3StorageAvailable) { "MP3 codec unavailable" }
    val info = readStoredMp3(file)
    require(info.channels == channels && info.frames == frames)
    val decoder = synchronized(decoderLock) { Mp3Native.decoderOpen() }
    check(decoder != 0L)
    try {
        var decoded = 0L
        var written = 0L
        val bytes = ByteArray(MP3_BLOCK_FRAMES)
        val pcm = ShortArray(MP3_FRAME_SAMPLES * channels)
        val pcmBytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        val audibleStart = info.delay.toLong() + MPEG_DECODER_DELAY
        val audibleEnd = audibleStart + frames
        fun consume(count: Int) {
            require(count >= 0 && decoded + count <= info.codedFrames)
            if (count > 0) {
                val start = maxOf(decoded, audibleStart)
                val end = minOf(decoded + count, audibleEnd)
                if (end > start) {
                    val samples = (end - start).toInt() * channels
                    if (output != null) {
                        val offset = (start - decoded).toInt() * channels
                        pcmBytes.asShortBuffer().put(pcm, offset, samples)
                        output.write(pcmBytes.array(), 0, samples * 2)
                    }
                    written += end - start
                }
                decoded += count
            }
        }
        // HIP's one-frame decoder uses a shared scratch buffer.
        fun decode(count: Int) = synchronized(decoderLock) { Mp3Native.decode(decoder, bytes, count, channels, pcm) }
        file.inputStream().buffered().use { input ->
            while (true) {
                check()
                val size = input.read(bytes)
                if (size < 0) break
                consume(decode(size))
                var empty = 0
                // Skipping the Xing frame and parsing the first MPEG header can both return zero.
                do {
                    check()
                    val count = decode(0)
                    consume(count)
                    empty = if (count > 0) 0 else empty + 1
                } while (empty < 2)
            }
        }
        require(decoded == info.codedFrames && written == frames) { "Incomplete MP3 decode ($decoded/$written)" }
    } finally {
        Mp3Native.decoderClose(decoder)
    }
}

internal fun materializePcm(source: File, target: File, frames: Long, channels: Int, wav: Boolean, check: () -> Unit): File {
    if (source.extension != "mp3") return source
    target.outputStream().buffered().use {
        if (wav) {
            require(channels == 2)
            it.write(wavHeader(frames))
        }
        decodeStoredMp3(source, frames, channels, it, check)
    }
    return target
}

internal fun audioFileSha256(file: File, check: () -> Unit): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
            check()
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

@Keep
private object Mp3Native {
    external fun open(sampleRate: Int, bitRate: Int, channels: Int, abr: Boolean): Long
    external fun encode(encoder: Long, pcm: ShortArray, frames: Int, output: ByteArray): Int
    external fun flush(encoder: Long, output: ByteArray): Int
    external fun tag(encoder: Long, output: ByteArray): Int
    external fun close(encoder: Long)
    external fun decoderOpen(): Long
    external fun decode(decoder: Long, bytes: ByteArray, size: Int, channels: Int, output: ShortArray): Int
    external fun decoderClose(decoder: Long)
}
