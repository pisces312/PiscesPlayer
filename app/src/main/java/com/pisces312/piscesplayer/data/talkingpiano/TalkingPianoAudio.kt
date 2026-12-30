package com.pisces312.piscesplayer.data.talkingpiano

import android.Manifest
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.annotation.RequiresPermission
import androidx.media3.common.util.UnstableApi
import com.pisces312.piscesplayer.data.rhythm.RhythmMidiPcmRenderer
import com.pisces312.piscesplayer.data.rhythm.RhythmMidiParser
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import io.github.pisces312.inference.pcm.RhythmPcmAudio
import io.github.pisces312.inference.stems.STEM_SAMPLE_RATE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlin.math.ceil

internal enum class TalkingPianoMode { SYNTHESIZED, ORIGINAL }

internal data class TalkingPianoClip(
    val notes: List<SpeechMidiNote>,
    val midi: ByteArray,
    val durationMs: Int,
    val timbre: TalkingPianoTimbre,
    private val synthesized: RhythmPcmAudio,
    private val original: RhythmPcmAudio?,
) {
    val hasOriginal: Boolean get() = original != null

    fun audio(mode: TalkingPianoMode): RhythmPcmAudio? = when (mode) {
        TalkingPianoMode.SYNTHESIZED -> synthesized
        TalkingPianoMode.ORIGINAL -> original
    }
}

internal object TalkingPianoAudio {
    suspend fun importAudio(
        context: Context,
        uri: Uri,
        startMs: Long = 0,
        durationMs: Long = MAX_TALKING_PIANO_CLIP_MS,
    ): RhythmPcmAudio = withContext(Dispatchers.IO) {
        require(startMs >= 0 && durationMs in 1..MAX_TALKING_PIANO_CLIP_MS)
        val mime = context.contentResolver.getType(uri)
        val pcm = RhythmPcmDecoder.decodeClip(context, uri, mime, startMs, durationMs) { ensureActive() }
        check(pcm.frames > 0)
        pcm.downmixToStereo { ensureActive() }
    }

    suspend fun displayName(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
    }

    suspend fun waveform(context: Context, uri: Uri): VocalWaveform = withContext(Dispatchers.IO) {
        val output = VocalWaveformOutput()
        val (rate, channels) = RhythmPcmDecoder.decodePcm16(context, uri, output) { ensureActive() }
        output.waveform(rate, channels)
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun record(finish: () -> Boolean, report: (RecordingWaveform) -> Unit): RhythmPcmAudio = withContext(Dispatchers.IO) {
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
            val meter = RecordingWaveformMeter(rate)
            val bytes = ByteArray(rate * SpeechMidi.MAX_SECONDS * 2)
            val chunkBytes = (rate / 50) * 2
            val deadline = SystemClock.elapsedRealtime() + SpeechMidi.MAX_SECONDS * 1_000L
            var written = 0
            while (written < bytes.size && !finish() && SystemClock.elapsedRealtime() < deadline) {
                ensureActive()
                val read = recorder.read(bytes, written, minOf(chunkBytes, bytes.size - written), AudioRecord.READ_NON_BLOCKING)
                check(read >= 0) { "AudioRecord read failed: $read" }
                meter.add(bytes, written, read, report)
                written += read
                if (read == 0) delay(10)
            }
            check(written > 0)
            RhythmPcmAudio(bytes.copyOf(written), rate, channels = 1)
        } finally {
            recorder.release()
        }
    }

    suspend fun convert(context: Context, original: RhythmPcmAudio, timbre: TalkingPianoTimbre): TalkingPianoClip? =
        withContext(Dispatchers.Default) {
            val checkCancellation = { ensureActive() }
            val resampled = SpeechMidi.resample(original.toMonoFloat(checkCancellation), original.sampleRate, checkCancellation)
            val maxSamples = SpeechMidi.MAX_SECONDS * SpeechMidi.SAMPLE_RATE
            val pcm = if (resampled.size > maxSamples) resampled.copyOf(maxSamples) else resampled
            val notes = SpeechMidi.analyze(pcm, checkCancellation)
            if (notes.isEmpty()) return@withContext null
            val durationMs = ceil(pcm.size * 1_000.0 / SpeechMidi.SAMPLE_RATE).toInt()
            val midi = SpeechMidi.write(notes, durationMs)
            val synthesized = renderTimbre(context, notes, durationMs, timbre, midi)
            TalkingPianoClip(notes, midi, durationMs, timbre, synthesized, original)
        }

    suspend fun restore(
        context: Context,
        midi: ByteArray,
        durationMs: Int,
        original: RhythmPcmAudio?,
        timbre: TalkingPianoTimbre,
    ): TalkingPianoClip = withContext(Dispatchers.Default) {
        val notes = RhythmMidiParser.parse(midi).parts.flatMap { part ->
            part.notes.map { note ->
                SpeechMidiNote(note.pitch, note.velocity, note.startMs, note.startMs + note.durationMs)
            }
        }.sortedBy(SpeechMidiNote::startMs)
        check(notes.isNotEmpty() && notes.all { it.pitch in 0..127 && it.startMs in 0 until it.endMs && it.endMs <= durationMs })
        val synthesized = renderTimbre(context, notes, durationMs, timbre, midi)
        TalkingPianoClip(notes, midi, durationMs, timbre, synthesized, original)
    }

    @OptIn(UnstableApi::class)
    suspend fun renderTimbre(
        context: Context,
        notes: List<SpeechMidiNote>,
        durationMs: Int,
        timbre: TalkingPianoTimbre,
        defaultMidi: ByteArray? = null,
    ): RhythmPcmAudio = withContext(Dispatchers.Default) {
        val program = timbre.program
        if (program == null) {
            val bytes = SpeechMidi.renderSine(notes, durationMs, STEM_SAMPLE_RATE) { ensureActive() }
            return@withContext RhythmPcmAudio(bytes, STEM_SAMPLE_RATE, 2)
        }
        val midi = defaultMidi?.takeIf { timbre == TalkingPianoTimbre.GRAND_PIANO }
            ?: SpeechMidi.write(notes, durationMs, program)
        val render = runInterruptible { RhythmMidiPcmRenderer.render(context, midi) }
        val frames = durationMs * render.sampleRate / 1_000
        RhythmPcmAudio(render.bytes.copyOf(frames * render.channels * 2), render.sampleRate, render.channels)
    }
}
