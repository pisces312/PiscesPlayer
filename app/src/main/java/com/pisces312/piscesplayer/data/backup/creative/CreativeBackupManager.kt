package com.pisces312.piscesplayer.data.backup.creative

import android.content.Context
import android.net.Uri
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.audio.mp3StorageAvailable
import com.pisces312.piscesplayer.data.chords.ChordRepository
import com.pisces312.piscesplayer.data.classical.ClassicalFavoritesStore
import com.pisces312.piscesplayer.data.database.MusicDao
import com.pisces312.piscesplayer.data.database.SourceType
import com.pisces312.piscesplayer.data.database.toSong
import com.pisces312.piscesplayer.data.karaoke.KaraokeDraftStore
import com.pisces312.piscesplayer.data.karaoke.karaokeWavFrames
import com.pisces312.piscesplayer.data.karaoke.legacyDraftName
import com.pisces312.piscesplayer.data.rhythm.RhythmChart
import com.pisces312.piscesplayer.data.rhythm.RhythmChartSettings
import com.pisces312.piscesplayer.data.rhythm.RhythmRepository
import com.pisces312.piscesplayer.data.rhythm.RhythmTapTake
import com.pisces312.piscesplayer.data.score.MelodyRepository
import com.pisces312.piscesplayer.data.score.OriginalAudioScoreRepository
import com.pisces312.piscesplayer.data.score.PianoRepository
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.stems.StemSource
import com.pisces312.piscesplayer.data.stems.StemStore
import com.pisces312.piscesplayer.data.stems.retainStemFiles
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber

internal data class CreativeExportPlan(
    val sources: List<CreativeExportItem>,
    val issues: List<CreativeIssue>,
    val canCompressStems: Boolean,
) {
    fun manifest(selected: Set<CreativeKind> = CreativeKind.entries.toSet()): CreativeManifest =
        CreativeManifest(sources.map { it.item }.filter { it.kind in selected }, exportIssues(selected))

    fun exportIssues(selected: Set<CreativeKind>): List<CreativeIssue> {
        val found = sources.mapTo(HashSet()) { it.item.kind }
        return issues.filter { it.kind in selected || it.kind !in found }
    }

    fun wavStemCount(selected: Set<CreativeKind>): Int =
        sources.count { it.item.kind in selected && it.hasWavStems }

    fun estimatedBytes(selected: Set<CreativeKind>, compressStems: Boolean): Long =
        sources.filter { it.item.kind in selected }.sumOf { source ->
            source.item.parts.sumOf { part ->
                if (compressStems && source.hasWavStems && part.name != "manifest") part.estimatedStemMp3Bytes()
                else part.size
            }
        }
}

internal data class CreativeRestoreResult(
    val restored: Int = 0,
    val present: Int = 0,
    val issues: List<CreativeIssue> = emptyList(),
)

