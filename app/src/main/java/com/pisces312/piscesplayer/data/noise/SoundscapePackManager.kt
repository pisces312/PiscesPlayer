/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026 for PiscesPlayer
 * (design/piscesplayer docs/soundscape-pack-download-plan.md §3.2).
 */
package com.pisces312.piscesplayer.data.noise

import android.content.Context
import android.net.Uri
import com.pisces312.piscesplayer.data.score.downloadScoreModelArchive
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import timber.log.Timber

internal const val SOUNDSCAPE_ZIP_URL =
    "https://github.com/pisces312/sound-toolkit/releases/download/assets-soundscape-v1/soundscape-pack-v1.zip"

/** Pinned `soundscape-pack-v1.zip` identity published in release `assets-soundscape-v1`. */
internal const val SOUNDSCAPE_ZIP_BYTES = 7_650_531L
internal const val SOUNDSCAPE_ZIP_SHA256 = "9bd817ba50aa85b9e39681ac1488c80ef67ebbf74362a3eecb123ac6de863360"

/** First v1 build whose Windows-created zip used '\' entry separators; normalized safely on install. */
private const val LEGACY_SOUNDSCAPE_ZIP_SHA256 =
    "76a413fa9888d1dc38c36bed1a8caf48b8ab6582c84aea3de56fe9e296d4105e"

enum class SoundscapePackFailureStage { DOWNLOAD, IMPORT, INSTALL }

sealed interface SoundscapePackState {
    data object Checking : SoundscapePackState
    data object Missing : SoundscapePackState
    data class Downloading(val progress: Float?) : SoundscapePackState
    data object Ready : SoundscapePackState
    data class Failed(val stage: SoundscapePackFailureStage) : SoundscapePackState
}

/**
 * Pure-JVM validation and atomic installation of `soundscape-pack-v1.zip`.
 * Extracted from [SoundscapePackManager] so zip-slip, entry-size, suffix and
 * index-schema rules can be unit-tested without an Android runtime.
 */
internal object SoundscapePackInstaller {
    const val INDEX_ENTRY = "soundscape_index.json"
    const val LICENSES_ENTRY = "SOUNDSCAPE_LICENSES.md"
    const val EXTRACT_DIR_NAME = "soundscape-pack"

    private const val MAX_ENTRIES = 128
    private const val MAX_UNCOMPRESSED_BYTES = 64L * 1024 * 1024
    private const val MAX_ENTRY_BYTES = 16L * 1024 * 1024

    fun readPack(root: File): List<SoundscapeSoundDef>? = runCatching {
        val indexFile = File(root, INDEX_ENTRY)
        if (!indexFile.isFile) return null
        val index = parseSoundscapePackIndex(indexFile.readText(StandardCharsets.UTF_8))
        if (index.sounds.isEmpty()) return null
        if (index.sounds.any { def -> def.files.any { !File(root, it).isFile } }) return null
        index.sounds
    }.getOrNull()

    fun install(
        archive: File,
        filesDir: File,
        ensureActive: () -> Unit = {},
    ): List<SoundscapeSoundDef> {
        val staging = Files.createTempDirectory(filesDir.toPath(), "soundscape-staging-").toFile()
        try {
            val names = mutableSetOf<String>()
            var remaining = MAX_UNCOMPRESSED_BYTES
            var entryCount = 0
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    ensureActive()
                    val entry = zip.nextEntry ?: break
                    val rawName = entry.name
                    check(++entryCount <= MAX_ENTRIES) { "Too many entries in soundscape pack" }
                    // Windows archivers (including .NET Framework ZipFile and Explorer's
                    // "Send to compressed folder") write '\' separators; normalize them
                    // before applying the same zip-slip and whitelist checks.
                    val name = rawName.replace('\\', '/')
                    check(!entry.isDirectory && isSafeEntryName(name) && names.add(name)) {
                        "Unexpected soundscape zip entry: $rawName"
                    }
                    val outFile = File(staging, name)
                    check(outFile.canonicalPath.startsWith(staging.canonicalPath + File.separator)) {
                        "Zip-slip entry rejected: $name"
                    }
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { output ->
                        remaining -= copyBounded(zip, minOf(MAX_ENTRY_BYTES, remaining), ensureActive) { buf, count ->
                            output.write(buf, 0, count)
                        }
                    }
                    zip.closeEntry()
                }
            }
            check(INDEX_ENTRY in names && LICENSES_ENTRY in names) {
                "Soundscape pack is missing its index or license file"
            }
            val sounds = checkNotNull(readPack(staging)) { "Invalid soundscape pack index or missing clips" }
            ensureActive()

            val root = File(filesDir, EXTRACT_DIR_NAME)
            val backup = File(filesDir, "$EXTRACT_DIR_NAME.previous")
            backup.deleteRecursively()
            if (root.exists()) move(root, backup)
            try {
                move(staging, root)
            } catch (failure: Throwable) {
                root.deleteRecursively()
                if (backup.exists()) move(backup, root)
                throw failure
            }
            backup.deleteRecursively()
            return sounds
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun isSafeEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || '\\' in name || ".." in name || ':' in name) {
            return false
        }
        return when {
            name == INDEX_ENTRY || name == LICENSES_ENTRY -> true
            name.startsWith("loops/") && name.endsWith(".ogg") -> name.count { it == '/' } == 1
            name.startsWith("events/") && name.endsWith(".ogg") -> name.count { it == '/' } == 2
            else -> false
        }
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }
}

