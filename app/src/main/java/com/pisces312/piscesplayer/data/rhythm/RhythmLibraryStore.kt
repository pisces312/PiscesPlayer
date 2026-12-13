/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026, storage layer designed for PixelPlayerOSS
 * (docs/rhythm-game-integration-plan.md §4.2).
 */
package com.pisces312.piscesplayer.data.rhythm

import io.github.pisces312.rhythm.OsuManiaParser
import io.github.pisces312.rhythm.RhythmChart
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json

/**
 * File-backed chart library under [rootDir]:
 * `library.json` (songId -> chart metadata), immutable `charts/<chartId>.json`, and per-chart
 * playback settings in `settings/<chartId>.json` (same base name, sibling directory).
 *
 * The master chart is the one deliberate exception to content addressing: its id is derived from
 * the song, so regenerating rewrites the same file instead of piling up near-identical copies.
 * See `docs/rhythm-chart-ladder-plan.md` §6.2.
 *
 * Kept free of Android types so the identity/idempotency rules are JVM-testable
 * ([RhythmRepository] only adds SAF reading on top).
 */
internal class RhythmLibraryStore(private val rootDir: File) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val chartsDir: File
        get() = File(rootDir, CHARTS_DIR).also { it.mkdirs() }

    private val settingsDir: File
        get() = File(rootDir, SETTINGS_DIR)

    private val tapsDir: File
        get() = File(rootDir, TAPS_DIR).also { it.mkdirs() }

    private val indexFile: File
        get() = File(rootDir, INDEX_FILE)

    /** Parse and store an osu!mania 4K chart; re-importing the same text is idempotent. */
    fun importText(
        songId: String,
        text: String,
        nowMs: Long = System.currentTimeMillis(),
    ): RhythmChartMeta {
        val chart = OsuManiaParser.parse(text)
        // Id stays derived from the .osu text on purpose: switching it to the serialized chart
        // would re-key every already imported chart and drop its best score.
        return persist(songId, chart, contentId(text), nowMs)
    }

    /**
     * Store a chart produced in memory: a derived difficulty or, before the ladder existed, a
     * whole generated chart.
     *
     * Unlike [importText] the id is derived from the serialized chart, so re-deriving with
     * different parameters yields a new chart while an identical run stays idempotent. Derived
     * charts carry a timestamp in their name, so distinct results can coexist for one song.
     * An identical result refreshes its master revision while preserving the score.
     */
    fun importChart(
        songId: String,
        chart: RhythmChart,
        nowMs: Long = System.currentTimeMillis(),
        difficultyKey: String? = null,
        difficultyGridDiv: Int? = null,
        parentChartId: String? = null,
        masterGeneratedAtMs: Long? = null,
    ): RhythmChartMeta {
        require(chart.source != RhythmChart.SOURCE_OSU) {
            "osu charts must be imported through importText"
        }
        val body = json.encodeToString(RhythmChart.serializer(), chart)
        return persist(
            songId = songId,
            chart = chart,
            chartId = contentId(body),
            nowMs = nowMs,
            difficultyKey = difficultyKey,
            difficultyGridDiv = difficultyGridDiv,
            parentChartId = parentChartId,
            masterGeneratedAtMs = masterGeneratedAtMs,
        )
    }

    /**
     * Write the one master chart of [songId], replacing whatever was stored before.
     *
     * Two consequences are deliberate: the id is derived from the song (so an osu import and a
     * master can never collide), and the old best score is dropped — its notes are gone, so
     * keeping the score would advertise a result nobody can reproduce.
     */
    fun saveMaster(
        songId: String,
        chart: RhythmChart,
        nowMs: Long = System.currentTimeMillis(),
    ): RhythmChartMeta = synchronized(writeLock) {
        require(chart.source != RhythmChart.SOURCE_OSU) {
            "osu charts must be imported through importText"
        }
        val chartId = masterChartId(songId)
        writeAtomic(
            File(chartsDir, "$chartId.json"),
            json.encodeToString(RhythmChart.serializer(), chart),
        )

        val library = readLibrary()
        val songCharts = library.songs.getOrPut(songId) { mutableListOf() }
        val meta = RhythmChartMeta(
            chartId = chartId,
            songId = songId,
            source = chart.source,
            difficultyName = chart.difficultyName,
            noteCount = chart.noteCount(),
            averageNps = chart.averageNps(),
            durationMs = chart.durationMs,
            importedAtMs = nowMs,
            difficultyKey = RhythmChart.DIFFICULTY_RAW,
        )
        val index = songCharts.indexOfFirst { it.chartId == chartId }
        if (index >= 0) songCharts[index] = meta else songCharts += meta
        writeLibrary(library)
        return meta
    }

    /**
     * Store a hand-tapped chart ([RhythmChart.SOURCE_TAP]) and keep its raw take as a sidecar.
     *
     * Same idempotency story as [importChart]: the id comes from the serialized chart, so
     * re-saving identical content is a no-op while a new take gets its own entry. The take
     * itself is preserved verbatim for export/PC analysis (manual-tap-chart-mobile-plan.md §6).
     */
    fun importTapChart(
        songId: String,
        chart: RhythmChart,
        take: RhythmTapTake? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): RhythmChartMeta = synchronized(writeLock) {
        require(chart.source == RhythmChart.SOURCE_TAP) {
            "importTapChart only stores tap charts"
        }
        val meta = importChart(songId = songId, chart = chart, nowMs = nowMs)
        if (take != null) {
            writeAtomic(File(tapsDir, "${meta.chartId}.tap.json"), take.toJson())
        }
        return meta
    }

    /** The raw take recorded for [chartId], or null when none was kept (or it is unreadable). */
    fun readTapTake(chartId: String): RhythmTapTake? {
        val file = File(tapsDir, "$chartId.tap.json")
        if (!file.isFile) return null
        return runCatching {
            RhythmTapTake.fromJson(file.readText())
        }.getOrNull()
    }

    private fun persist(
        songId: String,
        chart: RhythmChart,
        chartId: String,
        nowMs: Long,
        difficultyKey: String? = null,
        difficultyGridDiv: Int? = null,
        parentChartId: String? = null,
        masterGeneratedAtMs: Long? = null,
    ): RhythmChartMeta = synchronized(writeLock) {
        val chartFile = File(chartsDir, "$chartId.json")
        if (!chartFile.isFile) {
            writeAtomic(chartFile, json.encodeToString(RhythmChart.serializer(), chart))
        }

        val library = readLibrary()
        val songCharts = library.songs.getOrPut(songId) { mutableListOf() }
        val existing = songCharts.firstOrNull { it.chartId == chartId }
        if (existing == null) {
            songCharts += RhythmChartMeta(
                chartId = chartId,
                songId = songId,
                source = chart.source,
                difficultyName = chart.difficultyName,
                noteCount = chart.noteCount(),
                averageNps = chart.averageNps(),
                durationMs = chart.durationMs,
                importedAtMs = nowMs,
                difficultyKey = difficultyKey,
                difficultyGridDiv = difficultyGridDiv,
                parentChartId = parentChartId,
                masterGeneratedAtMs = masterGeneratedAtMs,
            )
        } else {
            // Re-import: keep best score, refresh the song binding and any supplied revision.
            songCharts[songCharts.indexOf(existing)] = existing.copy(
                songId = songId,
                parentChartId = parentChartId ?: existing.parentChartId,
                masterGeneratedAtMs = masterGeneratedAtMs ?: existing.masterGeneratedAtMs,
            )
        }
        writeLibrary(library)
        return songCharts.first { it.chartId == chartId }
    }

    fun chartsForSong(songId: String): List<RhythmChartMeta> =
        readLibrary().songs[songId].orEmpty().sortedBy { it.importedAtMs }

    /** Lightweight metadata for song pickers; chart bodies stay on disk. */
    fun chartCatalog(): Map<String, List<RhythmChartMeta>> =
        readLibrary().songs.mapValues { (_, charts) -> charts.toList() }

    fun readChart(chartId: String): RhythmChart? {
        val file = File(chartsDir, "$chartId.json")
        if (!file.isFile) return null
        return runCatching {
            json.decodeFromString(RhythmChart.serializer(), file.readText())
        }.getOrNull()
    }

    /** Delete the imported copy and its score; the original .osu file is untouched. */
    fun delete(songId: String, chartId: String): Boolean = synchronized(writeLock) {
        val library = readLibrary()
        val songCharts = library.songs[songId] ?: return false
        val removed = songCharts.removeAll { it.chartId == chartId }
        if (!removed) return false
        if (songCharts.isEmpty()) library.songs.remove(songId)
        writeLibrary(library)
        if (!isChartReferenced(library, chartId)) {
            File(chartsDir, "$chartId.json").delete()
        }
        // Settings are per chart, so they go with it. A failed delete must not block removing
        // the chart — a corrupt sidecar would otherwise make the entry undeletable.
        File(settingsDir, "$chartId.json").delete()
        File(tapsDir, "$chartId.tap.json").delete()
        return true
    }

    /** Playback settings for [chartId]; missing or unreadable files fall back to defaults. */
    fun readSettings(chartId: String): RhythmChartSettings {
        val file = File(settingsDir, "$chartId.json")
        if (!file.isFile) return RhythmChartSettings.DEFAULT
        return runCatching {
            json.decodeFromString(RhythmChartSettings.serializer(), file.readText()).clamped()
        }.getOrDefault(RhythmChartSettings.DEFAULT)
    }

    /** Persist playback settings; returns what actually landed on disk. */
    fun writeSettings(
        chartId: String,
        settings: RhythmChartSettings,
        nowMs: Long = System.currentTimeMillis(),
    ): RhythmChartSettings = synchronized(writeLock) {
        val stored = settings.clamped().copy(updatedAtMs = nowMs)
        writeAtomic(
            File(settingsDir, "$chartId.json"),
            json.encodeToString(RhythmChartSettings.serializer(), stored),
        )
        return stored
    }

    /** Best score only ever increases; returns true when a new record was stored. */
    fun recordScore(chartId: String, score: Int): Boolean = synchronized(writeLock) {
        if (score < 0) return false
        val library = readLibrary()
        val meta = library.songs.values.asSequence()
            .flatten()
            .firstOrNull { it.chartId == chartId }
            ?: return false
        if (score <= meta.bestScore) return false
        meta.bestScore = score
        writeLibrary(library)
        return true
    }

    fun backupCatalog(): Map<String, List<RhythmChartMeta>> = synchronized(writeLock) {
        readBackupIndex().songs.mapValues { (_, charts) -> charts.toList() }
    }

    private fun readBackupIndex(): RhythmLibraryData {
        if (!indexFile.exists()) return RhythmLibraryData()
        require(indexFile.length() in 1..16L * 1024 * 1024)
        return json.decodeFromString(RhythmLibraryData.serializer(), indexFile.readText()).also {
            require(it.schemaVersion == 1)
        }
    }

    fun restoreCharts(
        songId: String,
        charts: List<RhythmChartMeta>,
        parts: Map<String, File>,
        sameFile: (File, File) -> Boolean,
        move: (File, File) -> Unit,
    ): Boolean? = synchronized(writeLock) {
        val library = readBackupIndex()
        val entries = library.songs.getOrPut(songId) { mutableListOf() }
        val masterId = masterChartId(songId)
        fun mappedId(id: String): String = if (id.startsWith("raw-")) masterId else id

        val additions = mutableListOf<Pair<File, File>>()
        val updated = entries.toMutableList()
        var sidecarConflict = false
        var masterConflict = false
        for (original in charts) {
            val oldId = original.chartId
            val id = mappedId(oldId)
            val meta = original.copy(songId = songId, chartId = id, parentChartId = original.parentChartId?.let(::mappedId))
            val index = updated.indexOfFirst { it.chartId == id }
            val existing = updated.getOrNull(index)
            val chart = parts.getValue("$CHARTS_DIR/$oldId.json")
            val target = File(chartsDir, "$id.json")
            val parsed = json.decodeFromString(RhythmChart.serializer(), chart.readText())
            require(parsed.source == meta.source && parsed.noteCount() == meta.noteCount &&
                parsed.durationMs == meta.durationMs && meta.bestScore >= 0)
            if (target.exists() && !sameFile(chart, target)) {
                if (id == masterId) masterConflict = true
                else return null
            }
            if (id == masterId && existing != null && existing.importedAtMs != meta.importedAtMs) masterConflict = true
            if (!target.exists()) additions += chart to target
            for ((dir, suffix) in listOf(SETTINGS_DIR to ".json", TAPS_DIR to ".tap.json")) {
                val sidecar = parts["$dir/$oldId$suffix"] ?: continue
                if (dir == SETTINGS_DIR) json.decodeFromString(RhythmChartSettings.serializer(), sidecar.readText())
                else RhythmTapTake.fromJson(sidecar.readText())
                val destination = File(rootDir, "$dir/$id$suffix")
                if (!destination.exists()) additions += sidecar to destination
                else if (!sameFile(sidecar, destination)) sidecarConflict = true
            }
            if (existing == null) updated += meta
            else if (existing.bestScore < meta.bestScore) updated[index] = existing.copy(bestScore = meta.bestScore)
        }
        if (masterConflict || sidecarConflict) return null
        if (additions.isEmpty() && updated == entries) return false
        library.songs[songId] = updated
        val added = mutableListOf<File>()
        try {
            for ((source, target) in additions) {
                move(source, target)
                added += target
            }
            val staging = File.createTempFile("rhythm-index-", ".tmp", rootDir)
            try {
                staging.writeText(json.encodeToString(RhythmLibraryData.serializer(), library))
                java.nio.file.Files.move(staging.toPath(), indexFile.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } finally {
                staging.delete()
            }
        } catch (error: Exception) {
            added.forEach(File::delete)
            throw error
        }
        return true
    }

    private fun readLibrary(): RhythmLibraryData {
        if (!indexFile.isFile) return RhythmLibraryData()
        // A corrupt index must not take the chart files down with it.
        return runCatching {
            json.decodeFromString(RhythmLibraryData.serializer(), indexFile.readText())
        }.getOrElse { RhythmLibraryData() }
    }

    private fun writeLibrary(library: RhythmLibraryData) {
        writeAtomic(indexFile, json.encodeToString(RhythmLibraryData.serializer(), library))
    }

    private fun isChartReferenced(library: RhythmLibraryData, chartId: String): Boolean =
        library.songs.values.any { songCharts -> songCharts.any { it.chartId == chartId } }

    private fun writeAtomic(target: File, content: String) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(content)
        if (!temp.renameTo(target)) {
            target.writeText(content)
            temp.delete()
        }
    }

    /** Content hash: the same chart bound to two songs shares one file. */
    private fun contentId(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /**
     * The master is keyed by song, not by content: it must stay the same file across
     * regenerations, and it shares `charts/` with every other song's charts.
     */
    fun masterChartId(songId: String): String = "raw-" + contentId(songId).take(12)

    companion object {
        private val writeLock = Any()
        const val ROOT_DIR = "rhythm"
        private const val CHARTS_DIR = "charts"
        private const val SETTINGS_DIR = "settings"
        private const val TAPS_DIR = "taps"
        private const val INDEX_FILE = "library.json"
    }
}
