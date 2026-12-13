package com.pisces312.piscesplayer.data.service.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StemPlaybackPathTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun onlyExistingWavsInsidePrivateStemDirectoryArePlayable() {
        val stems = temp.newFolder("stems")
        val track = temp.newFolder("stems", "song-key", "result-key")
        assertTrue(isPrivateStemAudio(track.resolve("title.vocals.wav").apply { writeText("test") }, stems))
        assertTrue(isPrivateStemAudio(track.resolve("title.vocals.mp3").apply { writeText("test") }, stems))
        assertFalse(isPrivateStemAudio(track.resolve("missing.wav"), stems))
        assertFalse(isPrivateStemAudio(track.resolve("manifest.json").apply { writeText("{}") }, stems))
        assertFalse(isPrivateStemAudio(temp.newFile("shared.wav"), stems))
        assertFalse(isPrivateStemAudio(temp.newFolder("stems-invalid").resolve("other.wav").apply {
            writeText("test")
        }, stems))
        assertFalse(isPrivateStemAudio(stems.resolve("../shared.wav"), stems))
    }
}
