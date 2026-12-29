package com.pisces312.piscesplayer.data.talkingpiano

import android.content.Context
import android.media.SoundPool
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.pisces312.piscesplayer.data.rhythm.RHYTHM_AUDIO_ATTRIBUTES
import com.pisces312.piscesplayer.data.rhythm.RhythmMidiPcmRenderer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import io.github.pisces312.inference.stems.STEM_SAMPLE_RATE
import io.github.pisces312.inference.stems.wavHeader
import java.io.File
import kotlin.math.pow

internal class TalkingPianoKeys(private val context: Context) : AutoCloseable {
    private val pool = SoundPool.Builder().setMaxStreams(12).setAudioAttributes(RHYTHM_AUDIO_ATTRIBUTES).build()
    private val sampleIds = mutableMapOf<Int, Int>()
    private val pending = mutableMapOf<Int, CompletableDeferred<Boolean>>()
    private val streams = mutableMapOf<Int, Int>()
    private var closed = false

    init {
        pool.setOnLoadCompleteListener { _, id, status -> pending.remove(id)?.complete(status == 0) }
    }

    @OptIn(UnstableApi::class)
    suspend fun prepare() {
        val pitches = (24..120 step 6).toList()
        val rendered = withContext(Dispatchers.Default) {
            val notes = pitches.mapIndexed { i, pitch ->
                val start = i * SLOT_MS
                SpeechMidiNote(pitch, 94, start, start + 500)
            }
            val midi = SpeechMidi.write(notes, pitches.size * SLOT_MS)
            runInterruptible { RhythmMidiPcmRenderer.render(context, midi) }
        }
        check(rendered.sampleRate == STEM_SAMPLE_RATE && rendered.channels == 2)
        val frameBytes = rendered.channels * 2
        for ((index, pitch) in pitches.withIndex()) {
            val start = (index * SLOT_MS * rendered.sampleRate / 1_000) * frameBytes
            val size = (SAMPLE_MS * rendered.sampleRate / 1_000) * frameBytes
            withContext(Dispatchers.IO) {
                ensureActive()
                val file = File.createTempFile("talking-piano-key-", ".wav", context.cacheDir)
                try {
                    file.outputStream().buffered().use { out ->
                        out.write(wavHeader((size / frameBytes).toLong()))
                        val available = (rendered.bytes.size - start).coerceAtMost(size)
                        check(available > 0)
                        out.write(rendered.bytes, start, available)
                        if (available < size) out.write(ByteArray(size - available))
                    }
                    withContext(Dispatchers.Main.immediate) { load(file, pitch) }
                } finally {
                    file.delete()
                }
            }
        }
    }

    private suspend fun load(file: File, pitch: Int) {
        check(!closed)
        val id = pool.load(file.absolutePath, 1)
        check(id != 0)
        val loaded = CompletableDeferred<Boolean>()
        pending[id] = loaded
        try {
            check(withTimeoutOrNull(5_000) { loaded.await() } == true)
            sampleIds[pitch] = id
        } finally {
            pending.remove(id)
        }
    }

    fun press(pitch: Int) {
        val anchor = ((pitch + 3) / 6 * 6).coerceIn(24, 120)
        val sample = sampleIds[anchor] ?: return
        release(pitch)
        val rate = 2f.pow((pitch - anchor) / 12f)
        streams[pitch] = pool.play(sample, 0.8f, 0.8f, 1, 0, rate)
    }

    fun release(pitch: Int) {
        streams.remove(pitch)?.let(pool::stop)
    }

    fun stop() {
        streams.values.forEach(pool::stop)
        streams.clear()
    }

    override fun close() {
        closed = true
        pending.values.forEach { it.cancel() }
        pending.clear()
        streams.clear()
        pool.release()
    }

    private companion object {
        const val SLOT_MS = 960
        const val SAMPLE_MS = 840
    }
}
