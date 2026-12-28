package com.pisces312.piscesplayer.inference

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.pisces312.piscesplayer.data.lyrics.LYRIC_SAMPLE_RATE
import com.pisces312.piscesplayer.data.lyrics.LyricDraftLine
import com.pisces312.piscesplayer.data.lyrics.hasLyricEvidence
import com.pisces312.piscesplayer.data.lyrics.lyricLines
import com.pisces312.piscesplayer.data.lyrics.lyricTokens
import com.pisces312.piscesplayer.data.lyrics.lyricWindows
import io.github.pisces312.inference.pcm.readPcmBytes
import io.github.pisces312.inference.stems.STEM_SAMPLE_RATE
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.abs

internal fun inferLyrics(
    original: FileChannel,
    sampleRate: Int,
    channels: Int,
    vocals: FileChannel,
    models: File,
    language: String,
    check: () -> Unit,
    progress: (Float) -> Unit,
): List<LyricDraftLine> {
    val audio = LyricPcm(original, sampleRate, channels)
    val stem = LyricPcm(vocals, STEM_SAMPLE_RATE, 2, dataOffset = 44)
    require(abs(audio.frames - stem.frames) <= 320) { "Vocal stem duration differs from original audio" }
    val vad = Vad(config = VadModelConfig(
        sileroVadModelConfig = SileroVadModelConfig(
            model = File(models, "silero_vad.onnx").absolutePath,
            threshold = 0.25f,
            minSpeechDuration = 0.25f,
            minSilenceDuration = 0.55f,
            maxSpeechDuration = 24f,
        ),
    ))
    val regions = mutableListOf<IntRange>()
    fun drainVad() {
        while (!vad.empty()) {
            val segment = vad.front()
            regions += segment.start until segment.start + segment.samples.size
            vad.pop()
        }
    }
    try {
        for (start in 0 until stem.frames step 8192) {
            check()
            val samples = stem.read(start, minOf(stem.frames, start + 8192))
            for (offset in samples.indices step 512) {
                vad.acceptWaveform(samples.copyOfRange(offset, minOf(offset + 512, samples.size)).let {
                    if (it.size == 512) it else it.copyOf(512)
                })
                drainVad()
            }
            progress(0.3f * start / stem.frames)
        }
        vad.flush()
        drainVad()
    } finally {
        vad.release()
    }

    val windows = lyricWindows(regions, audio.frames)
    if (windows.isEmpty()) return emptyList()
    check()
    val recognizer = OfflineRecognizer(config = OfflineRecognizerConfig(
        modelConfig = OfflineModelConfig(
            senseVoice = OfflineSenseVoiceModelConfig(
                model = File(models, "model.int8.onnx").absolutePath,
                language = language,
                useInverseTextNormalization = false,
            ),
            tokens = File(models, "tokens.txt").absolutePath,
            numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
            modelType = "sense_voice",
        ),
    ))
    try {
        return buildList {
            windows.forEachIndexed { index, window ->
                check()
                val stream = recognizer.createStream()
                try {
                    stream.acceptWaveform(audio.read(window.start, window.end), LYRIC_SAMPLE_RATE)
                    recognizer.decode(stream)
                    check()
                    val result = recognizer.getResult(stream)
                    val tokens = lyricTokens(window, result.tokens, result.timestamps)
                    // Short isolated recognitions also occur on instrumental stems.
                    if (hasLyricEvidence(tokens)) addAll(lyricLines(tokens))
                } finally {
                    stream.release()
                }
                progress(0.3f + 0.7f * (index + 1) / windows.size)
            }
        }
    } finally {
        recognizer.release()
    }
}

/** Reads only the requested window. Each output sample uses its absolute source position. */
internal class LyricPcm(
    private val file: FileChannel,
    private val rate: Int,
    private val channels: Int,
    private val dataOffset: Long = 0,
) {
    init {
        require(rate in 1..384_000 && channels in 1..32 && file.size() > dataOffset)
        require((file.size() - dataOffset) % (channels * 2) == 0L)
    }

    private val sourceFrames = (file.size() - dataOffset) / (channels * 2)
    val frames = (sourceFrames * LYRIC_SAMPLE_RATE / rate).toInt()

    fun read(start: Int, end: Int): FloatArray {
        require(start in 0 until end && end <= frames)
        val first = start.toLong() * rate / LYRIC_SAMPLE_RATE
        val until = (end.toLong() * rate + LYRIC_SAMPLE_RATE - 1) / LYRIC_SAMPLE_RATE
        val bytes = ByteArray(((until - first) * channels * 2).toInt())
        file.readPcmBytes(dataOffset + first * channels * 2, bytes, bytes.size)
        val pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val mono = FloatArray((until - first).toInt()) {
            var sum = 0
            repeat(channels) { sum += pcm.get().toInt() }
            sum / (32_768f * channels)
        }
        return FloatArray(end - start) { i ->
            val low = (start.toLong() + i) * rate - first * LYRIC_SAMPLE_RATE
            val high = low + rate
            var weighted = 0f
            for (frame in (low / LYRIC_SAMPLE_RATE).toInt()..((high - 1) / LYRIC_SAMPLE_RATE).toInt()) {
                val frameStart = frame.toLong() * LYRIC_SAMPLE_RATE
                val weight = (minOf(high, frameStart + LYRIC_SAMPLE_RATE) - maxOf(low, frameStart)).toFloat()
                weighted += mono[frame] * weight
            }
            weighted / rate
        }
    }
}
