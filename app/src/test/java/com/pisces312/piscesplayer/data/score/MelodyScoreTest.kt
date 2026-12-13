package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.chords.ChordSegment
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.data.game.GameNote
import io.github.pisces312.music.score.ChordKey
import io.github.pisces312.music.score.ChordSymbol
import io.github.pisces312.music.score.MelodyScore
import io.github.pisces312.music.score.writeMelodyMusicXml
import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.xml.sax.InputSource

class MelodyScoreTest {
    @Test
    fun `pickup silence and cross-bar ties keep the source coordinates`() {
        val input = MelodyInput(
            3_500, (500L..3_500L step 500).toList(), 0, 3,
            listOf(GameNote(1.750, 2.500, 70)),
            null,
        )
        val score = buildMelodyScore(input)
        assertEquals(listOf(0L, 500L, 2_000L), score.measures.map { it.startMs })
        assertEquals(listOf(24, 72, 72), score.measures.map { it.ticks })
        assertTrue(score.measures.first().implicit)
        assertEquals(null, score.measures.first().events.single().pitch)

        val sounding = score.measures.flatMap { it.events }.filter { it.pitch != null }
        assertEquals(listOf(12, 24), sounding.map { it.ticks })
        assertEquals(listOf(1_750L, 1_750L), sounding.map { it.originalStartMs })
        assertEquals(listOf(2_500L, 2_500L), sounding.map { it.originalEndMs })
        assertTrue(sounding.first().tieStart)
        assertTrue(sounding.last().tieStop)
        assertFalse(sounding.last().tieStart)
        assertEquals(null, score.measures.last().events.last().pitch)
    }

    @Test
    fun `triplet positions and variable beat tempo survive MusicXML`() {
        val input = MelodyInput(
            2_500, listOf(0, 600, 1_200, 1_900, 2_500), 0, 4,
            listOf(GameNote(0.0, .2, 62), GameNote(.2, .4, 64), GameNote(.4, .6, 65)),
            null,
        )
        val score = buildMelodyScore(input)
        val notes = score.measures.single().events.filter { it.pitch != null }
        assertEquals(listOf(0, 8, 16), notes.map { it.tick })
        assertTrue(notes.all { it.triplet && it.ticks == 8 })
        val xml = xml("A & B <mix>", score)
        assertEquals("A & B <mix>", xml.getElementsByTagName("work-title").item(0).textContent)
        assertEquals(3, xml.getElementsByTagName("time-modification").length)
        assertEquals(2, xml.getElementsByTagName("tuplet").length)
        assertTrue(xml.getElementsByTagName("sound").length > 1)
        assertEquals("48", xml.getElementsByTagName("forward").item(0).textContent)
        assertEquals("72", xml.getElementsByTagName("backup").item(0).textContent)
    }

    @Test
    fun `uncertain harmony becomes a gap and slash bass is exported`() {
        val chord = ChordSymbol.parse("D♭/A♭")!!
        val timeline = ChordTimeline(2_000, listOf(
            ChordSegment(0, chord),
            ChordSegment(490, ChordSymbol.parse("Cm")!!, uncertain = true),
            ChordSegment(620, ChordSymbol.parse("G")!!),
            ChordSegment(1_005, chord),
            ChordSegment(1_260, ChordSymbol.parse("B♭m")!!, edited = true),
        ), ChordKey(1, false))
        val score = buildMelodyScore(MelodyInput(
            2_000, listOf(0, 500, 1_000, 1_500, 2_000), 0, 4, emptyList(), timeline,
        ))
        assertEquals(listOf(0, 24, 30, 48, 60), score.measures.single().harmonies.map { it.tick })
        val xml = xml("Score", score)
        assertEquals("-5", xml.getElementsByTagName("fifths").item(0).textContent)
        assertEquals("D", xml.getElementsByTagName("root-step").item(0).textContent)
        assertEquals("-1", xml.getElementsByTagName("root-alter").item(0).textContent)
        assertEquals("A", xml.getElementsByTagName("bass-step").item(0).textContent)
        val rests = xml.getElementsByTagName("duration")
        assertEquals(96, (0 until rests.length).sumOf { rests.item(it).textContent.toInt() })
        assertTrue(score.measures.single().harmonies.all { mark ->
            score.measures.single().events.any { it.tick == mark.tick }
        })
    }

