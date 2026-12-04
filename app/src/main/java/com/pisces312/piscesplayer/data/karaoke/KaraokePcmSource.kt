package com.pisces312.piscesplayer.data.karaoke

import com.pisces312.piscesplayer.data.stems.PCM_FRAME_BYTES
import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val KARAOKE_WAV_HEADER_BYTES = 44
private const val MIX_HEADROOM = 0.85f
private const val EDGE_FADE_FRAMES = STEM_SAMPLE_RATE / 100

internal class KaraokePcmSource(
    backing: File,
    private val backingStart: Long,
    val frames: Long,
    secondary: File?,
    private val secondaryStart: Long,
    private val secondaryChannels: Int,
    private val backingGain: () -> Float,
    private val secondaryGain: () -> Float,
) : Closeable {
    private val backingFile: RandomAccessFile
    private val secondaryFile: RandomAccessFile?
    private var backingBuffer = ByteBuffer.allocate(0)
    private var secondaryBuffer = ByteBuffer.allocate(0)

    init {
        require(backingStart >= 0 && frames >= 0 && secondaryStart >= 0)
        require(secondary == null || secondaryChannels == 1 || secondaryChannels == 2)
        backingFile = RandomAccessFile(backing, "r")
        try {
            secondaryFile = secondary?.let { RandomAccessFile(it, "r") }
        } catch (error: Exception) {
            backingFile.close()
            throw error
        }
    }

    @Synchronized
    fun read(position: Long, buffer: ShortArray, frameCount: Int): Int {
        require(position >= 0 && frameCount in 0..buffer.size / 2)
        val count = minOf(frameCount.toLong(), (frames - position).coerceAtLeast(0)).toInt()
        if (count == 0) return 0

        val backingBytes = count * PCM_FRAME_BYTES
        if (backingBuffer.capacity() < backingBytes) {
            backingBuffer = ByteBuffer.allocate(backingBytes).order(ByteOrder.LITTLE_ENDIAN)
        }
        backingFile.seek(KARAOKE_WAV_HEADER_BYTES + (backingStart + position) * PCM_FRAME_BYTES)
        backingFile.readFully(backingBuffer.array(), 0, backingBytes)
        val backingVolume = backingGain()

        val companion = secondaryFile
        if (companion == null) {
            for (sample in 0 until count * 2) {
                buffer[sample] = pcmShort(backingBuffer.getShort(sample * 2) * backingVolume)
            }
            return count
        }

        val secondaryFrameBytes = secondaryChannels * 2
        val mono = secondaryChannels == 1
        val secondaryBytes = count * secondaryFrameBytes
        if (secondaryBuffer.capacity() < secondaryBytes) {
            secondaryBuffer = ByteBuffer.allocate(secondaryBytes).order(ByteOrder.LITTLE_ENDIAN)
        }
        val header = if (mono) 0 else KARAOKE_WAV_HEADER_BYTES
        companion.seek(header + (secondaryStart + position) * secondaryFrameBytes)
        companion.readFully(secondaryBuffer.array(), 0, secondaryBytes)
        val secondaryVolume = secondaryGain()

        for (index in 0 until count) {
            val frame = position + index
            val fade = if (mono) {
                minOf(frame, frames - frame - 1, EDGE_FADE_FRAMES.toLong()).toFloat() / EDGE_FADE_FRAMES
            } else 1f
            val multiplier = MIX_HEADROOM * fade
            val backingOffset = index * PCM_FRAME_BYTES
            val secondaryOffset = index * secondaryFrameBytes
            val left = multiplier * (backingBuffer.getShort(backingOffset) * backingVolume +
                secondaryBuffer.getShort(secondaryOffset) * secondaryVolume)
            val right = multiplier * (backingBuffer.getShort(backingOffset + 2) * backingVolume +
                secondaryBuffer.getShort(secondaryOffset + if (mono) 0 else 2) * secondaryVolume)
            // Use one gain for both channels so a peak cannot shift the stereo image.
            val peak = maxOf(abs(left), abs(right))
            val limit = if (peak > Short.MAX_VALUE) Short.MAX_VALUE / peak else 1f
            buffer[index * 2] = pcmShort(left * limit)
            buffer[index * 2 + 1] = pcmShort(right * limit)
        }
        return count
    }

    @Synchronized
    override fun close() {
        try {
            backingFile.close()
        } finally {
            secondaryFile?.close()
        }
    }

    private fun pcmShort(sample: Float) = sample.roundToInt()
        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
}
