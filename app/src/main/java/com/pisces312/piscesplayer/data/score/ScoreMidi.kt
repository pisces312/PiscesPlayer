package com.pisces312.piscesplayer.data.score

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.roundToInt

internal enum class ScoreAudition {
    MELODY, ACCOMPANIMENT, ENSEMBLE, ORIGINAL;

    fun includes(part: ScorePart): Boolean = when (this) {
        MELODY -> part == ScorePart.MELODY
        ACCOMPANIMENT -> part == ScorePart.ACCOMPANIMENT
        ENSEMBLE -> part != ScorePart.ORIGINAL
        ORIGINAL -> part == ScorePart.ORIGINAL
    }
}

internal data class ScoreMidi(val bytes: ByteArray, val measurePositionsMs: List<Long>)

private const val MIDI_PPQ = 480
private const val MIDI_SCALE = MIDI_PPQ / MELODY_TICKS_PER_BEAT

internal fun writeScoreMidi(score: MelodyScore, audition: ScoreAudition, startMeasure: Int = 0): ScoreMidi {
    require(startMeasure in score.measures.indices)
    val firstTick = score.measures.take(startMeasure).sumOf(MelodyMeasure::ticks) * MIDI_SCALE
    val parts = score.parts().filter { (part, _) -> audition.includes(part) }
    require(parts.isNotEmpty())
    val measurePositions = mutableListOf<Long>()
    val tempos = mutableListOf<MidiMessage>()
    var measureStart = 0
    var elapsed = 0L
    for (measure in score.measures.drop(startMeasure)) {
        measurePositions.add((elapsed + MIDI_PPQ * 500) / (MIDI_PPQ * 1_000))
        val changes = listOf(MelodyTempo(0, measure.tempo)) + measure.tempoChanges
        changes.forEachIndexed { index, change ->
            val micros = (60_000_000.0 / change.bpm).roundToInt().coerceIn(1, 0xFFFFFF)
            val tick = (measureStart + change.tick) * MIDI_SCALE
            tempos.add(MidiMessage(tick, byteArrayOf(
                0xFF.toByte(), 0x51, 3, (micros shr 16).toByte(), (micros shr 8).toByte(), micros.toByte(),
            )))
            val next = changes.getOrNull(index + 1)?.tick ?: measure.ticks
            elapsed += (next - change.tick).toLong() * MIDI_SCALE * micros
        }
        measureStart += measure.ticks
    }
    val end = measureStart * MIDI_SCALE
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        output.writeBytes("MThd")
        output.writeInt(6)
        output.writeShort(1)
        output.writeShort(parts.size + 1)
        output.writeShort(MIDI_PPQ)
        output.track(tempos, end)
        for ((part, notation) in parts) {
            val channel = if (part == ScorePart.ACCOMPANIMENT) 1 else 0
            val events = mutableListOf<MidiMessage>()
            val attacks = IntArray(128)
            var start = 0
            for (measure in notation.measures) {
                for (staff in listOf(measure.events, measure.bassEvents)) {
                    for (event in staff) {
                        val tick = (start + event.tick) * MIDI_SCALE
                        val release = tick + event.ticks * MIDI_SCALE
                        fun addTone(pitch: Int, tieStart: Boolean, tieStop: Boolean) {
                            if (!tieStop) attacks[pitch] = tick
                            if (!tieStart && release > firstTick) {
                                // A seek into a tie plays its remainder even though its first segment precedes this bar.
                                val attack = maxOf(firstTick, attacks[pitch]) - firstTick
                                events.add(MidiMessage(attack, byteArrayOf((0x90 + channel).toByte(), pitch.toByte(), 80)))
                                events.add(MidiMessage(release - firstTick, byteArrayOf((0x80 + channel).toByte(), pitch.toByte(), 0)))
                            }
                        }
                        event.pitch?.let { addTone(it, event.tieStart, event.tieStop) }
                        event.chord.forEach { addTone(it.pitch, it.tieStart, it.tieStop) }
                    }
                }
                start += measure.ticks
            }
            output.track(events.sortedWith(compareBy({ it.tick }, { it.bytes[0] })), end)
        }
    }
    return ScoreMidi(bytes.toByteArray(), measurePositions)
}

private data class MidiMessage(val tick: Int, val bytes: ByteArray)

private fun DataOutputStream.track(events: List<MidiMessage>, end: Int) {
    val data = ByteArrayOutputStream()
    var previous = 0
    for (event in events) {
        data.delta(event.tick - previous)
        data.write(event.bytes)
        previous = event.tick
    }
    data.delta(end - previous)
    data.write(byteArrayOf(0xFF.toByte(), 0x2F, 0))
    writeBytes("MTrk")
    writeInt(data.size())
    data.writeTo(this)
}

private fun ByteArrayOutputStream.delta(value: Int) {
    for (shift in 21 downTo 7 step 7) {
        if (value shr shift != 0) write((value shr shift and 127) or 128)
    }
    write(value and 127)
}