    @Test
    fun `consecutive same-pitch attacks stay separate and every measure is filled`() {
        val score = buildMelodyScore(MelodyInput(
            2_250, listOf(0, 500, 1_000, 1_500, 2_000), 0, 4,
            listOf(GameNote(.5, .75, 67), GameNote(.75, 1.0, 67)), null,
        ))
        val events = score.measures.flatMap { it.events }.filter { it.pitch != null }
        assertEquals(listOf(500L, 750L), events.map { it.originalStartMs })
        assertTrue(events.none { it.tieStart || it.tieStop })
        score.measures.forEach { measure ->
            assertEquals(measure.ticks, measure.events.sumOf { it.ticks })
        }
        assertTrue(score.measures.last().implicit)
        assertEquals(2_250L, score.measures.last().endMs)
    }

    @Test
    fun `low melody exports a bass clef while mixed range stays in treble`() {
        val input = MelodyInput(2_000, listOf(0, 500, 1_000, 1_500, 2_000), 0, 4,
            listOf(GameNote(0.0, .5, 43), GameNote(.5, 1.0, 60)), null)
        val bass = xml("Bass", buildMelodyScore(input))
        assertEquals("F", bass.getElementsByTagName("sign").item(0).textContent)
        assertEquals("4", bass.getElementsByTagName("line").item(0).textContent)
        assertEquals("2", bass.getElementsByTagName("octave").item(0).textContent)
        val treble = xml("Mixed", buildMelodyScore(input.copy(notes = input.notes + GameNote(1.0, 1.5, 67))))
        assertEquals("G", treble.getElementsByTagName("sign").item(0).textContent)
    }

    @Test
    fun `short notes beam within real beats and across mixed subdivisions with hooks`() {
        val score = buildMelodyScore(MelodyInput(
            2_125, (125L..2_125L step 500).toList(), 0, 4,
            listOf(GameNote(0.0, .125, 60), GameNote(.125, .375, 61),
                GameNote(.375, .5, 62), GameNote(.5, .625, 63), GameNote(.625, .875, 64),
                GameNote(.875, 1.0, 66), GameNote(1.125, 1.25, 67),
                GameNote(1.25, 1.5, 68)), null,
        ))
        val document = xml("Beams", score)
        val beams = document.getElementsByTagName("beam")
        assertEquals(listOf("1:begin", "1:continue", "2:begin", "1:end", "2:end",
            "1:begin", "1:end", "2:backward hook",
            "1:begin", "2:forward hook", "1:end"),
            (0 until beams.length).map { index ->
                val beam = beams.item(index)
                "${beam.attributes.getNamedItem("number").nodeValue}:${beam.textContent}"
            })
    }

    @Test
    fun `single syncopated note merges over weak beats while strong beats and new attacks stay visible`() {
        val score = buildMelodyScore(MelodyInput(
            2_000, listOf(0, 500, 1_000, 1_500, 2_000), 0, 4,
            listOf(GameNote(.25, .75, 60), GameNote(.75, 1.25, 62), GameNote(1.25, 1.75, 62)), null,
        ))
        val notes = score.measures.single().events.filter { it.pitch != null }
        assertEquals(listOf(12, 36, 48, 60), notes.map { it.tick })
        assertEquals(listOf(24, 12, 12, 24), notes.map { it.ticks })
        assertEquals(listOf(250L, 750L, 750L, 1_250L), notes.map { it.originalStartMs })
        assertEquals(listOf(false, true, false, false), notes.map { it.tieStart })
        assertEquals(listOf(false, false, true, false), notes.map { it.tieStop })
    }

    @Test
    fun `notes with mixed subdivisions remain representable across many positions`() {
        val random = kotlin.random.Random(42)
        repeat(60) {
            var time = 0
            val notes = buildList {
                repeat(50) {
                    val start = time + random.nextInt(0, 180)
                    time = start + random.nextInt(45, 390)
                    add(GameNote(start / 1_000.0, time / 1_000.0, random.nextInt(52, 81)))
                }
            }
            val duration = time + 70L
            val beats = (random.nextLong(0, 150)..duration + 500 step 500).toList()
            val score = buildMelodyScore(MelodyInput(duration, beats, 1, 4, notes, null))
            for (measure in score.measures) {
                var tick = 0
                for (event in measure.events) {
                    assertEquals(tick, event.tick)
                    tick += event.ticks
                    assertTrue(if (event.triplet) event.ticks in listOf(8, 16) else event.ticks % 6 == 0)
                }
                assertEquals(measure.ticks, tick)
            }
            assertEquals(0, xml("Mixed subdivisions", score).getElementsByTagName("parsererror").length)
        }
    }

    private fun xml(title: String, score: MelodyScore) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
            InputSource(StringReader(StringWriter().also { writeMelodyMusicXml(title, score, it) }.toString())),
        )
}
