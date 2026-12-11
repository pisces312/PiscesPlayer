package com.pisces312.piscesplayer.data.stems

import java.io.RandomAccessFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StemStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun onlyPublishedFullResultsAreVisibleAndSameNamesAreIndependent() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val other = song.copy(uri = "content://media/2")
        val partial = store.createOutput(song)
        assertNotEquals(song.key, other.key)
        assertEquals("Track.vocals.wav", partial.vocals.name)
        assertNull(store.find(song))
        assertFalse(store.hasSavedTracks(song.uri))

        RandomAccessFile(partial.vocals, "rw").use { it.setLength(44L + 200 * 4) }
        RandomAccessFile(partial.accompaniment, "rw").use { it.setLength(44L + 200 * 4) }
        val saved = store.publish(song, partial, 200)
        assertEquals(saved, store.find(song))
        assertNull(store.find(other))
        val updated = song.copy(size = 1201)
        assertNull(store.find(updated))
        assertTrue(store.hasSavedTracks(updated.uri))
        assertFalse(store.hasSavedTracks(other.uri))

        RandomAccessFile(partial.accompaniment, "rw").use { it.setLength(44) }
        assertNull(store.find(song))
    }

    @Test
    fun unpublishedRetryLeavesEarlierTracksAvailable() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val output = store.createOutput(song)
        for (track in listOf(output.vocals, output.accompaniment)) {
            RandomAccessFile(track, "rw").use { it.setLength(44L + 50 * 4) }
        }
        val first = store.publish(song, output, 50)
        val cancelled = store.createOutput(song)
        store.prune(song, null)

        assertEquals(first, store.find(song))
        assertEquals(false, cancelled.directory.exists())
    }

    @Test
    fun legacyFastCacheRemainsReadable() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val expected = StemResult(
            temp.root.resolve("${song.key}/result-42/Track.vocals.wav"),
            temp.root.resolve("${song.key}/result-42/Track.accompaniment.wav"),
            50,
        )
        val generation = expected.vocals.parentFile!!
        generation.mkdirs()
        writeTracks(StemOutput(generation, expected.vocals, expected.accompaniment), 50)
        generation.resolveSibling("manifest.json").writeText(
            """{
                "uri":"content://media/1","size":1200,"modified":1,"model":"sherpa-spleeter-2stems-fp16",
                "sampleRate":44100,"originMs":0,"frames":50,"generation":"result-42",
                "vocals":"Track.vocals.wav","accompaniment":"Track.accompaniment.wav"
            }""".trimIndent(),
        )
        assertEquals(expected, store.find(song))
    }

    @Test
    fun fastPublicationRecordsProfileAndPipeline() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val output = store.createOutput(song)
        writeTracks(output, 50)
        store.publish(song, output, 50)

        val manifest = JSONObject(output.directory.resolveSibling("manifest.json").readText())
        assertEquals("FAST", manifest.optString("profile"))
        assertEquals(1, manifest.optInt("pipelineVersion"))
        assertEquals(2, manifest.optJSONArray("weightsSha256")?.length())
    }

    @Test
    fun legacyFilesArePreservedAndCanBeExplicitlyRemoved() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val parent = temp.root.resolve(song.key).apply { mkdir() }
        val high = parent.resolve("result-high-42").apply { mkdir() }
        val manifest = parent.resolve("manifest-high.json").apply {
            writeText(
                """{"uri":"content://media/1","generation":"result-high-42",
                    "vocals":"Track.vocals.wav","accompaniment":"Track.accompaniment.wav"}""",
            )
        }
        assertFalse(store.hasSavedTracks(song.uri))
        writeTracks(StemOutput(high, high.resolve("Track.vocals.wav"), high.resolve("Track.accompaniment.wav")), 50)
        val other = song.copy(uri = "content://media/2")
        val otherOutput = store.createOutput(other).also { writeTracks(it, 50) }
        val otherResult = store.publish(other, otherOutput, 50)

        store.prune(song, null)

        assertTrue(manifest.isFile)
        assertTrue(high.isDirectory)
        assertTrue(store.hasSavedTracks(song.uri))
        assertNull(store.find(song))
        assertTrue(store.remove(song.uri))
        assertFalse(manifest.exists())
        assertFalse(high.exists())
        assertFalse(store.hasSavedTracks(song.uri))
        assertEquals(otherResult, store.find(other))
    }

    @Test
    fun retryPrunesOldGenerationsOnlyAfterPlaybackStops() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val old = store.createOutput(song).also { writeTracks(it, 60) }
        store.publish(song, old, 60)
        val retry = store.createOutput(song).also { writeTracks(it, 70) }
        val retryResult = store.publish(song, retry, 70)

        store.prune(song, old.directory)

        assertTrue(old.directory.isDirectory)
        assertEquals(retryResult, store.find(song))

        store.prune(song, null)
        assertFalse(old.directory.exists())
    }

    @Test
    fun cacheRequiresMatchingProfileModelWeightsPipelineAndGeneration() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val output = store.createOutput(song).also { writeTracks(it, 60) }
        store.publish(song, output, 60)
        val manifest = output.directory.resolveSibling("manifest.json")
        val original = manifest.readText()

        for ((field, invalid) in mapOf(
            "profile" to "HIGH",
            "model" to "obsolete-model",
            "weightsSha256" to JSONArray(listOf("obsolete-digest")),
            "pipelineVersion" to 0,
            "generation" to "result-high-42",
        )) {
            manifest.writeText(JSONObject(original).put(field, invalid).toString())
            assertNull(field, store.find(song))
        }
    }

    private fun writeTracks(output: StemOutput, frames: Long) {
        for (track in listOf(output.vocals, output.accompaniment)) {
            RandomAccessFile(track, "rw").use { it.setLength(44L + frames * 4) }
        }
    }
}
