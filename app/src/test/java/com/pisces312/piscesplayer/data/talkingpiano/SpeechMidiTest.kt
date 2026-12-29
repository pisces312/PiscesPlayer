package com.pisces312.piscesplayer.data.talkingpiano

import java.io.ByteArrayInputStream
import javax.sound.midi.MidiSystem
import javax.sound.midi.ShortMessage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpeechMidiTest {
    @Test
    fun silenceProducesNoNotes() {
        assertTrue(SpeechMidi.analyze(FloatArray(16_000)).isEmpty())
    }

    @Test
    fun conversionKeepsConcurrentPitchesAndUsesTheInputTimeline() {
        val audio = FloatArray(8_008) { i ->
            if (i < 1_600) 0f else 0.4f * tone(440, i) + 0.3f * tone(660, i)
        }
        val notes = SpeechMidi.analyze(audio)

        assertEquals(setOf(69, 76), notes.filter { it.startMs <= 250 && it.endMs > 250 && it.velocity > 50 }
            .map { it.pitch }.toSet())
        assertTrue(notes.minOf { it.startMs } >= 64)
        assertEquals(501, notes.maxOf { it.endMs })
        assertTrue((0..500 step 16).all { ms -> notes.count { ms in it.startMs until it.endMs } <= 20 })
    }

    @Test
    fun standardMidiUsesMillisecondTicksAndTurnsOffNotesBeforeRetrigger() {
        val notes = listOf(
            SpeechMidiNote(69, 90, 100, 128),
            SpeechMidiNote(72, 70, 100, 540),
            SpeechMidiNote(69, 40, 128, 240),
        )
        val bytes = SpeechMidi.write(notes, durationMs = 900)
        assertEquals(0, MidiSystem.getMidiFileFormat(ByteArrayInputStream(bytes)).type)
        val sequence = MidiSystem.getSequence(ByteArrayInputStream(bytes))
        assertEquals(900_000L, sequence.microsecondLength)
        val track = sequence.tracks.single()
        val events = (0 until track.size()).mapNotNull { i ->
            val event = track.get(i)
            val message = event.message as? ShortMessage ?: return@mapNotNull null
            if (message.command != ShortMessage.NOTE_ON) return@mapNotNull null
            Triple(event.tick.toInt(), message.data1, message.data2)
        }
        assertEquals(
            listOf(Triple(100, 72, 70), Triple(100, 69, 90), Triple(128, 69, 0),
                Triple(128, 69, 40), Triple(240, 69, 0), Triple(540, 72, 0)),
            events,
        )
    }

    @Test
    fun standardMidiSelectsAcousticGrandPianoAtTheStart() {
        val bytes = SpeechMidi.write(listOf(SpeechMidiNote(69, 127, 100, 200)), durationMs = 300)
        val track = MidiSystem.getSequence(ByteArrayInputStream(bytes)).tracks.single()
        val programs = (0 until track.size()).mapNotNull { index ->
            val event = track.get(index)
            val message = event.message as? ShortMessage ?: return@mapNotNull null
            if (message.command != ShortMessage.PROGRAM_CHANGE) return@mapNotNull null
            Triple(event.tick, message.channel, message.data1)
        }
        assertEquals(listOf(Triple(0L, 0, 0)), programs)
    }

    @Test
    fun resamplerSuppressesFrequenciesAboveItsNewNyquistLimit() {
        val inputRate = 48_000
        val highTone = FloatArray(inputRate / 10) { i -> tone(10_000, i, inputRate) }
        val output = SpeechMidi.resample(highTone, inputRate)
        assertEquals(1_600, output.size)
        assertTrue(output.sliceArray(32 until 1_568).maxOf { abs(it) } < 0.01f)
    }

    private fun tone(hz: Int, frame: Int, rate: Int = SpeechMidi.SAMPLE_RATE): Float =
        sin(2 * PI * hz * frame / rate).toFloat()
}
