package com.pisces312.piscesplayer.data.backup.creative

import android.content.Context
import com.pisces312.piscesplayer.data.analysis.AnalysisVersion
import com.pisces312.piscesplayer.data.analysis.AnalysisVersionStore
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.analysis.analysisSourceStamp
import com.pisces312.piscesplayer.data.chords.ChordAnalysisSettings
import com.pisces312.piscesplayer.data.chords.ChordChangeRate
import com.pisces312.piscesplayer.data.chords.ChordSegment
import com.pisces312.piscesplayer.data.chords.ChordSymbol
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.data.chords.ChordVersionData
import com.pisces312.piscesplayer.data.karaoke.KaraokeDraftStore
import com.pisces312.piscesplayer.data.karaoke.KaraokePcmWindow
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmChart
import com.pisces312.piscesplayer.data.rhythm.RhythmChartExport
import com.pisces312.piscesplayer.data.rhythm.RhythmChartSettings
import com.pisces312.piscesplayer.data.rhythm.RhythmLibraryStore
import com.pisces312.piscesplayer.data.rhythm.RhythmNote
import com.pisces312.piscesplayer.data.rhythm.RhythmTapHit
import com.pisces312.piscesplayer.data.rhythm.RhythmTapTake
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.stems.StemSource
import com.pisces312.piscesplayer.data.stems.StemStore
import com.pisces312.piscesplayer.data.stems.wavHeader
import io.mockk.mockk
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CreativeBackupTest {
    @TempDir lateinit var root: File

    @Test
    fun compressedDraftArchiveUsesV2AndPreservesPayloadBytes() {
        val backing = root.resolve("backing.mp3").apply { writeText("test backing bytes") }
        val voice = root.resolve("voice.mp3").apply { writeText("test voice bytes") }
        val draft = root.resolve("draft").apply { writeText("test draft metadata") }
        val files = listOf(draft, backing, voice)
        val item = CreativeItem(CreativeKind.KARAOKE, "", "current", files.map {
            CreativePart(it.name, it.length(), it.extension.takeIf { extension -> extension == "mp3" })
        })
        val manifest = CreativeManifest(listOf(item))
        val archive = root.resolve("compressed.pxpc")
        val written = archive.outputStream().use {
            CreativeArchive.write(it, manifest, listOf(CreativeExportItem(item, files)), {}, {})
        }
        assertEquals(archive.length(), written)
        assertEquals("PISCES-CREATIVE-2\n", archive.inputStream().use { String(it.readNBytes(18)) })
        assertEquals(manifest, archive.inputStream().use(CreativeArchive::readManifest))
        val staging = root.resolve("stage").apply { mkdir() }
        val extracted = archive.inputStream().use { CreativeArchive.extract(it, manifest, staging, {}, {}).single() }
        assertTrue(files.zip(extracted).all { (source, output) -> sameCreativeFile(source, output, {}) })

        RandomAccessFile(archive, "rw").use {
            it.seek(16)
            it.write('1'.code)
        }
        assertFailsWith<CreativeArchive.Invalid> { archive.inputStream().use(CreativeArchive::readManifest) }
    }

    @Test
    fun longStemWavsVerifyAndRestoreWithNewUriAndGeneration() {
        val source = StemSource("content://media/external/audio/media/48", "Piece", 98_112, 10)
        val inputRoot = root.resolve("input")
        val store = StemStore(inputRoot)
        val output = store.createOutput(source)
        val frames = 8_000_000L
        for (track in listOf(output.vocals, output.accompaniment)) {
            RandomAccessFile(track, "rw").use {
                it.write(wavHeader(frames))
                it.setLength(44 + frames * 4)
            }
        }
        store.publish(source, output, frames)
        val files = listOf(inputRoot.resolve("${source.key}/manifest.json"), output.vocals, output.accompaniment)
        val item = CreativeItem(CreativeKind.STEMS, "Piece", source.key,
            listOf("manifest", "vocals", "accompaniment").zip(files).map { (name, file) -> CreativePart(name, file.length()) },
            CreativeSong("48", source.uri, "Piece.wav", "Piece", "Artist", "", 181_000, "hash", source.size, source.modified))
        val manifest = CreativeManifest(listOf(item))
        val archive = root.resolve("backup.pxpc")
        archive.outputStream().use { CreativeArchive.write(it, manifest, listOf(CreativeExportItem(item, files)), {}, {}) }
        assertTrue(archive.length() > 50 * 1024 * 1024)
        assertEquals(manifest, archive.inputStream().use(CreativeArchive::readManifest))
        archive.inputStream().use { CreativeArchive.verify(it, manifest, {}, {}) }

        val destination = root.resolve("restored")
        val rescanned = source.copy(uri = "content://media/external/audio/media/229", modified = 45)
        repeat(2) { attempt ->
            val staging = root.resolve("staging$attempt").apply { mkdir() }
            val staged = archive.inputStream().use { CreativeArchive.extract(it, manifest, staging, {}, {}).single() }
            val result = restoreStemFiles(destination, item, rescanned, item.parts.map { it.name }.zip(staged).toMap(), {})
            assertEquals(attempt == 0, result)
        }
        val result = assertNotNull(StemStore(destination).find(rescanned))
        assertEquals(output.directory.name, result.vocals.parentFile?.name)
        assertEquals(frames, result.frames)
        assertTrue(sameCreativeFile(output.vocals, result.vocals, {}))
        assertTrue(sameCreativeFile(output.accompaniment, result.accompaniment, {}))
        assertNull(StemStore(destination).find(source))
    }

    @Test
    fun rejectsDamagedTruncatedAndUnlistedDataAndCooperativelyCancels() {
        val source = root.resolve("favorites").apply { writeText("{\"tracks\":{\"123\":1},\"composers\":{}}") }
        val archive = root.resolve("backup.pxpc")
        val item = CreativeItem(CreativeKind.CLASSICAL, "", "favorites", listOf(CreativePart("favorites", source.length())))
        val manifest = CreativeManifest(listOf(item))
        fun write() = archive.outputStream().use { CreativeArchive.write(it, manifest, listOf(CreativeExportItem(item, listOf(source))), {}, {}) }
        fun verify() = archive.inputStream().use { CreativeArchive.verify(it, manifest, {}, {}) }
        write()
        val complete = archive.readBytes()
        archive.appendBytes(byteArrayOf(1))
        assertFailsWith<CreativeArchive.Invalid> { verify() }
        archive.writeBytes(complete.copyOf(complete.size - 3))
        assertFailsWith<CreativeArchive.Invalid> { verify() }
        archive.writeBytes(complete)
        RandomAccessFile(archive, "rw").use {
            it.seek(it.length() - 33)
            it.write(0)
        }
        assertFailsWith<CreativeArchive.Invalid> { verify() }
        write()
        assertFailsWith<CancellationException> {
            archive.inputStream().use { CreativeArchive.verify(it, manifest, { throw CancellationException() }, {}) }
        }
        val export = CreativeExportItem(item, listOf(source))
        assertTrue(source.setLastModified(source.lastModified() - 10_000))
        assertFailsWith<CreativeArchive.Changed> {
            archive.outputStream().use { CreativeArchive.write(it, manifest, listOf(export), {}, {}) }
        }
    }

    @Test
    fun savedVersionsKeepActiveIdNamesAndEditedEventsUnderRescannedSource() {
        val old = StemSource("content://media/9", "Song", 123, 1)
        val updated = old.copy(uri = "content://media/92", modified = 5)
        val dir = root.resolve("chord-versions")
        val store = AnalysisVersionStore(dir, ChordVersionData::encode, ChordVersionData::decode)
        val auto = ChordVersionData(ChordTimeline(1100, listOf(ChordSegment(0, assertNotNull(ChordSymbol.parse("C")),
            uncertain = false, edited = false)), key = null, fromAccompaniment = true), stemGeneration = "result-10")
        val edited = auto.copy(timeline = auto.timeline.copy(segments = listOf(
            ChordSegment(0, assertNotNull(ChordSymbol.parse("Am")), uncertain = false, edited = true),
        )), settings = ChordAnalysisSettings(changeRate = ChordChangeRate.SENSITIVE))
        val versions = AnalysisVersions("v2", listOf(
            AnalysisVersion("v1", "Initial", 10, auto), AnalysisVersion("v2", "Edited bridge", 15, edited),
        ))
        store.save("${old.key}.json", analysisSourceStamp(old.uri, old.size, old.modified), versions)
        val file = dir.resolve("${old.key}.json")
        val part = CreativeScorePart("chord-versions", file, old.key)
        assertTrue(part.matches(CreativeSong("9", old.uri, "", "Song", "", "", 1100, "hash", old.size, old.modified)))
        part.rewrite(updated)
        atomicCreativeMove(file, dir.resolve("${updated.key}.json"))
        val restored = store.load("${updated.key}.json", analysisSourceStamp(updated.uri, updated.size, updated.modified))
        assertEquals(versions, restored)
    }

    @Test
    fun rhythmRestoreRemapsMasterAndPreservesDerivedChartTakeSettingsAndScore() {
        val sourceRoot = root.resolve("rhythm-old")
        val source = RhythmLibraryStore(sourceRoot)
        val songId = "14"
        val chart = RhythmChart(source = RhythmChart.SOURCE_DSP, difficultyName = "Master",
            notes = listOf(RhythmNote(1, 500, 1)), durationMs = 1600)
        val master = source.saveMaster(songId, chart, nowMs = 2)
        val derived = source.importChart(songId, chart.copy(difficultyName = "Hard"), nowMs = 4,
            difficultyKey = "hard", parentChartId = master.chartId, masterGeneratedAtMs = master.importedAtMs)
        val take = RhythmTapTake(startedAt = "saved", hits = listOf(RhythmTapHit(501.4, "f")), hitCount = 1)
        val tapped = source.importTapChart(songId, chart.copy(source = RhythmChart.SOURCE_TAP), take, nowMs = 8)
        val settings = source.writeSettings(tapped.chartId, RhythmChartSettings.DEFAULT, nowMs = 9)
        val masterSettings = source.writeSettings(master.chartId, RhythmChartSettings.DEFAULT, nowMs = 10)
        source.recordScore(derived.chartId, 321)
        val catalog = source.backupCatalog().getValue(songId)
        val names = catalog.map { "charts/${it.chartId}.json" } +
            listOf("settings/${master.chartId}.json", "settings/${tapped.chartId}.json", "taps/${tapped.chartId}.tap.json")
        val files = names.map(sourceRoot::resolve)
        val item = CreativeItem(CreativeKind.RHYTHM, "Track", songId,
            names.zip(files).map { (name, file) -> CreativePart(name, file.length()) }, charts = catalog)
        val extraFile = item.parts.first().copy(name = "other/${master.chartId}.json")
        val invalid = item.copy(parts = item.parts + extraFile)
        assertFailsWith<CreativeArchive.Invalid> {
            CreativeArchive.write(OutputStream.nullOutputStream(), CreativeManifest(listOf(invalid)),
                listOf(CreativeExportItem(invalid, files + files.first())), {}, {})
        }
        val manifest = CreativeManifest(listOf(item))
        val archive = root.resolve("rhythm.pxpc")
        archive.outputStream().use { CreativeArchive.write(it, manifest, listOf(CreativeExportItem(item, files)), {}, {}) }
        assertEquals(manifest, archive.inputStream().use(CreativeArchive::readManifest))
        archive.inputStream().use { CreativeArchive.verify(it, manifest, {}, {}) }

        val destination = RhythmLibraryStore(root.resolve("rhythm-restored"))
        val newId = "118"
        fun restore(attempt: Int): Boolean? {
            val stage = root.resolve("stage-$attempt").apply { mkdir() }
            val files = archive.inputStream().use { CreativeArchive.extract(it, manifest, stage, {}, {}).single() }
            val parts = names.zip(files).toMap()
            return destination.restoreCharts(newId, catalog, parts, { a, b -> sameCreativeFile(a, b, {}) }, ::atomicCreativeMove)
        }

        assertEquals(true, restore(1))
        assertEquals(false, restore(2))
        val restored = destination.chartsForSong(newId)
        assertEquals(3, restored.size)
        assertTrue(destination.chartsForSong(songId).isEmpty())
        val newMaster = destination.masterChartId(newId)
        assertEquals(chart, destination.readChart(newMaster))
        assertEquals(masterSettings, destination.readSettings(newMaster))
        assertEquals(newMaster, restored.first { it.chartId == derived.chartId }.parentChartId)
        assertEquals(321, restored.first { it.chartId == derived.chartId }.bestScore)
        assertEquals(take, destination.readTapTake(tapped.chartId))
        assertEquals(settings, destination.readSettings(tapped.chartId))
        val replacement = chart.copy(difficultyName = "Newer master", notes = listOf(RhythmNote(1, 800, 1)))
        destination.saveMaster(newId, replacement, nowMs = 30)
        assertNull(restore(3))
        assertEquals(replacement, destination.readChart(newMaster))
    }

    @Test
    fun sealedAndLegacyKaraokeDraftsRestoreWithoutReplacingExistingWork() {
        val backing = root.resolve("backing.wav").apply { writeBytes(wavHeader(4) + ByteArray(16)) }
        val voice = root.resolve("voice.pcm").apply { writeBytes(ByteArray(8) { (it + 1).toByte() }) }
        val from = KaraokeDraftStore(root.resolve("draft-before"))
        val draft = from.seal("Practice", false, -3, backing, voice, KaraokePcmWindow(0, 0, 4), 0.6f)
        fun same(first: File, second: File) = sameCreativeFile(first, second, {})
        val store = KaraokeDraftStore(root.resolve("draft-after"))
        for (attempt in 0..1) {
            val directory = root.resolve("prepared-$attempt").apply { mkdir() }
            from.backupFiles().forEach { it.copyTo(directory.resolve(it.name)) }
            assertEquals(attempt == 0, store.restoreBackup(directory, ::same))
        }
        val restored = assertNotNull(store.load())
        assertEquals(draft.songTitle, restored.songTitle)
        assertEquals(draft.semitones, restored.semitones)
        assertEquals(draft.backingGain, restored.backingGain)
        assertTrue(same(draft.backing, restored.backing))
        assertTrue(same(assertNotNull(draft.voice), assertNotNull(restored.voice)))

        val legacy = backing.copyTo(root.resolve("legacy.wav"))
        assertNull(store.restoreLegacyBackup(legacy, "Legacy mix", ::same, {}))
        val legacyStore = KaraokeDraftStore(root.resolve("legacy"))
        assertEquals(true, legacyStore.restoreLegacyBackup(legacy, "Legacy mix", ::same, {}))
        val mix = assertNotNull(legacyStore.load())
        assertTrue(mix.legacyMix)
        assertTrue(same(backing, mix.backing))
        assertEquals(false, legacyStore.restoreLegacyBackup(backing, "Legacy mix", ::same, {}))
    }

    @Test
    fun reusedIdAndMetadataCannotBindToDifferentBytes() {
        val wrong = root.resolve("wrong.wav").apply { writeText("other audio") }
        val correct = root.resolve("new-name.wav").apply { writeText("actual source") }
        val context = mockk<Context>()
        val separation = mockk<StemSeparation>()
        val first = Song.emptySong().copy(id = "1", path = wrong.path, title = "Track", artist = "Artist", contentUriString = "old")
        val second = first.copy(id = "2", path = correct.path, contentUriString = "new")
        val ref = CreativeSong("1", first.contentUriString, first.path, first.title, first.artist, "",
            0, RhythmChartExport.audioFingerprint(context, second))
        assertNull(CreativeSongIndex(context, listOf(first), separation) {}.resolve(ref))
        assertEquals(second, CreativeSongIndex(context, listOf(first, second), separation) {}.resolve(ref))
        val duplicate = second.copy(id = "3", contentUriString = "newer")
        assertNull(CreativeSongIndex(context, listOf(first, second, duplicate), separation) {}.resolve(ref))
    }
}
