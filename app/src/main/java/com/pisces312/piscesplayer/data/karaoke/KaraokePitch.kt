package com.pisces312.piscesplayer.data.karaoke

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.pisces312.piscesplayer.data.audio.materializePcm
import com.pisces312.piscesplayer.data.stems.PCM_FRAME_BYTES
import com.pisces312.piscesplayer.data.stems.STEM_SAMPLE_RATE
import com.pisces312.piscesplayer.data.stems.StemResult
import com.pisces312.piscesplayer.data.stems.wavHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.coroutines.coroutineContext
import kotlin.math.pow

private const val PITCH_BLOCK_FRAMES = 4096
private const val PITCH_CHANNELS = 4
private const val PITCH_FRAME_BYTES = PITCH_CHANNELS * 2

internal data class KaraokeTracks(
    val backing: File,
    val vocals: File,
    val frames: Long,
    val temporaryDir: File? = null,
)

internal suspend fun prepareKaraokeTracks(context: Context, result: StemResult, semitones: Int): KaraokeTracks {
    if (semitones == 0 && result.vocals.extension != "mp3") return KaraokeTracks(result.accompaniment, result.vocals, result.frames)
    var workDir: File? = null
    try {
        return withContext(Dispatchers.IO) {
            val directory = Files.createTempDirectory(context.cacheDir.toPath(), "karaoke-pitch-").toFile()
            workDir = directory
            val check = coroutineContext::ensureActive
            val inputBacking = File(directory, "input-backing.wav")
            val inputVocals = File(directory, "input-vocals.wav")
            val pcm = result.copy(
                accompaniment = materializePcm(result.accompaniment, inputBacking, result.frames, 2, true, check),
                vocals = materializePcm(result.vocals, inputVocals, result.frames, 2, true, check),
            )
            if (semitones == 0) {
                KaraokeTracks(pcm.accompaniment, pcm.vocals, pcm.frames, directory)
            } else {
                renderKaraokePitch(pcm, semitones, directory).also {
                    inputBacking.delete()
                    inputVocals.delete()
                }
            }
        }
    } catch (error: Exception) {
        withContext(NonCancellable + Dispatchers.IO) { workDir?.deleteRecursively() }
        throw error
    }
}

@OptIn(UnstableApi::class)
internal suspend fun renderKaraokePitch(result: StemResult, semitones: Int, directory: File): KaraokeTracks {
    require(semitones in -4..4 && semitones != 0)
    val backing = File(directory, "backing.wav")
    val vocals = File(directory, "vocals.wav")
    val stereoBacking = ByteBuffer.allocate(PITCH_BLOCK_FRAMES * PCM_FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    val stereoVocals = ByteBuffer.allocate(PITCH_BLOCK_FRAMES * PCM_FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    val joined = ByteBuffer.allocateDirect(PITCH_BLOCK_FRAMES * PITCH_FRAME_BYTES).order(ByteOrder.nativeOrder())
    val sonic = SonicAudioProcessor().apply {
        setSpeed(1f)
        setPitch(2.0.pow(semitones / 12.0).toFloat())
        configure(AudioProcessor.AudioFormat(STEM_SAMPLE_RATE, PITCH_CHANNELS, C.ENCODING_PCM_16BIT))
        flush(AudioProcessor.StreamMetadata.DEFAULT)
    }
    val coroutine = coroutineContext

    RandomAccessFile(result.accompaniment, "r").use { backingInput ->
        RandomAccessFile(result.vocals, "r").use { vocalsInput ->
            backing.outputStream().buffered().use { backingOutput ->
                vocals.outputStream().buffered().use { vocalsOutput ->
                    val header = wavHeader(result.frames)
                    backingOutput.write(header)
                    vocalsOutput.write(header)
                    backingInput.seek(KARAOKE_WAV_HEADER_BYTES.toLong())
                    vocalsInput.seek(KARAOKE_WAV_HEADER_BYTES.toLong())
                    var readFrames = 0L
                    var writtenFrames = 0L

                    fun drain() {
                        val output = sonic.output
                        while (output.remaining() >= PITCH_FRAME_BYTES && writtenFrames < result.frames) {
                            coroutine.ensureActive()
                            val frames = minOf(
                                PITCH_BLOCK_FRAMES.toLong(),
                                result.frames - writtenFrames,
                                (output.remaining() / PITCH_FRAME_BYTES).toLong(),
                            ).toInt()
                            for (frame in 0 until frames) {
                                val offset = frame * PCM_FRAME_BYTES
                                stereoBacking.putShort(offset, output.short)
                                stereoBacking.putShort(offset + 2, output.short)
                                stereoVocals.putShort(offset, output.short)
                                stereoVocals.putShort(offset + 2, output.short)
                            }
                            backingOutput.write(stereoBacking.array(), 0, frames * PCM_FRAME_BYTES)
                            vocalsOutput.write(stereoVocals.array(), 0, frames * PCM_FRAME_BYTES)
                            writtenFrames += frames
                        }
                    }

                    while (readFrames < result.frames) {
                        coroutine.ensureActive()
                        val frames = minOf(PITCH_BLOCK_FRAMES.toLong(), result.frames - readFrames).toInt()
                        val bytes = frames * PCM_FRAME_BYTES
                        backingInput.readFully(stereoBacking.array(), 0, bytes)
                        vocalsInput.readFully(stereoVocals.array(), 0, bytes)
                        joined.clear()
                        // One processor makes the same overlap and interpolation decisions for both stems.
                        for (frame in 0 until frames) {
                            val offset = frame * PCM_FRAME_BYTES
                            joined.putShort(stereoBacking.getShort(offset)).putShort(stereoBacking.getShort(offset + 2))
                            joined.putShort(stereoVocals.getShort(offset)).putShort(stereoVocals.getShort(offset + 2))
                        }
                        joined.flip()
                        sonic.queueInput(joined)
                        drain()
                        readFrames += frames
                    }
                    sonic.queueEndOfStream()
                    drain()
                    if (writtenFrames < result.frames) {
                        val silence = ByteArray(PITCH_BLOCK_FRAMES * PCM_FRAME_BYTES)
                        while (writtenFrames < result.frames) {
                            coroutine.ensureActive()
                            val frames = minOf(PITCH_BLOCK_FRAMES.toLong(), result.frames - writtenFrames).toInt()
                            backingOutput.write(silence, 0, frames * PCM_FRAME_BYTES)
                            vocalsOutput.write(silence, 0, frames * PCM_FRAME_BYTES)
                            writtenFrames += frames
                        }
                    }
                }
            }
        }
    }
    return KaraokeTracks(backing, vocals, result.frames, directory)
}
