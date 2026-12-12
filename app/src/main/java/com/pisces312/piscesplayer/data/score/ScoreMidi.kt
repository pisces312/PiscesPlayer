package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.chords.ChordSymbol
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal enum class ScoreAudition {
    MELODY, ACCOMPANIMENT, ENSEMBLE, ORIGINAL;

    val usesHarmony get() = this == ACCOMPANIMENT || this == ENSEMBLE
}

internal enum class AccompanimentPattern { BLOCK, BASS_CHORD, ARPEGGIO }

internal data class ScoreMidi(
    val bytes: ByteArray,
    val measurePositionsMs: List<Long>,
    val durationMs: Long,
) {
    fun sourcePositionMs(score: MelodyScore, startMeasure: Int, sourceStartMs: Long, positionMs: Long): Long {
        if (positionMs <= 0L) return sourceStartMs
        val index = measurePositionsMs.binarySearch(positionMs).let { if (it >= 0) it else (-it - 2).coerceAtLeast(0) }
        val measure = score.measures[startMeasure + index]
        val sourceStart = if (index == 0) sourceStartMs else measure.startMs
        val midiStart = measurePositionsMs[index]
        val midiEnd = measurePositionsMs.getOrNull(index + 1) ?: durationMs
        val fraction = (positionMs - midiStart).toDouble() / (midiEnd - midiStart).coerceAtLeast(1L)
        return (sourceStart + fraction.coerceIn(0.0, 1.0) * (measure.endMs - sourceStart)).roundToLong()
    }
}

internal fun MelodyScore.measureIndexAt(positionMs: Long): Int =
    measures.binarySearchBy(positionMs, selector = MelodyMeasure::startMs).let {
        if (it >= 0) it else (-it - 2).coerceAtLeast(0)
    }

private const val MIDI_PPQ = 480
private const val MIDI_SCALE = MIDI_PPQ / MELODY_TICKS_PER_BEAT

internal fun writeScoreMidi(
    score: MelodyScore,
    audition: ScoreAudition,
    startMeasure: Int = 0,
    pattern: AccompanimentPattern = AccompanimentPattern.BLOCK,
    transpose: Int = 0,
    startPositionMs: Long = score.measures[startMeasure].startMs,
): ScoreMidi {
    require(startMeasure in score.measures.indices)
    val startBar = score.measures[startMeasure]
    val startOffset = startBar.midiOffsetAt(startPositionMs)
    val firstTick = score.measures.take(startMeasure).sumOf(MelodyMeasure::ticks) * MIDI_SCALE + startOffset
    require(audition in score.auditions())
    require(transpose in -12..12)
    val measurePositions = mutableListOf<Long>()
    val tempos = mutableListOf<MidiMessage>()
    var measureStart = 0
    var elapsed = 0L
    for ((index, measure) in score.measures.drop(startMeasure).withIndex()) {
        measurePositions.add(elapsed.toMidiMilliseconds())
        val offset = if (index == 0) startOffset else 0
        for (span in measure.tempoSpans()) {
            if (span.end <= offset) continue
            val from = maxOf(span.start, offset)
            val tick = measureStart + from - offset
            val micros = span.micros
            tempos.add(MidiMessage(tick, byteArrayOf(
                0xFF.toByte(), 0x51, 3, (micros shr 16).toByte(), (micros shr 8).toByte(), micros.toByte(),
            )))
            elapsed += (span.end - from).toLong() * micros
        }
        measureStart += measure.ticks * MIDI_SCALE - offset
    }
    val end = measureStart
    val tracks = buildList {
        add(tempos)
        if (audition != ScoreAudition.ACCOMPANIMENT) {
            val notes = noteTrack(writtenTones(score), firstTick, 0, transpose)
            val pedals = score.pedals.flatMap { pedal ->
                val from = (pedal.from * MIDI_SCALE - firstTick).coerceAtLeast(0)
                val to = pedal.to * MIDI_SCALE - firstTick
                if (to <= from) emptyList() else listOf(
                    MidiMessage(from, byteArrayOf(0xB0.toByte(), pedal.control.toByte(), 127)),
                    MidiMessage(to, byteArrayOf(0xB0.toByte(), pedal.control.toByte(), 0)),
                )
            }
            add(if (pedals.isEmpty()) notes else (pedals + notes).sortedBy { it.tick })
        }
        if (audition.usesHarmony) add(noteTrack(accompanimentTones(score, pattern), firstTick, 1, transpose))
    }
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        output.writeBytes("MThd")
        output.writeInt(6)
        output.writeShort(1)
        output.writeShort(tracks.size)
        output.writeShort(MIDI_PPQ)
        tracks.forEach { output.track(it, end) }
    }
    return ScoreMidi(bytes.toByteArray(), measurePositions, elapsed.toMidiMilliseconds())
}

private data class TempoSpan(val start: Int, val end: Int, val micros: Int) {
    val durationScaled get() = (end - start).toLong() * micros
}

