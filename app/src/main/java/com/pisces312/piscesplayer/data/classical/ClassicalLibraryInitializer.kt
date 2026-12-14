package com.pisces312.piscesplayer.data.classical

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.room.withTransaction
import com.pisces312.piscesplayer.data.database.PiscesPlayerDatabase
import com.pisces312.piscesplayer.data.score.downloadScoreModelArchive
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import com.pisces312.piscesplayer.data.database.AlbumEntity
import com.pisces312.piscesplayer.data.database.ArtistEntity
import com.pisces312.piscesplayer.data.database.EngagementDao
import com.pisces312.piscesplayer.data.database.MusicDao
import com.pisces312.piscesplayer.data.database.SongArtistCrossRef
import com.pisces312.piscesplayer.data.database.SongEntity
import com.pisces312.piscesplayer.data.database.SourceType
import com.pisces312.piscesplayer.data.model.ArtistRef
import com.pisces312.piscesplayer.data.database.serializeArtistRefs
import com.pisces312.piscesplayer.data.stats.PlaybackStatsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

private const val CLASSICAL_ZIP_BYTES = 2_945_741L
private const val CLASSICAL_ZIP_SHA256 = "02ecfe99fd1253efc106b1a4babda35d5fe9ed245bca9590864b4911be260f55"
private const val LEGACY_CLASSICAL_ZIP_BYTES = 2_926_382L
private const val LEGACY_CLASSICAL_ZIP_SHA256 = "ad03955b27df26b53048dc11d5023dc7c76b462b8edc94066ddf380ea87f1a3f"
internal const val CLASSICAL_ZIP_URL =
    "https://github.com/pisces312/sound-toolkit/releases/download/assets-classical-v1/classical-midi-v1.zip"

internal sealed interface ClassicalPackState {
    data object Checking : ClassicalPackState
    data object Missing : ClassicalPackState
    data class Downloading(val progress: Float?) : ClassicalPackState
    data object Ready : ClassicalPackState
    data object Failed : ClassicalPackState
}

