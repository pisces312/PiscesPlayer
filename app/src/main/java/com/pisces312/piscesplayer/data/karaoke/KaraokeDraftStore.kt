package com.pisces312.piscesplayer.data.karaoke

import android.content.Context
import com.pisces312.piscesplayer.data.audio.KARAOKE_MP3_KBPS
import com.pisces312.piscesplayer.data.audio.decodeStoredMp3
import com.pisces312.piscesplayer.data.audio.encodePcmMp3
import com.pisces312.piscesplayer.data.audio.materializePcm
import com.pisces312.piscesplayer.data.audio.readStoredMp3
import com.pisces312.piscesplayer.data.stems.PCM_FRAME_BYTES
import com.pisces312.piscesplayer.data.stems.wavHeader
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import timber.log.Timber

private const val DRAFT_VERSION = 1
private const val COMPRESSED_DRAFT_VERSION = 2
private const val PENDING_PREFIX = ".pending-"
private const val BACKING_NAME = "backing.wav"
private const val VOICE_NAME = "voice.pcm"
private const val BACKING_MP3 = "backing.mp3"
private const val VOICE_MP3 = "voice.mp3"
private const val METADATA_NAME = "draft"
private const val MONO_FRAME_SIZE = 2
private const val MAX_WAV_FRAMES = (0xffffffffL - 36L) / PCM_FRAME_BYTES

internal data class KaraokeDraft(
    val songTitle: String,
    val interrupted: Boolean,
    val semitones: Int,
    val frames: Long,
    val backing: File,
    val voice: File?,
    val backingGain: Float,
    val legacyMix: Boolean = false,
) {
    val compressed get() = backing.extension == "mp3"

    fun materialize(directory: File, check: () -> Unit): KaraokeDraft = copy(
        backing = materializePcm(backing, File(directory, BACKING_NAME), frames, 2, wav = true, check),
        voice = voice?.let { materializePcm(it, File(directory, VOICE_NAME), frames, 1, wav = false, check) },
    )
}

