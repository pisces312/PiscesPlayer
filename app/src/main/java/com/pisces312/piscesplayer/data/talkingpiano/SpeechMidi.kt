package com.pisces312.piscesplayer.data.talkingpiano

import io.github.pisces312.rhythm.RealFft
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class SpeechMidiNote(val pitch: Int, val velocity: Int, val startMs: Int, val endMs: Int)

internal object SpeechMidi {
    const val SAMPLE_RATE = 16_000
    const val MAX_SECONDS = 30
    private const val FFT_SIZE = 4096
    private const val WINDOW = 768 // 48 ms
    private const val HOP_MS = 16
    private const val HOP = SAMPLE_RATE * HOP_MS / 1000
    private const val LOW_PITCH = 33
    private const val PITCH_COUNT = 76
    private const val VOICE_LIMIT = 20
    private const val ACOUSTIC_GRAND_PIANO = 0

    fun analyze(pcm: FloatArray, checkCancellation: () -> Unit = {}): List<SpeechMidiNote> {
        val frames = (pcm.size + HOP - 1) / HOP
        val durationMs = ceil(pcm.size * 1000.0 / SAMPLE_RATE).toInt()
        val strengths = FloatArray(frames * PITCH_COUNT)
        val window = FloatArray(FFT_SIZE) { i ->
            if (i < WINDOW) (0.5 - 0.5 * cos(2 * PI * i / (WINDOW - 1))).toFloat() else 0f
        }
        val padded = FloatArray(pcm.size + FFT_SIZE + WINDOW)
        pcm.copyInto(padded, (WINDOW - HOP) / 2)
        val fft = RealFft(FFT_SIZE)
        val spectrum = FloatArray(FFT_SIZE / 2 + 1)
        var reference = 0f

        for (frame in 0 until frames) {
            checkCancellation()
            fft.magnitude(padded, frame * HOP, window, spectrum)
            for (bin in 13 until 1160) {
                val peak = spectrum[bin]
                if (peak <= spectrum[bin - 1] || peak <= spectrum[bin + 1]) continue
                val left = ln(spectrum[bin - 1].toDouble().coerceAtLeast(1e-12))
                val center = ln(peak.toDouble().coerceAtLeast(1e-12))
                val right = ln(spectrum[bin + 1].toDouble().coerceAtLeast(1e-12))
                val offset = 0.5 * (left - right) / (left - 2 * center + right).coerceAtMost(-1e-9)
                val frequency = (bin + offset) * SAMPLE_RATE / FFT_SIZE
                val key = (69 + 12 * log2(frequency / 440)).roundToInt() - LOW_PITCH
                if (key !in 0 until PITCH_COUNT) continue
                val strength = (peak * (frequency / 220).pow(0.38).coerceIn(0.55, 2.9)).toFloat()
                val index = frame * PITCH_COUNT + key
                strengths[index] = maxOf(strengths[index], strength)
                reference = maxOf(reference, strength)
            }
        }
        if (reference <= 1e-7f) return emptyList()

        val notes = mutableListOf<SpeechMidiNote>()
        val started = IntArray(PITCH_COUNT)
        val held = IntArray(PITCH_COUNT)
        val velocity = IntArray(PITCH_COUNT)
        for (frame in 0..frames) {
            checkCancellation()
            val time = minOf(frame * HOP_MS, durationMs)
            velocity.fill(0)
            if (time < durationMs) {
                val base = frame * PITCH_COUNT
                val candidates = (0 until PITCH_COUNT)
                    .filter { strengths[base + it] >= reference * 0.006f }
                    .sortedByDescending { strengths[base + it] }
                val floor = candidates.firstOrNull()?.let { strengths[base + it] * 0.025f } ?: 0f
                for (key in candidates.take(VOICE_LIMIT)) {
                    val strength = strengths[base + key]
                    if (strength >= floor) velocity[key] = (127 * (strength / reference).pow(0.62f)).roundToInt()
                }
            }
            for (key in 0 until PITCH_COUNT) {
                val previous = held[key]
                val next = velocity[key]
                if (previous == next || (previous > 0 && next > 0 && abs(previous - next) <= 8)) continue
                if (previous > 0) notes += SpeechMidiNote(LOW_PITCH + key, previous, started[key], time)
                if (next > 0) started[key] = time
                held[key] = next
            }
        }
        return notes.sortedBy(SpeechMidiNote::startMs)
    }