@Singleton
class ClassicalLibraryInitializer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: PiscesPlayerDatabase,
    private val musicDao: MusicDao,
    private val engagementDao: EngagementDao,
    private val playbackStatsRepository: PlaybackStatsRepository,
    private val nameCatalog: ClassicalNameCatalog,
    private val workCatalog: ClassicalWorkCatalog,
    baseClient: OkHttpClient,
) {
    private val mutex = Mutex()
    private val client = baseClient.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    private val downloads = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    private val mutableState = MutableStateFlow<ClassicalPackState>(ClassicalPackState.Checking)
    internal val state = mutableState.asStateFlow()
    private val prefs get() = context.getSharedPreferences(ClassicalLibrary.PREFS_NAME, Context.MODE_PRIVATE)
    private val root get() = File(context.filesDir, ClassicalLibrary.EXTRACT_DIR_NAME)
    private val backup get() = File(context.filesDir, ClassicalLibrary.EXTRACT_DIR_NAME + ".previous")

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    purgeListeningDataOnce(prefs)
                    if (!root.exists() && backup.exists()) move(backup, root)
                    val local = readPack(root) ?: run {
                        val previous = readPack(backup) ?: return@run null
                        root.deleteRecursively()
                        move(backup, root)
                        previous
                    }
                    if (local != null) {
                        if (prefs.getString(ClassicalLibrary.PREF_PACK_HASH, null) != local.hash ||
                            musicDao.getClassicalSongIds().size != local.tracks.size
                        ) register(local)
                        else loadCatalogs()
                        backup.deleteRecursively()
                    }
                    mutableState.value = if (local == null) ClassicalPackState.Missing else ClassicalPackState.Ready
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Timber.w(failure, "Could not restore the classical library")
                    mutableState.value = ClassicalPackState.Failed
                }
            }
        }
    }

    @Synchronized
    internal fun download() = startInstall { archive ->
        downloadScoreModelArchive(client, archive, CLASSICAL_ZIP_URL, CLASSICAL_ZIP_BYTES, CLASSICAL_ZIP_SHA256) {
            mutableState.value = ClassicalPackState.Downloading(it)
        }
    }

    @Synchronized
    internal fun importPack(uri: Uri) = startInstall { archive ->
        val job = currentCoroutineContext()
        val hash = MessageDigest.getInstance("SHA-256")
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            archive.outputStream().use { output ->
                copyBounded(input, CLASSICAL_ZIP_BYTES, { job.ensureActive() }) { bytes, count ->
                    hash.update(bytes, 0, count)
                    output.write(bytes, 0, count)
                }
            }
        }
        val expectedHash = when (archive.length()) {
            CLASSICAL_ZIP_BYTES -> CLASSICAL_ZIP_SHA256
            LEGACY_CLASSICAL_ZIP_BYTES -> LEGACY_CLASSICAL_ZIP_SHA256
            else -> error("Unexpected classical pack size")
        }
        check(hash.digest().joinToString("") { "%02x".format(it) } == expectedHash) {
            "Classical pack checksum mismatch"
        }
    }

    @Synchronized
    internal fun cancelDownload() {
        downloadJob?.cancel()
    }

    private fun startInstall(fetch: suspend (File) -> Unit) {
        if (downloadJob?.isCompleted == false || state.value == ClassicalPackState.Ready) return
        mutableState.value = ClassicalPackState.Downloading(null)
        downloadJob = downloads.launch {
            try {
                mutex.withLock {
                    if (state.value != ClassicalPackState.Ready) {
                        val archive = File.createTempFile("classical-", ".zip.part", context.cacheDir)
                        try {
                            fetch(archive)
                            mutableState.value = ClassicalPackState.Downloading(null)
                            install(archive)
                            mutableState.value = ClassicalPackState.Ready
                        } finally {
                            archive.delete()
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                if (state.value != ClassicalPackState.Ready) mutableState.value = ClassicalPackState.Missing
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Classical library installation failed")
                mutableState.value = ClassicalPackState.Failed
            }
        }
    }

    private data class Pack(val hash: String, val tracks: List<ClassicalTrack>)

    private fun readPack(directory: File): Pack? = runCatching {
        val hash = ClassicalLibrary.parsePackHash(File(directory, ClassicalLibrary.PACK_ENTRY).readText())
            ?: return null
        val tracks = ClassicalLibrary.parseIndex(File(directory, ClassicalLibrary.INDEX_ENTRY).readText())
        if (tracks.isEmpty() || tracks.any { !File(directory, it.file).isFile }) return null
        Pack(hash, tracks)
    }.getOrNull()

    private suspend fun install(archive: File) {
        val job = currentCoroutineContext()
        val staging = Files.createTempDirectory(context.filesDir.toPath(), "classical-staging-").toFile()
        try {
            val allowed = setOf(ClassicalLibrary.INDEX_ENTRY, ClassicalLibrary.PACK_ENTRY,
                ClassicalLibrary.NAMES_ENTRY, "CLASSICAL_LICENSES.md")
            val names = mutableSetOf<String>()
            var remaining = 20L * 1024 * 1024
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    job.ensureActive()
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    check(!entry.isDirectory && !name.contains('/') && !name.contains('\\') &&
                        !name.contains("..") && (name in allowed || name.endsWith(".mid")) && names.add(name)
                    ) { "Unexpected classical zip entry" }
                    File(staging, name).outputStream().use { output ->
                        remaining -= copyBounded(zip, remaining, { job.ensureActive() }) { bytes, count ->
                            output.write(bytes, 0, count)
                        }
                    }
                    zip.closeEntry()
                }
            }
            check(names.containsAll(allowed))
            val pack = checkNotNull(readPack(staging))
            job.ensureActive()
            backup.deleteRecursively()
            if (root.exists()) move(root, backup)
            try {
                move(staging, root)
                register(pack)
            } catch (failure: Throwable) {
                root.deleteRecursively()
                if (backup.exists()) move(backup, root)
                throw failure
            }
            backup.deleteRecursively()
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    private suspend fun register(pack: Pack) {
        val (packHash, tracks) = pack
    // ---- 3. inject into Room ------------------------------------------
        val now = System.currentTimeMillis()
        val composers = LinkedHashMap<String, MutableList<ClassicalTrack>>()
        tracks.forEach { composers.getOrPut(it.composer) { mutableListOf() }.add(it) }

        val artists = composers.map { (composer, group) ->
            ArtistEntity(
                id = group.first().artistId,
                name = composer,
                trackCount = group.size
            )
        }
        val albums = composers.map { (composer, group) ->
            AlbumEntity(
                id = group.first().albumId,
                title = group.first().albumName,
                artistName = composer,
                artistId = group.first().artistId,
                albumArtUriString = null,
                songCount = group.size,
                dateAdded = now,
                year = 0,
                albumArtist = composer
            )
        }
        val songs = tracks.map { t ->
            SongEntity(
                id = t.id,
                title = t.titleZh.ifBlank { t.title },
                artistName = t.composer,
                artistId = t.artistId,
                albumArtist = t.composer,
                albumArtistId = t.artistId,
                albumName = t.albumName,
                albumId = t.albumId,
                contentUriString = ClassicalLibrary.contentUri(t.id),
                albumArtUriString = null,
                duration = t.durationMs,
                genre = null,
                filePath = File(root, t.file).absolutePath,
                parentDirectoryPath = root.absolutePath,
                dateAdded = now,
                mimeType = "audio/midi",
                sourceType = SourceType.CLASSICAL,
                artistsJson = serializeArtistRefs(
                    listOf(ArtistRef(id = t.artistId, name = t.composer, isPrimary = true))
                )
            )
        }
        val crossRefs = tracks.map {
            SongArtistCrossRef(songId = it.id, artistId = it.artistId, isPrimary = true)
        }

        database.withTransaction {
            val expectedIds = tracks.map { it.id }.toSet()
            val staleIds = musicDao.getClassicalSongIds().filter { it !in expectedIds }
            if (staleIds.isNotEmpty()) musicDao.deleteSongsAndRelatedData(staleIds)
            musicDao.insertMusicData(songs, albums, artists)
            musicDao.insertSongArtistCrossRefs(crossRefs)
            musicDao.refreshAlbumSongCounts()
            musicDao.refreshArtistTrackCounts()
        }

        // ---- 5. done; only now is the pack hash written --------------------
        prefs.edit().putString(ClassicalLibrary.PREF_PACK_HASH, packHash).apply()
        Timber.d(
            "Classical library installed: %d tracks, %d composers (pack %s)",
            tracks.size, composers.size, packHash.take(12)
        )
        loadCatalogs()
    }

    private fun loadCatalogs() {
        loadNames(root)
        loadWorks(root)
    }

    /** 装载运行时曲名目录（每次启动都要装，含快速路径）。 */
    private fun loadNames(root: File) {
        val namesFile = File(root, ClassicalLibrary.NAMES_ENTRY)
        if (!namesFile.exists()) return
        runCatching {
            nameCatalog.load(ClassicalLibrary.parseNames(namesFile.readText()))
        }.onFailure { Timber.e(it, "Failed to load %s", ClassicalLibrary.NAMES_ENTRY) }
    }

    /**
     * 装载作品分组目录（每次启动都要装，含快速路径）。作品分组由
     * [ClassicalWorkDeriver] 从 index 运行时派生（见 plan §B4 P0）。
     */
    private fun loadWorks(root: File) {
        val indexFile = File(root, ClassicalLibrary.INDEX_ENTRY)
        if (!indexFile.exists()) return
        runCatching {
            workCatalog.load(ClassicalLibrary.parseIndex(indexFile.readText()))
        }.onFailure { Timber.e(it, "Failed to load %s work catalog", ClassicalLibrary.INDEX_ENTRY) }
    }

    /**
     * Built-in tracks are excluded from listening stats at record time
     * (MusicService.syncLocalListeningStatsFromPlayer). This one-shot cleanup removes
     * engagement rows and playback-stat events recorded before that exclusion existed
     * (e.g. early verification plays), keeping built-ins out of stats / recently played /
     * AI sampling retroactively. Runs on every code path but is flag-guarded.
     */
    private suspend fun purgeListeningDataOnce(prefs: SharedPreferences) {
        if (prefs.getBoolean(ClassicalLibrary.PREF_STATS_PURGE_DONE, false)) return
        engagementDao.deleteEngagementsAtOrAbove(ClassicalLibrary.SONG_ID_BASE)
        playbackStatsRepository.purgeEventsWithSongIdAtLeast(ClassicalLibrary.SONG_ID_BASE)
        prefs.edit().putBoolean(ClassicalLibrary.PREF_STATS_PURGE_DONE, true).apply()
        Timber.d("Purged pre-exclusion listening stats for built-in classical tracks")
    }
}

private inline fun copyBounded(
    input: InputStream, limit: Long, checkCancellation: () -> Unit, write: (ByteArray, Int) -> Unit,
): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        checkCancellation()
        val count = input.read(buffer)
        if (count < 0) return total
        total += count
        check(total <= limit) { "Classical resource exceeds size limit" }
        write(buffer, count)
    }
}