internal class KaraokeDraftStore(private val root: File) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "karaoke-draft"))

    private val current = File(root, "current")

    fun load(): KaraokeDraft? = synchronized(lock) {
        root.listFiles { file -> file.name.startsWith(PENDING_PREFIX) }?.forEach { it.deleteRecursively() }
        readDraft()
    }

    fun seal(
        songTitle: String,
        interrupted: Boolean,
        semitones: Int,
        backing: File,
        voice: File,
        window: KaraokePcmWindow,
        backingGain: Float,
        compress: Boolean = false,
        checkCancellation: () -> Unit = {},
    ): KaraokeDraft = synchronized(lock) {
        val frames = window.frames
        require(frames in 1..MAX_WAV_FRAMES)
        require(window.backingStart in 0..karaokeWavFrames(backing) - frames)
        require(window.voiceStart in 0..voice.length() / MONO_FRAME_SIZE - frames)
        require(backingGain.isFinite() && backingGain >= 0f)
        if (compress) {
            try {
                return@synchronized publish(
                    songTitle, interrupted, semitones, frames, backingGain, legacyMix = false, checkCancellation, compressed = true,
                ) {
                    encodePcmMp3(backing, this.backing, KARAOKE_WAV_HEADER_BYTES + window.backingStart * PCM_FRAME_BYTES,
                        2, frames, KARAOKE_MP3_KBPS, checkCancellation)
                    encodePcmMp3(voice, checkNotNull(this.voice), window.voiceStart * MONO_FRAME_SIZE,
                        1, frames, KARAOKE_MP3_KBPS, checkCancellation)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Could not compress karaoke draft. Saving PCM")
            }
        }
        publish(songTitle, interrupted, semitones, frames, backingGain, legacyMix = false, checkCancellation) {
            copyExcerpt(
                backing, this.backing, KARAOKE_WAV_HEADER_BYTES + window.backingStart * PCM_FRAME_BYTES,
                frames * PCM_FRAME_BYTES, wavHeader(frames), checkCancellation,
            )
            copyExcerpt(
                voice, checkNotNull(this.voice), window.voiceStart * MONO_FRAME_SIZE,
                frames * MONO_FRAME_SIZE, null, checkCancellation,
            )
        }
    }

    fun recoverLegacy(
        file: File,
        title: String,
        interrupted: Boolean,
        checkCancellation: () -> Unit = {},
    ): KaraokeDraft = synchronized(lock) {
        val frames = karaokeWavFrames(file)
        check(frames > 0) { "Invalid legacy karaoke WAV" }
        publish(title, interrupted, 0, frames, 1f, legacyMix = true, checkCancellation) {
            copyExcerpt(file, backing, 0L, file.length(), null, checkCancellation)
        }.also { file.delete() }
    }

    fun discard() {
        synchronized(lock) {
            if (!current.exists()) return
            val removed = File(root, "$PENDING_PREFIX${UUID.randomUUID()}")
            Files.move(current.toPath(), removed.toPath(), StandardCopyOption.ATOMIC_MOVE)
            removed.deleteRecursively()
        }
    }

    internal fun backupFiles(): List<File> = synchronized(lock) {
        val draft = readDraft() ?: return emptyList()
        listOfNotNull(File(current, METADATA_NAME), draft.backing, draft.voice.takeUnless { draft.legacyMix })
    }

    internal fun restoreBackup(directory: File, same: (File, File) -> Boolean, check: () -> Unit = {}): Boolean? = synchronized(lock) {
        val incoming = requireNotNull(readDraft(directory)) { "Invalid karaoke draft" }
        val expected = setOfNotNull(METADATA_NAME, incoming.backing.name, incoming.voice?.name)
        require(directory.list().orEmpty().toSet() == expected)
        if (incoming.compressed) {
            decodeStoredMp3(incoming.backing, incoming.frames, 2, null, check)
            decodeStoredMp3(checkNotNull(incoming.voice), incoming.frames, 1, null, check)
        }
        if (current.exists()) {
            return if (directory.listFiles().orEmpty().all {
                val existing = File(current, it.name)
                existing.isFile && same(it, existing)
            }) false else null
        }
        root.mkdirs()
        Files.move(directory.toPath(), current.toPath(), StandardCopyOption.ATOMIC_MOVE)
        restored.tryEmit(Unit)
        true
    }

    internal fun restoreLegacyBackup(
        file: File,
        title: String,
        same: (File, File) -> Boolean,
        check: () -> Unit,
    ): Boolean? = synchronized(lock) {
        val frames = karaokeWavFrames(file)
        require(frames > 0)
        if (current.exists()) {
            val draft = readDraft()
            return if (draft?.legacyMix == true && same(file, draft.backing)) false else null
        }
        check()
        publish(title, interrupted = false, semitones = 0, frames = frames,
            backingGain = 1f, legacyMix = true, checkCancellation = check) {
            Files.move(file.toPath(), backing.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        restored.tryEmit(Unit)
        true
    }

    private fun readDraft(directory: File = current): KaraokeDraft? {
        return try {
            val metadata = File(directory, METADATA_NAME)
            if (metadata.length() !in 1..65_536) return null
            DataInputStream(metadata.inputStream().buffered()).use { input ->
                val version = input.readInt()
                if (version !in DRAFT_VERSION..COMPRESSED_DRAFT_VERSION) return null
                val compressed = version == COMPRESSED_DRAFT_VERSION
                val draft = KaraokeDraft(
                    interrupted = input.readBoolean(),
                    semitones = input.readInt(),
                    frames = input.readLong(),
                    backingGain = input.readFloat(),
                    legacyMix = input.readBoolean(),
                    backing = File(directory, if (compressed) BACKING_MP3 else BACKING_NAME),
                    voice = File(directory, if (compressed) VOICE_MP3 else VOICE_NAME).takeIf { it.isFile },
                    songTitle = input.readBytes().toString(Charsets.UTF_8),
                )
                draft.takeIf {
                    it.frames in 1..MAX_WAV_FRAMES && it.backingGain.isFinite() && it.backingGain >= 0f &&
                        if (compressed) {
                            !it.legacyMix && readStoredMp3(it.backing).let { mp3 -> mp3.channels == 2 && mp3.frames == it.frames } &&
                                it.voice?.let(::readStoredMp3)?.let { mp3 -> mp3.channels == 1 && mp3.frames == it.frames } == true
                        } else {
                            it.frames == karaokeWavFrames(it.backing) && (it.legacyMix || it.voice?.length() == it.frames * MONO_FRAME_SIZE)
                        }
                }
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun publish(
        title: String,
        interrupted: Boolean,
        semitones: Int,
        frames: Long,
        backingGain: Float,
        legacyMix: Boolean,
        checkCancellation: () -> Unit,
        compressed: Boolean = false,
        writeAudio: KaraokeDraft.() -> Unit,
    ): KaraokeDraft {
        check(readDraft() == null) { "A karaoke draft already exists" }
        check(root.isDirectory || root.mkdirs()) { "Cannot create karaoke draft directory" }
        val staging = Files.createTempDirectory(root.toPath(), PENDING_PREFIX).toFile()
        try {
            val draft = KaraokeDraft(
                title, interrupted, semitones, frames, File(staging, if (compressed) BACKING_MP3 else BACKING_NAME),
                if (legacyMix) null else File(staging, if (compressed) VOICE_MP3 else VOICE_NAME), backingGain, legacyMix,
            )
            draft.writeAudio()
            FileOutputStream(File(staging, METADATA_NAME)).use { file ->
                DataOutputStream(file).apply {
                    writeInt(if (compressed) COMPRESSED_DRAFT_VERSION else DRAFT_VERSION)
                    writeBoolean(interrupted)
                    writeInt(semitones)
                    writeLong(frames)
                    writeFloat(backingGain)
                    writeBoolean(legacyMix)
                    write(title.toByteArray(Charsets.UTF_8))
                    flush()
                }
                file.fd.sync()
            }
            checkCancellation()
            discard()
            Files.move(staging.toPath(), current.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return draft.copy(backing = File(current, draft.backing.name), voice = draft.voice?.let { File(current, it.name) })
        } finally {
            staging.deleteRecursively()
        }
    }

    companion object {
        private val lock = Any()
        private val restored = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val backupRestores = restored.asSharedFlow()
    }
}

internal fun karaokeWavFrames(file: File): Long {
    val bytes = file.length() - KARAOKE_WAV_HEADER_BYTES
    val frames = bytes / PCM_FRAME_BYTES
    if (bytes % PCM_FRAME_BYTES != 0L || frames !in 1..MAX_WAV_FRAMES) return 0
    val header = ByteArray(KARAOKE_WAV_HEADER_BYTES)
    RandomAccessFile(file, "r").use { it.readFully(header) }
    return if (header.contentEquals(wavHeader(frames))) frames else 0
}

private fun copyExcerpt(
    source: File,
    destination: File,
    offset: Long,
    bytes: Long,
    header: ByteArray?,
    checkCancellation: () -> Unit,
) {
    val buffer = ByteArray(64 * 1024)
    RandomAccessFile(source, "r").use { input ->
        FileOutputStream(destination).use { output ->
            input.seek(offset)
            header?.let(output::write)
            var remaining = bytes
            while (remaining > 0) {
                checkCancellation()
                val count = minOf(remaining, buffer.size.toLong()).toInt()
                input.readFully(buffer, 0, count)
                output.write(buffer, 0, count)
                remaining -= count
            }
            output.fd.sync()
        }
    }
}
