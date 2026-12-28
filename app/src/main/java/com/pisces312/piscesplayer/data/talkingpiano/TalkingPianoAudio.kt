package com.pisces312.piscesplayer.data.talkingpiano

import android.Manifest
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.annotation.RequiresPermission
import androidx.media3.common.util.UnstableApi
import com.pisces312.piscesplayer.data.rhythm.RhythmMidiPcmRenderer
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import io.github.pisces312.inference.pcm.RhythmPcmAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlin.math.ceil

internal enum class TalkingPianoMode { PIANO, SINE, ORIGINAL }

internal class TalkingPianoClip(
    val notes: List<SpeechMidiNote>,
    val midi: ByteArray,
    val durationMs: Int,
    private val piano: RhythmPcmAudio,
    private val sine: RhythmPcmAudio,
    private val original: RhythmPcmAudio,
) {
    fun audio(mode: TalkingPianoMode): RhythmPcmAudio = when (mode) {
        TalkingPianoMode.PIANO -> piano
        TalkingPianoMode.SINE -> sine
        TalkingPianoMode.ORIGINAL -> original
    }
}

internal object TalkingPianoAudio {
    suspend fun importAudio(context: Context, uri: Uri): RhythmPcmAudio = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri)
        val pcm = RhythmPcmDecoder.decodeClip(
            context, uri, mime, startMs = 0, durationMs = SpeechMidi.MAX_SECONDS * 1_000L,
            checkCancellation = { ensureActive() },
        )
        check(pcm.frames > 0)
        pcm.downmixToStereo { ensureActive() }
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun record(finish: () -> Boolean): RhythmPcmAudio = withContext(Dispatchers.IO) {
        val recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build(),
            )
            .build()
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val rate = recorder.sampleRate
            val bytes = ByteArray(rate * SpeechMidi.MAX_SECONDS * 2)
            val chunkBytes = (rate / 50) * 2
            val deadline = SystemClock.elapsedRealtime() + SpeechMidi.MAX_SECONDS * 1_000L
            var written = 0
            while (written < bytes.size && !finish() && SystemClock.elapsedRealtime() < deadline) {
                ensureActive()
                val read = recorder.read(bytes, written, minOf(chunkBytes, bytes.size - written), AudioRecord.READ_NON_BLOCKING)
                check(read >= 0) { "AudioRecord read failed: $read" }
                written += read
                if (read == 0) delay(10)
            }
            check(written > 0)
            RhythmPcmAudio(bytes.copyOf(written), rate, channels = 1)
        } finally {
            recorder.release()
        }
    }

    @OptIn(UnstableApi::class)
    suspend fun convert(context: Context, original: RhythmPcmAudio): TalkingPianoClip? =
        withContext(Dispatchers.Default) {
            val checkCancellation = { ensureActive() }
            val pcm = SpeechMidi.resample(original.toMonoFloat(checkCancellation), original.sampleRate, checkCancellation)
            val notes = SpeechMidi.analyze(pcm, checkCancellation)
            if (notes.isEmpty()) return@withContext null
            val durationMs = ceil(pcm.size * 1_000.0 / SpeechMidi.SAMPLE_RATE).toInt()
            val midi = SpeechMidi.write(notes, durationMs)
            val sine = SpeechMidi.renderSine(notes, durationMs, checkCancellation)
            val render = runInterruptible { RhythmMidiPcmRenderer.render(context, midi) }
            val pianoFrames = durationMs * render.sampleRate / 1_000
            val piano = RhythmPcmAudio(render.bytes.copyOf(pianoFrames * render.channels * 2), render.sampleRate, render.channels)
            TalkingPianoClip(notes, midi, durationMs, piano, RhythmPcmAudio(sine, SpeechMidi.SAMPLE_RATE, 1), original)
        }
}
