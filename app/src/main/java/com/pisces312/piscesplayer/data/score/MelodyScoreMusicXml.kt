package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.chords.ChordKey
import com.pisces312.piscesplayer.data.chords.ChordQuality
import com.pisces312.piscesplayer.data.chords.ChordSymbol
import java.io.Writer
import java.math.BigDecimal
import java.math.RoundingMode

internal data class MelodyPitch(val step: Char, val alter: Int, val octave: Int)

private val majorFifths = intArrayOf(0, -5, 2, -3, 4, -1, 6, 1, -4, 3, -2, 5)
private val minorFifths = intArrayOf(-3, 4, -1, -6, 1, -4, 3, -2, 5, 0, -5, 2)
private val naturalSteps = "C D EF G A B"
private val defaultFlatClasses = setOf(3, 8, 10)

internal fun melodyFifths(key: ChordKey): Int = (if (key.minor) minorFifths else majorFifths)[key.tonic]

internal fun melodyPitch(midi: Int, key: ChordKey?): MelodyPitch {
    val pitch = midi.mod(12)
    val octave = midi / 12 - 1
    if (naturalSteps[pitch] != ' ') return MelodyPitch(naturalSteps[pitch], 0, octave)
    val fifths = key?.let(::melodyFifths)
    val useFlat = if (fifths != null && fifths != 0) fifths < 0 else pitch in defaultFlatClasses
    return if (useFlat) MelodyPitch(naturalSteps[pitch + 1], -1, octave)
    else MelodyPitch(naturalSteps[pitch - 1], 1, octave)
}

internal fun writeMelodyMusicXml(title: String, score: MelodyScore, output: Writer) {
    output.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    output.append("<score-partwise version=\"4.0\">\n")
    output.append("<work><work-title>").append(escapeXml(title)).append("</work-title></work>\n")
    output.append("<identification><miscellaneous>\n")
    output.append("<miscellaneous-field name=\"piscesplayer-source-measures-ms\">")
    score.measures.forEach { output.append("${it.number}:${it.startMs}-${it.endMs} ") }
    output.append("</miscellaneous-field>\n")
    output.append("<miscellaneous-field name=\"piscesplayer-source-notes-ms\">")
    for (measure in score.measures) {
        fun appendNote(tick: Int, pitch: Int, from: Long?, to: Long?, staff: Int) {
            output.append("${measure.number}:$tick")
            if (score.originalAudio) output.append(":$staff:$pitch")
            output.append("=$from-$to ")
        }
        for ((staff, events) in listOf(measure.events, measure.bassEvents).withIndex()) {
            for (note in events) {
                if (note.pitch != null && !note.tieStop) {
                    appendNote(note.tick, note.pitch, note.originalStartMs, note.originalEndMs, staff + 1)
                }
                for (tone in note.chord) {
                    if (!tone.tieStop) appendNote(note.tick, tone.pitch, tone.originalStartMs, tone.originalEndMs, staff + 1)
                }
            }
        }
    }
    output.append("</miscellaneous-field>\n</miscellaneous></identification>\n")
    val partName = if (score.piano) "Piano" else if (score.originalAudio) "Original audio" else "Melody"
    output.append("<part-list><score-part id=\"P1\"><part-name>$partName</part-name></score-part></part-list>\n")
    output.append("<part id=\"P1\">\n")
    var previousTempo: Double? = null
    val pedals = score.pedals.flatMap {
        listOf(Triple(it.from, it.control, true), Triple(it.to, it.control, false))
    }.sortedWith(compareBy({ it.first }, { it.third }))
    var pedalIndex = 0
    var start = 0
    for ((index, measure) in score.measures.withIndex()) {
        output.append("<measure number=\"${measure.number}\"")
        if (measure.implicit) output.append(" implicit=\"yes\"")
        output.append(">\n")
        if (index == 0) output.attributes(score)
        else if (score.piano) {
            val last = score.measures[index - 1]
            if (last.upperClef != measure.upperClef || last.lowerClef != measure.lowerClef) {
                output.append("<attributes>")
                if (last.upperClef != measure.upperClef) output.clef(1, requireNotNull(measure.upperClef))
                if (last.lowerClef != measure.lowerClef) output.clef(2, measure.lowerClef)
                output.append("</attributes>\n")
            }
        }
        var tempoCursor = 0
        for ((tick, bpm) in listOf(MelodyTempo(0, measure.tempo)) + measure.tempoChanges) {
            if (bpm == previousTempo) continue
            // Move the cursor so MuseScore imports tempo changes even inside a sustained note.
            if (tick > tempoCursor) output.moveCursor("forward", tick - tempoCursor)
            output.tempo(bpm, previousTempo == null)
            tempoCursor = tick
            previousTempo = bpm
        }
        if (tempoCursor > 0) output.moveCursor("backup", tempoCursor)
        while (pedalIndex < pedals.size) {
            val (tick, control, on) = pedals[pedalIndex]
            if (tick >= start + measure.ticks && index < score.measures.lastIndex) break
            output.pedal(tick - start, control, on)
            pedalIndex++
        }
        start += measure.ticks
        if (score.originalAudio) {
            measure.harmonies.forEach { output.harmony(it.symbol, score.key, it.tick) }
        }
        output.voices(measure, measure.events, score, if (score.originalAudio) 1 else null)
        if (score.originalAudio) {
            output.moveCursor("backup", measure.ticks)
            output.voices(measure, measure.bassEvents, score, 2)
        }
        output.append("</measure>\n")
    }
    output.append("</part>\n</score-partwise>\n")
}

