package com.pisces312.piscesplayer.data.game

import java.io.DataInput
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.FileInputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val GAME_SAMPLE_RATE = 44_100
private const val CONTEXT_FRAMES = 3 * GAME_SAMPLE_RATE
private const val WINDOW_FRAMES = 30 * GAME_SAMPLE_RATE
private const val CORE_FRAMES = WINDOW_FRAMES - 2 * CONTEXT_FRAMES
private const val MAX_BENCHMARK_FRAMES = 10 * 60 * GAME_SAMPLE_RATE

internal data class GameNote(val start: Double, val end: Double, val pitch: Int)

internal data class GameWindow(
    val inputStart: Int,
    val inputEnd: Int,
    val coreStart: Int,
    val coreEnd: Int,
)

internal fun gameWindows(frames: Int): List<GameWindow> {
    require(frames > 0)
    if (frames <= WINDOW_FRAMES) return listOf(GameWindow(0, frames, 0, frames))
    return (0 until frames step CORE_FRAMES).map { start ->
        val end = start + minOf(CORE_FRAMES, frames - start)
        GameWindow(maxOf(0, start - CONTEXT_FRAMES), end + minOf(CONTEXT_FRAMES, frames - end), start, end)
    }
}

internal fun stitchGameNotes(notes: MutableList<GameNote>, window: GameWindow, local: List<GameNote>) {
    val offset = window.inputStart / GAME_SAMPLE_RATE.toDouble()
    val coreStart = window.coreStart / GAME_SAMPLE_RATE.toDouble()
    val coreEnd = window.coreEnd / GAME_SAMPLE_RATE.toDouble()
    for (note in local) {
        val absoluteStart = note.start + offset
        val start = maxOf(absoluteStart, coreStart)
        val end = minOf(note.end + offset, coreEnd)
        if (end <= start) continue
        val previous = notes.lastOrNull()
        if (absoluteStart < coreStart && previous?.end == coreStart && previous.pitch == note.pitch) {
            notes[notes.lastIndex] = previous.copy(end = end)
        } else {
            notes += GameNote(start, end, note.pitch)
        }
    }
}

/** Retain the benchmark's exact float samples instead of rounding them to PCM16. */
internal fun readGameWav(input: InputStream, checkCancellation: () -> Unit): FloatArray {
    val stream = DataInputStream(input.buffered())
    val format = stream.readGameWavFormat(checkCancellation) { stream.skipWavBytes(it, checkCancellation) }
    require(format.frames <= MAX_BENCHMARK_FRAMES) { "Expected a WAV of at most 10 minutes" }
    return stream.readGameSamples(format, format.frames, checkCancellation)
}

internal class GameWav private constructor(
    private val input: FileChannel,
    private val stream: DataInputStream,
    private val format: GameWavFormat,
    private val dataOffset: Long,
) : AutoCloseable {
    val frames: Int get() = format.frames

    fun read(start: Int, end: Int, checkCancellation: () -> Unit): FloatArray {
        require(start in 0..end && end <= frames)
        input.position(dataOffset + start.toLong() * format.frameBytes)
        return stream.readGameSamples(format, end - start, checkCancellation)
    }

    override fun close() = input.close()

    companion object {
        fun open(file: File, checkCancellation: () -> Unit): GameWav =
            open(FileInputStream(file).channel, checkCancellation)

        fun open(input: FileChannel, checkCancellation: () -> Unit): GameWav {
            val stream = DataInputStream(Channels.newInputStream(input))
            try {
                val format = stream.readGameWavFormat(checkCancellation) { bytes ->
                    val end = input.position() + bytes
                    if (end > input.size()) throw EOFException("Truncated WAV chunk")
                    input.position(end)
                }
                val dataOffset = input.position()
                if (dataOffset + format.frames.toLong() * format.frameBytes > input.size()) {
                    throw EOFException("Truncated WAV samples")
                }
                return GameWav(input, stream, format, dataOffset)
            } catch (error: Throwable) {
                input.close()
                throw error
            }
        }
    }
}

private data class GameWavFormat(val channels: Int, val bytesPerSample: Int, val frames: Int) {
    val frameBytes get() = channels * bytesPerSample
}

private fun DataInput.readGameWavFormat(checkCancellation: () -> Unit, skip: (Long) -> Unit): GameWavFormat {
    require(readInt() == 0x52494646) { "Expected a RIFF WAV file" }
    readInt()
    require(readInt() == 0x57415645) { "Expected a RIFF WAV file" }
    var channels = 0
    var bytesPerSample = 0
    while (true) {
        checkCancellation()
        val chunk = readInt()
        val size = Integer.toUnsignedLong(Integer.reverseBytes(readInt()))
        when (chunk) {
            0x666D7420 -> {
                require(size >= 16) { "Invalid WAV format chunk" }
                val format = ByteBuffer.wrap(ByteArray(16).also(::readFully)).order(ByteOrder.LITTLE_ENDIAN)
                val encoding = format.short.toInt()
                channels = format.short.toInt()
                val sampleRate = format.int
                format.int
                val blockAlign = format.short.toInt()
                val bits = format.short.toInt()
                require(sampleRate == GAME_SAMPLE_RATE && channels in 1..2 &&
                    ((encoding == 3 && bits == 32) || (encoding == 1 && bits == 16))
                ) { "Expected 44.1 kHz mono or stereo float32/PCM16 WAV" }
                bytesPerSample = bits / 8
                require(blockAlign == channels * bytesPerSample) { "Invalid WAV frame size" }
                skip(size - 16 + size % 2)
            }
            0x64617461 -> {
                val frameBytes = channels * bytesPerSample
                require(frameBytes > 0 && size % frameBytes == 0L && size / frameBytes in 1L..Int.MAX_VALUE) {
                    "Invalid WAV sample count"
                }
                return GameWavFormat(channels, bytesPerSample, (size / frameBytes).toInt())
            }
            else -> skip(size + size % 2)
        }
    }
}

private fun DataInput.readGameSamples(
    format: GameWavFormat,
    frames: Int,
    checkCancellation: () -> Unit,
): FloatArray {
    val output = FloatArray(frames)
    val buffer = ByteBuffer.allocate(4096 * format.frameBytes).order(ByteOrder.LITTLE_ENDIAN)
    for (start in output.indices step 4096) {
        checkCancellation()
        val count = minOf(4096, frames - start)
        readFully(buffer.array(), 0, count * format.frameBytes)
        buffer.rewind()
        repeat(count) { frame ->
            var sum = 0f
            repeat(format.channels) {
                sum += if (format.bytesPerSample == 4) buffer.float else buffer.short / 32768f
            }
            require(sum.isFinite()) { "Invalid WAV sample" }
            output[start + frame] = sum / format.channels
        }
    }
    return output
}

private fun DataInputStream.skipWavBytes(size: Long, checkCancellation: () -> Unit) {
    var remaining = size
    while (remaining > 0) {
        checkCancellation()
        val skipped = skip(minOf(remaining, 1_048_576))
        if (skipped > 0) {
            remaining -= skipped
        } else {
            if (read() == -1) throw EOFException("Truncated WAV chunk")
            remaining--
        }
    }
}
