package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.game.GameNote
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmFile
import com.pisces312.piscesplayer.data.stems.wavHeader
import java.io.File
import java.io.RandomAccessFile
import java.io.StringWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginalAudioScoreTest {
    @Test
    fun accompanimentPcmSkipsTheWavHeaderWithoutShiftingSamples() {
        val file = File.createTempFile("accompaniment-offset", ".wav")
        try {
            val header = wavHeader(4)
            val frames = byteArrayOf(0, 64, 0, 64, 0, 64, 0, 64, 0, -64, 0, -64, 0, -64, 0, -64)
            file.writeBytes(header + frames)
            RandomAccessFile(file, "r").use { wav ->
                val reader = PitchPcmReader(wav, RhythmPcmFile(file, 44_100, 2), header.size)
                val samples = FloatArray(4)
                reader.read(-1, samples)
                assertArrayEquals(floatArrayOf(0f, 0.5f, -0.5f, 0f), samples, 0f)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun simultaneousPitchesAndSustainsKeepTheirOwnDurations() {
        val input = MelodyInput(
            durationMs = 4000, beatsMs = (0L..3500L step 500L).toList(),
            downbeatIndex = 0, beatsPerBar = 4,
            notes = listOf(GameNote(0.0, 1.0, 48), GameNote(0.0, 2.5, 67), GameNote(0.0, 0.5, 64),
                GameNote(1.0, 1.5, 64)), chords = null, originalAudio = true,
        )
        val score = buildMelodyScore(input)
        val first = score.measures.first()
        val second = score.measures.last()
        assertEquals(96, first.events.sumOf { it.ticks })
        assertEquals(96, first.bassEvents.sumOf { it.ticks })
        assertEquals(listOf(64, 67), listOfNotNull(first.events.first().pitch) + first.events.first().chord.map { it.pitch })
        assertEquals(48, first.bassEvents.first().pitch)
        assertFalse(first.events.first().tieStart)
        assertTrue(first.events.first().chord.single().tieStart)
        assertEquals(67, second.events.first().pitch)
        assertTrue(second.events.first().tieStop)
        assertEquals(24, second.events.first().ticks)
        assertTrue(second.bassEvents.all { it.pitch == null })
        val output = StringWriter()
        writeMelodyMusicXml("Mixed & original", score, output)
        val xml = output.toString()
        for (tag in listOf("<staves>2</staves>", "<chord/>", "<staff>2</staff>", "<backup><duration>96</duration></backup>",
            "<tie type=\"start\"/>", "<tie type=\"stop\"/>", "<rest measure=\"yes\"/>",
            "Mixed &amp; original")) assertTrue(tag, xml.contains(tag))
    }

    @Test
    fun movingTheBeatGridKeepsOriginalTimestampsAndRepeatedAttacks() {
        val input = MelodyInput(
            durationMs = 2400, beatsMs = (0L..2000L step 500L).toList(),
            downbeatIndex = 0, beatsPerBar = 4,
            notes = listOf(GameNote(0.1, 0.7, 64), GameNote(0.6, 1.1, 64)),
            chords = null, originalAudio = true,
        )
        val adjusted = buildMelodyScore(input, beatOffsetMs = 100)
        assertEquals(100L, adjusted.measures.first().endMs)
        val heads = adjusted.measures.flatMap { it.events }.filter { it.pitch == 64 && !it.tieStop }
        assertEquals(listOf(100L, 600L), heads.map { it.originalStartMs })
        assertEquals(listOf(700L, 1100L), heads.map { it.originalEndMs })
        assertEquals(listOf(0, 24), heads.map { it.tick })
    }

    @Test
    fun repeatedStrongOnsetsSplitSustainedSamePitch() {
        val decoder = OriginalPitchDecoder(durationSeconds = 1.0)
        val notes = FloatArray(88).also { it[46] = 0.9f }
        val onsets = FloatArray(88)
        repeat(48) { frame ->
            onsets[46] = if (frame in 0..2 || frame in 24..26) 0.95f else 0f
            decoder.accept(notes, onsets, 0)
        }
        val split = 24 * 256.0 / 22_050
        assertEquals(listOf(GameNote(0.0, split, 67), GameNote(split, split * 2, 67)), decoder.finish())
    }

    @Test
    fun noteDecoderKeepsSimultaneousNotesAcrossWindowsAndFlushesTail() {
        val decoder = OriginalPitchDecoder(durationSeconds = 3.0)
        val note = FloatArray(88)
        val onset = FloatArray(88)
        repeat(150) { index ->
            note[27] = if (index in 130..149) 0.8f else 0f
            note[46] = if (index in 130..145) 0.9f else 0f
            note[50] = 0.9f
            onset[27] = if (index == 130) 0.9f else 0f
            onset[46] = onset[27]
            decoder.accept(note, onset, 0)
        }
        val notes = decoder.finish()
        fun seconds(frame: Int) = frame * 256.0 / 22050
        assertEquals(listOf(GameNote(seconds(130), seconds(150), 48), GameNote(seconds(130), seconds(146), 67)), notes)
    }
}