    fun write(notes: List<SpeechMidiNote>, durationMs: Int, program: Int = ACOUSTIC_GRAND_PIANO): ByteArray {
        require(program in 0..127)
        val events = notes.flatMap { note ->
            listOf(MidiEvent(note.startMs, note.pitch, note.velocity), MidiEvent(note.endMs, note.pitch, 0))
        }.sortedWith(compareBy<MidiEvent> { it.timeMs }.thenBy { it.velocity })
        val track = ByteArrayOutputStream()
        track.write(byteArrayOf(0, 0xFF.toByte(), 0x51, 3, 7, 0xA1.toByte(), 0x20))
        track.write(byteArrayOf(0, 0xC0.toByte(), program.toByte()))
        var previous = 0
        for ((index, event) in events.withIndex()) {
            track.writeDelta(event.timeMs - previous)
            if (index == 0) track.write(0x90) // Running status for the remaining Note On messages.
            track.write(event.pitch)
            track.write(event.velocity)
            previous = event.timeMs
        }
        track.writeDelta(durationMs - previous)
        track.write(byteArrayOf(0xFF.toByte(), 0x2F, 0))

        val file = ByteArrayOutputStream()
        DataOutputStream(file).use { output ->
            output.writeBytes("MThd")
            output.writeInt(6)
            output.writeShort(0)
            output.writeShort(1)
            output.writeShort(500) // 500 ticks per 500 ms beat
            output.writeBytes("MTrk")
            output.writeInt(track.size())
            track.writeTo(output)
        }
        return file.toByteArray()
    }

    private data class MidiEvent(val timeMs: Int, val pitch: Int, val velocity: Int)

    private fun ByteArrayOutputStream.writeDelta(ticks: Int) {
        var shift = 21
        while (shift > 0 && ticks shr shift == 0) shift -= 7
        while (shift > 0) {
            write((ticks shr shift and 0x7F) or 0x80)
            shift -= 7
        }
        write(ticks and 0x7F)
    }

    fun renderSine(
        notes: List<SpeechMidiNote>,
        durationMs: Int,
        sampleRate: Int,
        checkCancellation: () -> Unit = {},
    ): ByteArray {
        val mix = FloatArray(durationMs * sampleRate / 1_000)
        for (note in notes) {
            checkCancellation()
            val start = note.startMs * sampleRate / 1_000
            val length = note.endMs * sampleRate / 1_000 - start
            val attack = minOf(4 * sampleRate / 1_000, length / 2).coerceAtLeast(1)
            val release = minOf(7 * sampleRate / 1_000, length / 2).coerceAtLeast(1)
            val phaseStep = 2 * PI * 440 * 2.0.pow((note.pitch - 69) / 12.0) / sampleRate
            val level = (note.velocity / 127f).pow(1.6f)
            for (i in 0 until length) {
                val envelope = minOf(1f, i.toFloat() / attack, (length - 1 - i).toFloat() / release)
                mix[start + i] += (sin(i * phaseStep) * level * envelope).toFloat()
            }
        }
        val gain = 29_490 / mix.maxOf { abs(it) }.coerceAtLeast(1f)
        return ByteArray(mix.size * 4).also { pcm ->
            for (i in mix.indices) {
                val sample = (mix[i] * gain).roundToInt()
                val offset = i * 4
                pcm[offset] = sample.toByte()
                pcm[offset + 1] = (sample shr 8).toByte()
                pcm[offset + 2] = pcm[offset]
                pcm[offset + 3] = pcm[offset + 1]
            }
        }
    }

    fun resample(input: FloatArray, inputRate: Int, checkCancellation: () -> Unit = {}): FloatArray {
        if (inputRate == SAMPLE_RATE || input.isEmpty()) return input
        val step = inputRate.toDouble() / SAMPLE_RATE
        val radius = maxOf(16, ceil(16 * step).toInt())
        val cutoff = minOf(1.0, 0.96 / step)
        val phases = 64
        // Windowed sinc suppresses frequencies that would fold into the speech band.
        val kernels = Array(phases) { phase ->
            FloatArray(2 * radius) { tap ->
                val distance = tap - radius + 1 - phase.toDouble() / phases
                val angle = PI * cutoff * distance
                val sinc = if (distance == 0.0) 1.0 else sin(angle) / angle
                (cutoff * sinc * (0.5 + 0.5 * cos(PI * distance / radius))).toFloat()
            }
        }
        return FloatArray(ceil(input.size / step).toInt()) { i ->
            if (i % HOP == 0) checkCancellation()
            val position = i * step
            val base = position.toInt()
            val kernel = kernels[((position - base) * phases).toInt()]
            val first = base - radius + 1
            var sample = 0f
            for (tap in maxOf(0, -first) until minOf(kernel.size, input.size - first)) {
                sample += input[first + tap] * kernel[tap]
            }
            sample
        }
    }
}
