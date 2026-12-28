package com.pisces312.piscesplayer.data.lyrics

import com.pisces312.piscesplayer.data.preferences.HuggingFaceEndpoint
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricModelsTest {
    @Test
    fun huggingFaceModelsUseConfiguredEndpointWhileNonHuggingFaceUrlsStayUnchanged() {
        val modelPath =
            "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/" +
                "2365baeacb507f821a0c8120fcee3d484dba7a07/model.int8.onnx"
        val officialUrl = "https://huggingface.co/$modelPath"
        val vadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"

        assertEquals(officialUrl, resolveLyricModelUrl(officialUrl, HuggingFaceEndpoint.OFFICIAL))
        assertEquals(
            "https://hf-mirror.com/$modelPath",
            resolveLyricModelUrl(officialUrl, HuggingFaceEndpoint.HF_MIRROR),
        )
        assertEquals(vadUrl, resolveLyricModelUrl(vadUrl, HuggingFaceEndpoint.HF_MIRROR))
        assertEquals(vadUrl, resolveLyricModelUrl(vadUrl, HuggingFaceEndpoint.OFFICIAL))
    }
}
