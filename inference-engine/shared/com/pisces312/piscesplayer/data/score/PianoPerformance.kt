package com.pisces312.piscesplayer.data.score

import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import com.pisces312.piscesplayer.data.rhythm.readPcmBytes
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val RATE = 44100
private const val FFT = 4096
private const val SAMPLES = RATE * 16

internal class PianoPcm(private val file: FileChannel, private val rate: Int, val channels: Int) {
    constructor(file: RandomAccessFile, rate: Int, channels: Int) : this(file.channel, rate, channels)

    init { require(channels in 1..2 && rate > 0) }

    private val sourceFrames = file.size() / (channels * 2)
    val frames = (sourceFrames * RATE + rate - 1) / rate
    private val bytes = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN)
    private val radius = 16
    private val phases by lazy {
        val cutoff = minOf(1.0, RATE.toDouble() / rate)
        Array(1024) { phase ->
            val taps = DoubleArray(radius * 2) { i ->
                val t = i - radius + 1 - phase / 1024.0
                val x = PI * t * cutoff
                (if (x == 0.0) 1.0 else sin(x) / x) * (.5 + .5 * cos(PI * t / radius))
            }
            val sum = taps.sum()
            FloatArray(taps.size) { (taps[it] / sum).toFloat() }
        }
    }

    fun read(start: Long, signals: Array<FloatArray>, check: () -> Unit) {
        signals.forEach { it.fill(0f) }
        var first = maxOf(0L, start)
        val end = minOf(frames, start + SAMPLES)
        while (first < end) {
            check()
            val base = maxOf(0L, first * rate / RATE - radius)
            val count = minOf(sourceFrames - base, bytes.capacity().toLong() / (2 * channels)).toInt()
            file.readPcmBytes(base * channels * 2, bytes.array(), count * channels * 2)
            val limit = if (base + count == sourceFrames) end else minOf(end, (base + count - radius) * RATE / rate)
            while (first < limit) {
                val index = (first * rate / RATE - base).toInt()
                val pos = (first - start).toInt() + FFT / 2
                val taps = if (rate == RATE) null else phases[((first * rate % RATE) * 1024 / RATE).toInt()]
                for (c in signals.indices) {
                    var sample = 0f
                    if (taps == null) sample = bytes.getShort((index * channels + c) * 2).toFloat()
                    else for (i in taps.indices) {
                        val j = index + i - radius + 1
                        if (j in 0 until count) sample += taps[i] * bytes.getShort((j * channels + c) * 2)
                    }
                    signals[c][pos] = sample / 32768f
                }
                first++
            }
        }
    }
}

internal data class PianoInterval(val symbol: Int, val from: Int, val to: Int) {
    val pitch get() = when (symbol) {
        0 -> -64
        1 -> -67
        else -> symbol + 19
    }
}

internal data class PianoEvent(val interval: PianoInterval, val velocity: Int, val start: Double, val end: Double,
                 val onset: Boolean, val offset: Boolean)