private fun MelodyMeasure.tempoSpans(): List<TempoSpan> {
    val changes = listOf(MelodyTempo(0, tempo)) + tempoChanges
    return changes.mapIndexed { index, change ->
        val end = changes.getOrNull(index + 1)?.tick ?: ticks
        TempoSpan(change.tick * MIDI_SCALE, end * MIDI_SCALE,
            (60_000_000.0 / change.bpm).roundToInt().coerceIn(1, 0xFFFFFF))
    }
}

private fun MelodyMeasure.midiOffsetAt(positionMs: Long): Int {
    if (positionMs <= startMs) return 0
    val spans = tempoSpans()
    val fraction = (positionMs - startMs).toDouble() / (endMs - startMs).coerceAtLeast(1L)
    var elapsed = (fraction.coerceAtMost(1.0) * spans.sumOf(TempoSpan::durationScaled)).roundToLong()
    for (span in spans) {
        if (elapsed < span.durationScaled) return span.start + (elapsed / span.micros).toInt()
        elapsed -= span.durationScaled
    }
    return ticks * MIDI_SCALE - 1
}

private fun Long.toMidiMilliseconds(): Long = (this + MIDI_PPQ * 500) / (MIDI_PPQ * 1_000)

private data class MidiTone(val attack: Int, val release: Int, val pitch: Int, val velocity: Int)

private fun writtenTones(score: MelodyScore): List<MidiTone> = buildList {
    val attacks = IntArray(128)
    var start = 0
    for (measure in score.measures) {
        for (event in (measure.events + measure.bassEvents).sortedBy { it.tick }) {
            val tick = start + event.tick
            val release = tick + event.ticks
            fun addTone(pitch: Int, tieStart: Boolean, tieStop: Boolean, velocity: Int) {
                if (!tieStop) attacks[pitch] = tick
                if (!tieStart) add(MidiTone(attacks[pitch], release, pitch, velocity.coerceAtLeast(1)))
            }
            event.pitch?.let { addTone(it, event.tieStart, event.tieStop, event.velocity) }
            event.chord.forEach { addTone(it.pitch, it.tieStart, it.tieStop, it.velocity) }
        }
        start += measure.ticks
    }
}

private fun accompanimentTones(score: MelodyScore, pattern: AccompanimentPattern): List<MidiTone> {
    val beat = MELODY_TICKS_PER_BEAT
    val bar = score.beatsPerBar * beat
    val pickupOffset = score.measures.first().beatOffsetTicks
    var start = 0
    val changes = buildList {
        for (measure in score.measures) {
            measure.harmonies.forEach { add(it.copy(tick = start + it.tick)) }
            start += measure.ticks
        }
    }
    return buildList {
        changes.forEachIndexed { index, (from, chord) ->
            if (chord == ChordSymbol.NoChord) return@forEachIndexed
            val to = changes.getOrNull(index + 1)?.tick ?: start
            val bass = 36 + (chord.bass ?: chord.root)
            val voicing = chord.quality.intervals.map { 48 + chord.root + it }
            fun strike(tick: Int, release: Int, pitches: List<Int>, velocity: Int) {
                pitches.forEach { add(MidiTone(tick, release, it, velocity)) }
            }
            if (pattern == AccompanimentPattern.BLOCK) {
                strike(from, to, listOf(bass) + voicing, 62)
            } else {
                val step = if (pattern == AccompanimentPattern.ARPEGGIO) beat / 2 else beat
                var tick = from
                while (tick < to) {
                    val offset = (tick + pickupOffset).mod(bar)
                    val duration = step - offset.mod(step)
                    val release = minOf(tick + duration, to)
                    if (pattern == AccompanimentPattern.ARPEGGIO) {
                        val slot = offset / step
                        val pitch = if (slot == 0 || tick == from) bass else voicing[(slot - 1) % voicing.size]
                        strike(tick, release, listOf(pitch), 64)
                    } else {
                        val strong = offset == 0 || (score.beatsPerBar == 4 && offset == 2 * beat)
                        val pitches = when {
                            strong -> listOf(bass)
                            tick == from -> listOf(bass) + voicing
                            else -> voicing
                        }
                        strike(tick, release, pitches, 62)
                    }
                    tick = release
                }
            }
        }
    }
}

private fun noteTrack(tones: List<MidiTone>, firstTick: Int, channel: Int, transpose: Int): List<MidiMessage> =
    buildList {
        for (tone in tones) {
            val release = tone.release * MIDI_SCALE - firstTick
            if (release <= 0) continue
            // When seeking into a tie or sustained chord, play the remainder.
            val attack = (tone.attack * MIDI_SCALE - firstTick).coerceAtLeast(0)
            val pitch = (tone.pitch + transpose).coerceIn(0, 127).toByte()
            add(MidiMessage(attack, byteArrayOf((0x90 + channel).toByte(), pitch, tone.velocity.toByte())))
            add(MidiMessage(release, byteArrayOf((0x80 + channel).toByte(), pitch, 0)))
        }
    }.sortedWith(compareBy({ it.tick }, { it.bytes[0] }))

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
