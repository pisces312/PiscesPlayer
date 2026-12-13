package com.pisces312.piscesplayer.data.karaoke

import android.content.Context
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

private const val DRAFT_VERSION = 1
private const val PENDING_PREFIX = ".pending-"
private const val BACKING_NAME = "backing.wav"
private const val VOICE_NAME = "voice.pcm"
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
)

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
        checkCancellation: () -> Unit = {},
    ): KaraokeDraft = synchronized(lock) {
        val frames = window.frames
        require(frames in 1..MAX_WAV_FRAMES)
        require(window.backingStart in 0..karaokeWavFrames(backing) - frames)
        require(window.voiceStart in 0..voice.length() / MONO_FRAME_SIZE - frames)
        require(backingGain.isFinite() && backingGain >= 0f)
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

    internal fun restoreBackup(directory: File, same: (File, File) -> Boolean): Boolean? = synchronized(lock) {
        require(readDraft(directory) != null) { "Invalid karaoke draft" }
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
                if (input.readInt() != DRAFT_VERSION) return null
                val draft = KaraokeDraft(
                    interrupted = input.readBoolean(),
                    semitones = input.readInt(),
                    frames = input.readLong(),
                    backingGain = input.readFloat(),
                    legacyMix = input.readBoolean(),
                    backing = File(directory, BACKING_NAME),
                    voice = File(directory, VOICE_NAME).takeIf { it.isFile },
                    songTitle = input.readBytes().toString(Charsets.UTF_8),
                )
                draft.takeIf {
                    it.frames == karaokeWavFrames(it.backing) && it.frames > 0 &&
                        it.backingGain.isFinite() && it.backingGain >= 0f &&
                        (it.legacyMix || it.voice?.length() == it.frames * MONO_FRAME_SIZE)
                }
            }
        } catch (_: IOException) {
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
        writeAudio: KaraokeDraft.() -> Unit,
    ): KaraokeDraft {
        check(readDraft() == null) { "A karaoke draft already exists" }
        check(root.isDirectory || root.mkdirs()) { "Cannot create karaoke draft directory" }
        val staging = Files.createTempDirectory(root.toPath(), PENDING_PREFIX).toFile()
        try {
            val draft = KaraokeDraft(
                title, interrupted, semitones, frames, File(staging, BACKING_NAME),
                if (legacyMix) null else File(staging, VOICE_NAME), backingGain, legacyMix,
            )
            draft.writeAudio()
            FileOutputStream(File(staging, METADATA_NAME)).use { file ->
                DataOutputStream(file).apply {
                    writeInt(DRAFT_VERSION)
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
            return draft.copy(backing = File(current, BACKING_NAME), voice = draft.voice?.let { File(current, VOICE_NAME) })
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
