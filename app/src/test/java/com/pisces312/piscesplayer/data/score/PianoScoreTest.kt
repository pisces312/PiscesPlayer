package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.game.GameNote
import com.pisces312.piscesplayer.data.stems.StemSource
import io.github.pisces312.music.score.MelodyClef
import io.github.pisces312.music.score.MelodyScore
import io.github.pisces312.music.score.ScoreAudition
import io.github.pisces312.music.score.writeMelodyMusicXml
import io.github.pisces312.music.score.writeScoreMidi
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.io.StringWriter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.sound.midi.MidiSystem
import javax.sound.midi.ShortMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PianoScoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun input(notes: List<GameNote>, duration: Long = 4000, pedals: List<PianoPedal> = emptyList()) =
        MelodyInput(duration, (0L until duration step 500).toList(), 0, 4, notes.sortedBy { it.start }, null,
            originalAudio = true, piano = PianoPerformance(List(notes.size) { 95 }, pedals))

    private fun xml(score: MelodyScore) = StringWriter().also { writeMelodyMusicXml("Test", score, it) }.toString()

    @Test fun sustainedMelodyAndInnerEighthsRemainIndependentThroughClefChanges() {
        val notes = buildList {
            repeat(24) { i ->
                val t = 2.0 * i
                val shift = listOf(0, 24, 0, -24, 0, 0)[i / 4]
                add(GameNote(t, t + 2, 76 + shift))
                listOf(64, 67, 72, 67, 65, 69, 72, 69).forEachIndexed { j, pitch ->
                    add(GameNote(t + j * .25, t + (j + 1) * .25, pitch + shift))
                }
                add(GameNote(t, t + 1, 48 + shift))
                add(GameNote(t + 1, t + 2, 53 + shift))
            }
        }
        val grid = pianoBeats(OriginalBeatGrid((0L until 48000 step 1000).toList(), 2, 4), notes, 48000)
        assertEquals(listOf(0L, 500L), grid.beatsMs.take(2))
        assertEquals(0, grid.downbeatIndex)
        val score = buildPianoScore(input(notes, 48000), MelodyNotation(4, 0))
        assertEquals(24, score.measures.size)
        for ((i, measure) in score.measures.withIndex()) {
            assertEquals(if (i in 4..7) MelodyClef.TREBLE else MelodyClef.BASS, measure.lowerClef)
            assertEquals(if (i in 12..15) MelodyClef.BASS else MelodyClef.TREBLE, measure.upperClef)
            assertEquals(96, measure.events.single { it.type == "whole" }.ticks)
            assertEquals(8, measure.events.count { it.beams.isNotEmpty() })
            assertEquals(2, measure.events.map { it.voice }.distinct().size)
            assertEquals(2, measure.bassEvents.count { it.pitch != null })
            for (voice in measure.events.groupBy { it.voice }.values) assertEquals(96, voice.sumOf { it.ticks })
        }
        val output = xml(score)
        assertEquals(6, Regex("<clef number=").findAll(output).count())
        assertFalse(output.contains("<tie "))
        assertTrue(output.contains("<voice>5</voice>"))
    }

    @Test fun pedalIsIndependentOfWrittenReleasesAndIsRestoredOnSeek() {
        val source = input(listOf(GameNote(0.0, 2.5, 67), GameNote(2.5, 3.0, 67)),
            pedals = listOf(PianoPedal(.25, 2.75, 64), PianoPedal(.5, 3.0, 67)))
        val score = buildPianoScore(source, MelodyNotation(4, 0))
        val dry = buildPianoScore(source, MelodyNotation(4, 0, pedal = false))
        assertEquals(score.measures, dry.measures)
        assertTrue(xml(score).contains("damper-pedal=\"yes\""))
        assertTrue(xml(score).contains("soft-pedal=\"yes\""))
        assertFalse(xml(dry).contains("pedal"))
        val midi = writeScoreMidi(score, ScoreAudition.ORIGINAL, 1)
        val track = MidiSystem.getSequence(ByteArrayInputStream(midi.bytes)).tracks.last()
        val messages = (0 until track.size()).mapNotNull { i ->
            (track[i].message as? ShortMessage)?.let { track[i].tick to it }
        }
        val cc = messages.filter { it.second.command == ShortMessage.CONTROL_CHANGE }
        assertEquals(listOf(0L, 0L, 720L, 960L), cc.map { it.first })
        assertEquals(listOf(64, 67, 64, 67), cc.map { it.second.data1 })
        assertEquals(listOf(95, 95), messages.filter { it.second.command == ShortMessage.NOTE_ON }.map { it.second.data2 })
        assertEquals(listOf(480L, 960L), messages.filter { it.second.command == ShortMessage.NOTE_OFF }.map { it.first })
    }

    @Test fun cachedPerformanceIsIndependentOfVersionAndSourceChanges() {
        val cache = MelodyCache(folder.newFolder(), PIANO_MODEL, originalAudio = true)
        val source = StemSource("file:test", "test", 25, 20)
        val original = input(listOf(GameNote(.125, 1.125, 72)), pedals = listOf(PianoPedal(.3, .6, 64)))
        cache.save(source, PIANO_MODEL, original)
        assertEquals(original, cache.load(source, PIANO_MODEL))
        assertNull(cache.load(source.copy(modified = 21), PIANO_MODEL))
        assertNull(cache.load(source, "other"))
        val notation = MelodyNotation(3, 1, 125, bpm = 100, pedal = false, compound = true, lower = MelodyClef.TREBLE)
        assertEquals(notation, decodePianoNotation(notation.encodePiano()))
        val score = buildPianoScore(original, notation)
        assertEquals(100.0, score.measures.first().tempo, .0001)
        assertEquals(0, score.measures.first().number)
        assertTrue(xml(score).contains("<beats>6</beats><beat-type>8</beat-type>"))
    }

    @Test fun tripletsRepeatedKeysAndCrossingMiddleC() {
        val source = input(listOf(
            GameNote(0.0, 1.0 / 6, 59), GameNote(1.0 / 6, 2.0 / 6, 61), GameNote(2.0 / 6, .5, 62),
            GameNote(0.0, 1.0, 39), GameNote(.5, .55, 61), GameNote(.55, .65, 61),
        ))
        val score = buildPianoScore(source, MelodyNotation(4, 0))
        val first = score.measures.first()
        assertEquals(3, first.events.count { it.triplet })
        assertEquals(3, first.events.count { it.pitch == 61 && !it.tieStop })
        assertTrue(first.events.any { it.pitch == 59 })
        assertTrue(xml(score).contains("<tuplet type=\"stop\"/>"))
    }

    @Test fun sightReadingKeepsAttacksAndHeldMelodyWhileTidyingOverlappingFigures() {
        val notes = buildList {
            for (measure in 0..1) {
                val start = .015 + measure * 2.0
                add(GameNote(start, start + 2, 84))
                for (i in 0..15) {
                    val attack = start + i * .125
                    add(GameNote(attack, minOf(start + 2, attack + .200), listOf(60, 64, 67, 72)[i % 4]))
                }
            }
        }
        val source = input(notes, duration = 4200).copy(beatsMs = (163L..4163L step 500).toList())
        val detailed = MelodyNotation.estimated(source)
        val reading = detailed.copy(sightReading = true, detectTriplets = false, pedal = false)
        val detailedScore = buildPianoScore(source, detailed)
        val readingScore = buildPianoScore(source, reading)
        fun events(score: MelodyScore) = score.measures.flatMap { it.events + it.bassEvents }
        fun attacks(score: MelodyScore) = events(score).flatMap { event ->
            listOfNotNull(event.pitch?.takeUnless { event.tieStop }) +
                event.chord.filterNot { it.tieStop }.map { it.pitch }
        }.sorted()
        assertEquals(notes.map { it.pitch }.sorted(), attacks(readingScore))
        assertEquals(1, readingScore.measures.first().number)
        assertEquals(2, events(readingScore).count { it.pitch == 84 && it.ticks == 96 })
        assertTrue(events(readingScore).count { it.pitch == null } < events(detailedScore).count { it.pitch == null })
        assertEquals(reading, decodePianoNotation(reading.encodePiano()))
        assertEquals(detailed, decodePianoNotation(detailed.encodePiano().apply { remove("sightReading") }))
    }

    @Test fun streamingReaderKeepsOppositeChannelsAndPadsBothEdges() {
        val file = folder.newFile()
        file.writeBytes(byteArrayOf(0, 64, 0, -64, 0, 32, 0, -32))
        RandomAccessFile(file, "r").use {
            val pcm = PianoPcm(it, 44100, 2)
            val signals = Array(2) { FloatArray(4096) }
            pcm.read(-1, signals) {}
            assertEquals(listOf(0f, .5f, .25f, 0f), signals[0].slice(2048..2051))
            assertEquals(listOf(0f, -.5f, -.25f, 0f), signals[1].slice(2048..2051))
        }
    }

    @Test fun invalidOrCancelledArchiveLeavesNoPartialInstallation() {
        val root = folder.newFolder()
        val models = PianoModels(root)
        for (name in listOf("../unsafe", "encoder.onnx", "mel.f32")) {
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use {
                it.putNextEntry(ZipEntry(name))
                it.write(1)
            }
            val result = runCatching {
                models.install(bytes.toByteArray().inputStream(), { if (name == "mel.f32") error("cancelled") }) {}
            }
            assertTrue(result.isFailure)
            assertTrue(root.listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun paddingPredictionsDoNotExtendTheSongAndReleasesAreClipped() {
        val grid = OriginalBeatGrid(listOf(0, 500), 0, 4)
        val input = pianoInput(1000, grid, listOf(
            PianoEvent(PianoInterval(0, 0, 40), 127, .01, 1.5, true, true),
            PianoEvent(PianoInterval(41, 0, 40), 68, .25, 1.3, true, true),
            PianoEvent(PianoInterval(42, 45, 50), 72, 1.04, 1.3, true, true),
        ))
        assertEquals(listOf(GameNote(.25, 1.0, 60)), input.notes)
        assertEquals(PianoPerformance(listOf(68), listOf(PianoPedal(.01, 1.0, 64))), input.piano)
    }

    @Test fun densePassagesCloseEveryVoiceAtBothPartialBars() {
        val random = kotlin.random.Random(3)
        repeat(100) { run ->
            val notes = List(80) {
                val start = random.nextDouble(0.0, 3.99)
                GameNote(start, minOf(4.0, start + random.nextDouble(.01, 1.5)), random.nextInt(30, 90))
            }
            val settings = MelodyNotation(3, run % 3, random.nextInt(-20, 21) * 25,
                MelodyQuantization.entries[run % 2], bpm = random.nextInt(30, 301), compound = run % 5 == 0,
                sightReading = run % 3 == 0)
            val score = buildPianoScore(input(notes), settings)
            for (m in score.measures) {
                for (staff in listOf(m.events, m.bassEvents)) {
                    for (voice in staff.groupBy { it.voice }.values) {
                        assertEquals(m.ticks, voice.sumOf { it.ticks })
                        assertEquals(0, voice.filter { it.triplet }.sumOf { it.ticks } % 24)
                    }
                }
            }
            writeScoreMidi(score, ScoreAudition.ORIGINAL)
        }
    }

    @Test fun importKnownPackageWhenAvailable() {
        val path = System.getenv("PIANO_MODEL_ZIP")
        org.junit.Assume.assumeTrue(!path.isNullOrBlank())
        val models = PianoModels(folder.newFolder())
        File(requireNotNull(path)).inputStream().use { models.install(it, {}) {} }
        assertTrue(models.verified {})
        File(models.folder, "windows.f32").writeBytes(ByteArray(98304))
        assertFalse(models.verified {})
    }
}