private fun Writer.pedal(tick: Int, control: Int, on: Boolean) {
    val action = if (on) "start" else "stop"
    val sound = if (control == 64) "damper-pedal" else "soft-pedal"
    append("<direction placement=\"below\"><direction-type>")
    if (control == 64) append("<pedal type=\"$action\" line=\"yes\"/>")
    else append("<words>${if (on) "una corda" else "tre corde"}</words>")
    append("</direction-type><offset sound=\"yes\">$tick</offset><staff>2</staff>")
    append("<sound $sound=\"${if (on) "yes" else "no"}\"/></direction>\n")
}

private fun Writer.voices(measure: MelodyMeasure, events: List<MelodyEvent>, score: MelodyScore, staff: Int?) {
    events.groupBy { it.voice }.entries.forEachIndexed { index, (lane, part) ->
        if (index != 0) moveCursor("backup", measure.ticks)
        val voice = if (score.piano) lane + (if (staff == 2) 4 else 0) else staff ?: 1
        staff(measure, part, score.key, staff, voice, score.piano)
    }
}

private fun Writer.staff(
    measure: MelodyMeasure, events: List<MelodyEvent>, key: ChordKey?, staff: Int?, voice: Int, piano: Boolean,
) {
    val harmonies = if (staff == null) measure.harmonies.associate { it.tick to it.symbol } else emptyMap()
    if (!measure.implicit && events.all { it.pitch == null } && harmonies.keys.all { it == 0 }) {
        harmonies[0]?.let { harmony(it, key) }
        append("<note><rest measure=\"yes\"/><duration>${measure.ticks}</duration><voice>$voice</voice>")
        staff?.let { append("<staff>$it</staff>") }
        append("</note>\n")
        return
    }
    var tupletTicks = 0
    for (event in events) {
        harmonies[event.tick]?.let { harmony(it, key) }
        val startsTuplet = event.triplet && tupletTicks == 0
        if (event.triplet) tupletTicks += event.ticks
        val endsTuplet = event.triplet && tupletTicks == MELODY_TICKS_PER_BEAT
        if (endsTuplet) tupletTicks = 0
        note(event, key, startsTuplet, endsTuplet, staff, voice, piano)
        for (tone in event.chord) {
            note(event.copy(pitch = tone.pitch, velocity = tone.velocity, tieStart = tone.tieStart, tieStop = tone.tieStop,
                beams = emptyList(), chord = emptyList()), key, false, false, staff, voice, piano, chordTone = true)
        }
    }
}

private fun Writer.clef(number: Int, clef: MelodyClef) {
    append("<clef number=\"$number\"><sign>${clef.sign}</sign><line>${clef.line}</line></clef>")
}

private fun Writer.attributes(score: MelodyScore) {
    append("<attributes><divisions>$MELODY_TICKS_PER_BEAT</divisions>")
    score.key?.let { key ->
        append("<key><fifths>${melodyFifths(key)}</fifths><mode>${if (key.minor) "minor" else "major"}</mode></key>")
    }
    if (score.compound) append("<time><beats>6</beats><beat-type>8</beat-type></time>")
    else append("<time><beats>${score.beatsPerBar}</beats><beat-type>4</beat-type></time>")
    if (score.originalAudio) {
        append("<staves>2</staves>")
        clef(1, score.measures.first().upperClef ?: MelodyClef.TREBLE)
        clef(2, score.measures.first().lowerClef)
    } else {
        append("<clef><sign>${score.clef.sign}</sign><line>${score.clef.line}</line></clef>")
    }
    append("</attributes>\n")
}

private fun Writer.moveCursor(element: String, ticks: Int) {
    append("<$element><duration>$ticks</duration></$element>\n")
}

private fun Writer.tempo(bpm: Double, visible: Boolean) {
    val tempo = BigDecimal.valueOf(bpm).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    append("<direction><direction-type><metronome")
    if (!visible) append(" print-object=\"no\"")
    append("><beat-unit>quarter</beat-unit><per-minute>$tempo</per-minute></metronome></direction-type>")
    append("<sound tempo=\"$tempo\"/></direction>\n")
}