/**
 * Manages the optional downloadable sleep-soundscape pack: verified GitHub
 * Releases download, SAF zip import (identical size + SHA-256 verification),
 * staging-directory install with atomic swap, and catalog publication.
 * Mirrors [com.pisces312.piscesplayer.data.classical.ClassicalLibraryInitializer].
 */
@Singleton
class SoundscapePackManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalog: SoundscapeSoundCatalog,
    baseClient: OkHttpClient,
) {
    private val mutex = Mutex()
    private val client = baseClient.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    private val downloads = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    private val mutableState = MutableStateFlow<SoundscapePackState>(SoundscapePackState.Checking)
    val state: StateFlow<SoundscapePackState> = mutableState.asStateFlow()

    val packSounds: StateFlow<List<SoundscapeSoundDef>> get() = catalog.packSounds

    val rootDir: File get() = File(context.filesDir, SoundscapePackInstaller.EXTRACT_DIR_NAME)
    private val backupDir: File get() = File(context.filesDir, SoundscapePackInstaller.EXTRACT_DIR_NAME + ".previous")

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    if (!rootDir.exists() && backupDir.exists()) move(backupDir, rootDir)
                    var sounds = SoundscapePackInstaller.readPack(rootDir)
                    if (sounds == null) {
                        val previous = SoundscapePackInstaller.readPack(backupDir)
                        if (previous != null) {
                            rootDir.deleteRecursively()
                            move(backupDir, rootDir)
                            sounds = previous
                        }
                    }
                    if (sounds != null) {
                        catalog.load(sounds)
                        backupDir.deleteRecursively()
                        mutableState.value = SoundscapePackState.Ready
                    } else {
                        catalog.clear()
                        mutableState.value = SoundscapePackState.Missing
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Timber.w(failure, "Could not restore the soundscape pack")
                    mutableState.value = SoundscapePackState.Failed(SoundscapePackFailureStage.INSTALL)
                }
            }
        }
    }

    fun resolveFile(relativePath: String): File = File(rootDir, relativePath)

    fun download() = startInstall(SoundscapePackFailureStage.DOWNLOAD) { archive ->
        downloadScoreModelArchive(
            client, archive, SOUNDSCAPE_ZIP_URL, SOUNDSCAPE_ZIP_BYTES, SOUNDSCAPE_ZIP_SHA256,
        ) { progress ->
            mutableState.value = SoundscapePackState.Downloading(progress)
        }
    }

    fun importPack(uri: Uri) = startInstall(SoundscapePackFailureStage.IMPORT) { archive ->
        val job = currentCoroutineContext()
        val hash = MessageDigest.getInstance("SHA-256")
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            archive.outputStream().use { output ->
                copyBounded(input, SOUNDSCAPE_ZIP_BYTES, { job.ensureActive() }) { bytes, count ->
                    hash.update(bytes, 0, count)
                    output.write(bytes, 0, count)
                }
            }
        }
        check(archive.length() == SOUNDSCAPE_ZIP_BYTES) { "Unexpected soundscape pack size" }
        val digest = hash.digest().joinToString("") { "%02x".format(it) }
        check(digest == SOUNDSCAPE_ZIP_SHA256 || digest == LEGACY_SOUNDSCAPE_ZIP_SHA256) {
            "Soundscape pack checksum mismatch"
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    @Synchronized
    private fun startInstall(
        initialStage: SoundscapePackFailureStage,
        fetch: suspend (File) -> Unit,
    ) {
        if (downloadJob?.isCompleted == false || state.value == SoundscapePackState.Ready) return
        mutableState.value = SoundscapePackState.Downloading(null)
        downloadJob = downloads.launch {
            var stage = initialStage
            try {
                mutex.withLock {
                    if (state.value != SoundscapePackState.Ready) {
                        val archive = File.createTempFile("soundscape-", ".zip.part", context.cacheDir)
                        try {
                            fetch(archive)
                            stage = SoundscapePackFailureStage.INSTALL
                            mutableState.value = SoundscapePackState.Downloading(null)
                            val job = currentCoroutineContext()
                            val sounds = SoundscapePackInstaller.install(archive, context.filesDir) {
                                job.ensureActive()
                            }
                            catalog.load(sounds)
                            mutableState.value = SoundscapePackState.Ready
                            Timber.d("Soundscape pack installed: %d sounds", sounds.size)
                        } finally {
                            archive.delete()
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                if (state.value != SoundscapePackState.Ready) mutableState.value = SoundscapePackState.Missing
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Soundscape pack installation failed")
                mutableState.value = SoundscapePackState.Failed(stage)
            }
        }
    }
}

private inline fun copyBounded(
    input: InputStream,
    limit: Long,
    checkCancellation: () -> Unit,
    write: (ByteArray, Int) -> Unit,
): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        checkCancellation()
        val count = input.read(buffer)
        if (count < 0) return total
        total += count
        check(total <= limit) { "Soundscape resource exceeds size limit" }
        write(buffer, count)
    }
}