@Singleton
internal class CreativeBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: MusicDao,
    private val separation: StemSeparation,
    private val melody: MelodyRepository,
    private val chords: ChordRepository,
    private val original: OriginalAudioScoreRepository,
    private val piano: PianoRepository,
    private val rhythm: RhythmRepository,
    private val classical: ClassicalFavoritesStore,
) {
    private val root get() = context.noBackupFilesDir
    private val stemsRoot get() = File(root, "stems")
    private val operation = Mutex()
    private val chartJson = Json { ignoreUnknownKeys = true }
    private val karaokeRoot get() = File(root, "karaoke-draft")
    private val karaokeStore get() = KaraokeDraftStore(karaokeRoot)

    suspend fun catalog(): CreativeExportPlan = withContext(Dispatchers.IO) {
        val check = { ensureActive() }
        val index = songIndex(check)
        val items = mutableListOf<CreativeExportItem>()
        val issues = mutableListOf<CreativeIssue>()

        fun add(
            kind: CreativeKind,
            label: String,
            key: String,
            files: Map<String, File>,
            identity: CreativeSong? = null,
            charts: List<com.pisces312.piscesplayer.data.rhythm.RhythmChartMeta> = emptyList(),
            mode: Boolean? = null,
        ) {
            if (files.isEmpty()) return
            val parts = files.map { (name, file) -> CreativePart(name, file.length(), file.extension.takeIf { it == "mp3" }) }
            items += CreativeExportItem(CreativeItem(kind, label, key, parts, identity, charts, mode), files.values.toList())
        }

        fun issue(kind: CreativeKind, label: String, type: CreativeIssueType = CreativeIssueType.INCOMPLETE) {
            issues += CreativeIssue(type, kind, label)
        }

        for (directory in stemsRoot.listFiles(File::isDirectory).orEmpty()) {
            check()
            val key = directory.name
            val song = index.byKey[key]
            for (kind in stemKinds) {
                val file = File(directory, stemManifestName(kind))
                if (!file.isFile) continue
                try {
                    val manifest = CreativeStemManifest(file, key, kind)
                    val source = StemSource(manifest.uri, "", manifest.size, manifest.modified)
                    val files = linkedMapOf("manifest" to file)
                    for (track in listOf("vocals", "accompaniment")) {
                        files[track] = File(directory, "${manifest.generation}/${manifest.trackName(track)}")
                            .also(manifest::validateTrack)
                    }
                    if (kind == CreativeKind.STEMS) require(StemStore(stemsRoot).find(source) != null)
                    val label = song?.title ?: manifest.uri
                    val stamp = song?.let(index::source)
                    val identity = song?.let { index.identity(it, stamp) }?.takeIf(manifest::matches)
                    if (identity?.fingerprint.isNullOrBlank()) issue(kind, label, CreativeIssueType.UNMATCHED)
                    add(kind, label, key, files, identity)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Timber.w(error, "Cannot back up stem generation")
                    issue(kind, song?.title ?: key)
                }
            }
        }

        for ((kind, slots) in scoreParts) {
            val keys = slots.flatMap { slot ->
                File(root, slot).listFiles(File::isFile).orEmpty().mapNotNull { file ->
                    val fileKey = if (slot == "piano-versions") file.name else file.name.removeSuffix(".json")
                    fileKey.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                }
            }.distinct()
            for (key in keys) {
                check()
                val song = index.byKey[key]
                val stamp = song?.let(index::source)
                val label = song?.title ?: key
                val identity = song?.let { index.identity(it, stamp) }
                val matched = linkedMapOf<String, File>()
                val unmatched = linkedMapOf<String, File>()
                for (slot in slots) {
                    val file = scoreFile(root, slot, key)
                    if (!file.isFile) continue
                    try {
                        val part = CreativeScorePart(slot, file, key)
                        (if (identity != null && part.matches(identity)) matched else unmatched)[slot] = file
                    } catch (error: Exception) {
                        Timber.w(error, "Cannot back up score data in %s", slot)
                        issue(kind, label)
                    }
                }
                val mode = if (kind == CreativeKind.ORIGINAL_SCORE) original.savedPianoMode(key) else null
                if (unmatched.isNotEmpty() || matched.isNotEmpty() && identity?.fingerprint.isNullOrBlank()) {
                    issue(kind, label, CreativeIssueType.UNMATCHED)
                }
                if ("piano-versions" in matched && "piano-events" !in matched) issue(kind, label)
                add(kind, label, key, matched, identity, mode = mode)
                add(kind, label, key, unmatched, mode = mode)
            }
        }

        val chartsRoot = File(context.filesDir, "rhythm")
        val catalog = try {
            rhythm.backupStore.backupCatalog()
        } catch (error: Exception) {
            Timber.w(error, "Cannot read rhythm backup catalog")
            issue(CreativeKind.RHYTHM, "library.json")
            emptyMap()
        }
        for ((id, charts) in catalog) {
            check()
            val song = index.byId[id]
            val label = song?.title ?: id
            val files = linkedMapOf<String, File>()
            val valid = charts.distinctBy { it.chartId }.filter { chart ->
                val chartId = chart.chartId
                if (!rhythmChartId.matches(chartId) || chart.songId != id ||
                    chart.parentChartId?.let { !rhythmChartId.matches(it) } == true) {
                    issue(CreativeKind.RHYTHM, chart.difficultyName)
                    return@filter false
                }
                val chartPath = "charts/$chartId.json"
                val chartFile = File(chartsRoot, chartPath)
                try {
                    require(chartFile.length() in 1..CreativeArchive.MAX_JSON_BYTES)
                    val decoded = chartJson.decodeFromString(RhythmChart.serializer(), chartFile.readText())
                    require(decoded.source == chart.source && decoded.noteCount() == chart.noteCount &&
                        decoded.durationMs == chart.durationMs && chart.bestScore >= 0)
                    files[chartPath] = chartFile
                } catch (_: Exception) {
                    issue(CreativeKind.RHYTHM, chart.difficultyName)
                    return@filter false
                }
                for (path in listOf("settings/$chartId.json", "taps/$chartId.tap.json")) {
                    val sidecar = File(chartsRoot, path)
                    if (!sidecar.exists()) continue
                    try {
                        require(sidecar.length() in 1..CreativeArchive.MAX_JSON_BYTES)
                        if (path.startsWith("settings/")) {
                            chartJson.decodeFromString(RhythmChartSettings.serializer(), sidecar.readText())
                        } else {
                            RhythmTapTake.fromJson(sidecar.readText())
                        }
                        files[path] = sidecar
                    } catch (_: Exception) {
                        issue(CreativeKind.RHYTHM, "$label · ${chart.difficultyName}")
                    }
                }
                true
            }
            val identity = song?.let { index.identity(it, null) }
            if (valid.isNotEmpty() && identity?.fingerprint.isNullOrBlank()) {
                issue(CreativeKind.RHYTHM, label, CreativeIssueType.UNMATCHED)
            }
            add(CreativeKind.RHYTHM, label, id, files, identity, valid)
        }

        val draft = karaokeStore.backupFiles()
        if (draft.isNotEmpty()) {
            add(CreativeKind.KARAOKE, "", "current", draft.associateBy(File::getName))
        } else if (File(karaokeRoot, "current").exists()) {
            issue(CreativeKind.KARAOKE, "")
        } else if (!File(root, "karaoke-legacy-checked").exists()) {
            val oldDrafts = context.cacheDir.listFiles { file -> file.isFile && legacyDraftName.matches(file.name) }
                .orEmpty().sortedByDescending(File::lastModified)
            val old = oldDrafts.firstOrNull { runCatching { karaokeWavFrames(it) > 0 }.getOrDefault(false) }
            if (old != null) add(CreativeKind.KARAOKE, "", "current", mapOf("legacy.wav" to old))
            if (oldDrafts.isNotEmpty() && old == null) issue(CreativeKind.KARAOKE, "")
        }
        CreativeExportPlan(items, issues, items.any { it.hasWavStems } && mp3StorageAvailable)
    }

    private suspend fun songIndex(check: () -> Unit): CreativeSongIndex {
        val songs = dao.getAllSongsList().asSequence().filter {
            it.sourceType == SourceType.LOCAL || it.sourceType == SourceType.USER_MIDI || it.sourceType == SourceType.CLASSICAL
        }.map { it.toSong() }.toList()
        return CreativeSongIndex(context, songs, separation, check)
    }

    fun availableBytes(): Long = root.usableSpace

    fun hasClassicalFavorites(): Boolean =
        classical.favoriteComposers.value.isNotEmpty() || classical.favoriteTracks.value.isNotEmpty()

    suspend fun export(
        uri: Uri,
        plan: CreativeExportPlan,
        selected: Set<CreativeKind>,
        compressStems: Boolean,
        compressionProgress: (Int, Int) -> Unit,
        progress: (Long, Long) -> Unit,
    ): Long = withContext(Dispatchers.IO) {
        operation.withLock {
            val sources = plan.sources.filter { it.item.kind in selected }.toMutableList()
            val staging = makeStaging()
            try {
                if (CreativeKind.CLASSICAL in selected && hasClassicalFavorites()) {
                    val file = File(staging, "favorites")
                    file.writeText(classical.backupFavorites().toString())
                    val item = CreativeItem(CreativeKind.CLASSICAL, "", "favorites",
                        listOf(CreativePart("favorites", file.length())))
                    sources += CreativeExportItem(item, listOf(file))
                }
                require(sources.isNotEmpty())
                val stemFiles = sources.filter { it.item.kind in stemKinds }
                    .flatMap { source -> source.item.parts.zip(source.files).filter { it.first.name != "manifest" }.map { it.second } }
                retainStemFiles(*stemFiles.toTypedArray()).use {
                    if (compressStems) {
                        val total = plan.wavStemCount(selected)
                        var completed = 0
                        for ((index, source) in sources.withIndex()) {
                            if (!source.hasWavStems) continue
                            compressionProgress(completed, total)
                            sources[index] = compressCreativeStems(source, staging) { ensureActive() }
                            completed++
                        }
                    }
                    val manifest = CreativeManifest(sources.map { it.item }, plan.exportIssues(selected))
                    val total = manifest.bytes
                    ensureActive()
                    progress(0, total)
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                    output.use {
                        CreativeArchive.write(it, manifest, sources, { ensureActive() }) { bytes -> progress(bytes, total) }
                    }
                }
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    suspend fun inspect(uri: Uri): CreativeManifest = withContext(Dispatchers.IO) {
        open(uri).use(CreativeArchive::readManifest)
    }

    suspend fun verify(uri: Uri, manifest: CreativeManifest, progress: (Long, Long) -> Unit) =
        withContext(Dispatchers.IO) {
            val total = manifest.bytes
            open(uri).use {
                CreativeArchive.verify(it, manifest, { ensureActive() }) { bytes -> progress(bytes, total) }
            }
        }

    suspend fun restore(
        uri: Uri,
        manifest: CreativeManifest,
        progress: (Long, Long) -> Unit,
        onApplying: () -> Unit,
        update: (CreativeRestoreResult) -> Unit,
    ): CreativeRestoreResult = withContext(Dispatchers.IO) {
        operation.withLock {
            if (manifest.stagingBytes > availableBytes()) throw CreativeArchive.Space()
            val staging = makeStaging()
            val check = { ensureActive() }
            try {
                val total = manifest.bytes
                val staged = open(uri).use {
                    CreativeArchive.extract(it, manifest, staging, check) { bytes -> progress(bytes, total) }
                }
                onApplying()
                val index = songIndex(check)
                val mappings = mutableMapOf<CreativeSong, com.pisces312.piscesplayer.data.model.Song?>()
                val issues = mutableListOf<CreativeIssue>()
                var restored = 0
                var present = 0
                for ((item, files) in manifest.items.zip(staged)) {
                    check()
                    val parts = item.parts.map(CreativePart::name).zip(files).toMap()
                    try {
                        val song = item.song?.let { mappings.getOrPut(it) { index.resolve(it) } }
                        val changed = when (item.kind) {
                            CreativeKind.CLASSICAL -> classical.restoreFavorites(creativeJson(parts.getValue("favorites")))
                            CreativeKind.KARAOKE -> restoreKaraoke(parts, check)
                            CreativeKind.RHYTHM -> {
                                if (song == null) throw Unmatched()
                                rhythm.backupStore.restoreCharts(song.id, item.charts, parts,
                                    { first, second -> sameCreativeFile(first, second, check) }, ::atomicCreativeMove)
                            }
                            else -> {
                                val source = song?.let(index::source) ?: throw Unmatched()
                                if (item.kind == CreativeKind.STEMS || item.kind == CreativeKind.LEGACY_STEMS) {
                                    restoreStemFiles(stemsRoot, item, source, parts, check)
                                } else {
                                    restoreScores(item, parts, source, check)
                                }
                            }
                        }
                        when (changed) {
                            true -> restored += item.count
                            false -> present += item.count
                            null -> issues += CreativeIssue(CreativeIssueType.CONFLICT, item.kind, item.label)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        val type = when (error) {
                            is Unmatched -> CreativeIssueType.UNMATCHED
                            is IllegalArgumentException, is org.json.JSONException -> CreativeIssueType.INVALID
                            else -> CreativeIssueType.FAILED
                        }
                        if (error !is Unmatched) Timber.w(error, "Could not restore %s", item.kind)
                        issues += CreativeIssue(type, item.kind, item.label)
                    }
                    update(CreativeRestoreResult(restored, present, issues.toList()))
                }
                CreativeRestoreResult(restored, present, issues.toList())
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    private suspend fun restoreScores(
        item: CreativeItem,
        parts: Map<String, File>,
        source: StemSource,
        check: () -> Unit,
    ): Boolean? {
        val old = requireNotNull(item.song)
        val targets = parts.map { (slot, file) ->
            check()
            val payload = CreativeScorePart(slot, file, item.key)
            require(payload.matches(old))
            payload.rewrite(source)
            file to scoreFile(root, slot, source.key)
        }
        fun install(): Boolean? {
            val absent = mutableListOf<Pair<File, File>>()
            for ((from, to) in targets) {
                if (!to.exists()) absent += from to to
                else if (!sameCreativeFile(from, to, check)) return null
            }
            // A notation catalog is only meaningful with the matching Transkun events.
            if ("piano-versions" in parts && "piano-events" !in parts) return null
            val added = mutableListOf<File>()
            try {
                for ((from, to) in absent) {
                    atomicCreativeMove(from, to)
                    added += to
                }
                if (item.kind == CreativeKind.ORIGINAL_SCORE) {
                    val mode = item.pianoMode ?: ("piano-events" in parts && "original-audio-transcriptions" !in parts)
                    original.restorePianoMode(source.key, mode)
                }
            } catch (error: Exception) {
                added.forEach(File::delete)
                throw error
            }
            return absent.isNotEmpty()
        }

        return when (item.kind) {
            CreativeKind.MELODY -> melody.withCreativeRestore(::install)
            CreativeKind.CHORDS -> chords.withCreativeRestore(::install)
            CreativeKind.ORIGINAL_SCORE -> original.withCreativeRestore { piano.withCreativeRestore(::install) }
            else -> error("Unexpected score kind")
        }
    }

    private fun restoreKaraoke(parts: Map<String, File>, check: () -> Unit): Boolean? {
        val same = { first: File, second: File -> sameCreativeFile(first, second, check) }
        if (!File(karaokeRoot, "current").exists() && !File(root, "karaoke-legacy-checked").exists() &&
            context.cacheDir.listFiles { file -> file.isFile && legacyDraftName.matches(file.name) }.orEmpty()
                .any { runCatching { karaokeWavFrames(it) > 0 }.getOrDefault(false) }) return null
        val legacy = parts["legacy.wav"]
        if (legacy != null) {
            return karaokeStore.restoreLegacyBackup(legacy, context.getString(R.string.karaoke_recording_title), same, check)
        }
        val prepared = File(parts.getValue("draft").parentFile, "karaoke")
        for ((name, from) in parts) atomicCreativeMove(from, File(prepared, name))
        return karaokeStore.restoreBackup(prepared, same, check)
    }

    private fun open(uri: Uri) = context.contentResolver.openInputStream(uri) ?: throw IOException()

    private fun makeStaging(): File {
        val directory = File(root, "creative-backup-stage")
        if (directory.exists()) check(directory.deleteRecursively())
        check(directory.mkdirs())
        return Files.createTempDirectory(directory.toPath(), "transfer-").toFile()
    }

    private class Unmatched : Exception()
}
