package com.pisces312.piscesplayer.inference

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InferenceReleaseTest {
    @Test
    fun `release selection requires the correct ABI and a published digest`() {
        val releases = JSONArray()
            .put(release("1.27.0-r1", "arm64-v8a"))
            .put(release("1.27.0-r2", "armeabi-v7a"))
            .put(release("1.27.0-r11", "arm64-v8a", digest = ""))
            .put(release("1.27.0-r10", "arm64-v8a"))
            .put(release("1.28.0-r1", "arm64-v8a").put("draft", true))
            .put(release("1.28.0-r1", "arm64-v8a").put("prerelease", true))
            .put(release("1.28.0-r2", "arm64-v8a").put("tag_name", "v1.28.0"))
        val selected = selectEngineRelease(releases, listOf("arm64-v8a"))
        assertEquals("1.27.0-r10", selected?.version)
        assertEquals("https://github.com/pisces312/sound-toolkit/releases/download/engine-ort-1.27.0-r10/" +
            "piscesplayer-inference-arm64-v8a-1.27.0-r10.apk", selected?.url)
        assertEquals("1.27.0-r2", selectEngineRelease(releases, listOf("armeabi-v7a"))?.version)
        assertNull(selectEngineRelease(releases, listOf("x86_64")))
    }

    @Test
    fun `reinstall can select the installed release when a newer version exists`() {
        val releases = JSONArray().put(release("1.27.0-r2", "arm64-v8a"))
            .put(release("1.27.0-r1", "arm64-v8a").put("prerelease", true))
        assertEquals("1.27.0-r1", selectEngineRelease(releases, listOf("arm64-v8a"), "1.27.0-r1")?.version)
    }

    private fun release(version: String, abi: String, digest: String = "sha256:${"a".repeat(64)}") =
        JSONObject().put("tag_name", "engine-ort-$version").put("assets", JSONArray().put(
            JSONObject().put("name", "piscesplayer-inference-$abi-$version.apk")
                .put("size", 10_485_760L).put("digest", digest)
        ))
}