private fun Writer.note(
    event: MelodyEvent, key: ChordKey?, startsTuplet: Boolean, endsTuplet: Boolean,
    staff: Int?, voice: Int, piano: Boolean, chordTone: Boolean = false,
) {
    if (piano && event.pitch != null) append("<note dynamics=\"${event.velocity.coerceAtLeast(1) * 100 / 90}\">")
    else append("<note>")
    if (chordTone) append("<chord/>")
    val midi = event.pitch
    if (midi == null) {
        append("<rest/>")
    } else {
        val (step, alter, octave) = melodyPitch(midi, key)
        append("<pitch><step>$step</step>")
        if (alter != 0) append("<alter>$alter</alter>")
        append("<octave>$octave</octave></pitch>")
    }
    append("<duration>${event.ticks}</duration>")
    if (event.tieStop) append("<tie type=\"stop\"/>")
    if (event.tieStart) append("<tie type=\"start\"/>")
    append("<voice>$voice</voice><type>${event.type}</type>")
    repeat(event.dots) { append("<dot/>") }
    if (event.triplet) {
        append("<time-modification><actual-notes>3</actual-notes><normal-notes>2</normal-notes>")
        append("<normal-type>eighth</normal-type></time-modification>")
    }
    if (midi != null && event.type != "whole") event.stemDown?.let {
        append("<stem>${if (it) "down" else "up"}</stem>")
    }
    staff?.let { append("<staff>$it</staff>") }
    event.beams.forEachIndexed { index, beam ->
        append("<beam number=\"${index + 1}\">${beam.xml}</beam>")
    }
    if (event.tieStop || event.tieStart || startsTuplet || endsTuplet) {
        append("<notations>")
        if (event.tieStop) append("<tied type=\"stop\"/>")
        if (event.tieStart) append("<tied type=\"start\"/>")
        if (startsTuplet) append("<tuplet type=\"start\"/>")
        if (endsTuplet) append("<tuplet type=\"stop\"/>")
        append("</notations>")
    }
    append("</note>\n")
}

private fun Writer.harmony(symbol: ChordSymbol, key: ChordKey?, offset: Int = 0) {
    if (symbol == ChordSymbol.NoChord) {
        append("<harmony><root><root-step text=\"\">C</root-step></root><kind text=\"N.C.\">none</kind>")
        if (offset > 0) append("<offset>$offset</offset>")
        append("</harmony>\n")
        return
    }
    val (root, rootAlter) = melodyPitch(60 + symbol.root, key)
    append("<harmony><root><root-step>$root</root-step>")
    if (rootAlter != 0) append("<root-alter>$rootAlter</root-alter>")
    append("</root><kind>${symbol.xmlKind()}</kind>")
    symbol.bass?.let {
        val (step, alter) = melodyPitch(60 + it, key)
        append("<bass><bass-step>$step</bass-step>")
        if (alter != 0) append("<bass-alter>$alter</bass-alter>")
        append("</bass>")
    }
    if (symbol.quality == ChordQuality.ADD_NINTH) {
        append("<degree><degree-value>9</degree-value><degree-alter>0</degree-alter>")
        append("<degree-type>add</degree-type></degree>")
    }
    if (offset > 0) append("<offset>$offset</offset>")
    append("</harmony>\n")
}

private fun ChordSymbol.xmlKind(): String = when (quality) {
    ChordQuality.MAJOR, ChordQuality.ADD_NINTH -> "major"
    ChordQuality.MINOR -> "minor"
    ChordQuality.DOMINANT_SEVENTH -> "dominant"
    ChordQuality.MAJOR_SEVENTH -> "major-seventh"
    ChordQuality.MINOR_SEVENTH -> "minor-seventh"
    ChordQuality.DIMINISHED -> "diminished"
    ChordQuality.AUGMENTED -> "augmented"
    ChordQuality.SUSPENDED_SECOND -> "suspended-second"
    ChordQuality.SUSPENDED_FOURTH -> "suspended-fourth"
    ChordQuality.HALF_DIMINISHED -> "half-diminished"
    ChordQuality.DIMINISHED_SEVENTH -> "diminished-seventh"
    ChordQuality.SIXTH -> "major-sixth"
    ChordQuality.MINOR_SIXTH -> "minor-sixth"
}

private fun escapeXml(text: String): String = buildString {
    var index = 0
    while (index < text.length) {
        val code = text.codePointAt(index)
        when (code) {
            38 -> append("&amp;")
            60 -> append("&lt;")
            62 -> append("&gt;")
            9, 10, 13, in 32..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF -> appendCodePoint(code)
        }
        index += Character.charCount(code)
    }
}
