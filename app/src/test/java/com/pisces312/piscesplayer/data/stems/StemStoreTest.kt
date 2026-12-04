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

        RandomAccessFile(partial.vocals, "rw").use { it.setLength(44L + 200 * 4) }
        RandomAccessFile(partial.accompaniment, "rw").use { it.setLength(44L + 200 * 4) }
        val saved = store.publish(song, partial, 200)
        assertEquals(saved, store.find(song))
        assertNull(store.find(other))
        assertNull(store.find(song.copy(size = 1201)))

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
        assertNull(store.find(song, StemQuality.HIGH))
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
    fun pruneKeepsHighManifestAndItsGeneration() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val parent = temp.root.resolve(song.key).apply { mkdir() }
        val high = parent.resolve("result-high-42").apply { mkdir() }
        val manifest = parent.resolve("manifest-high.json").apply {
            writeText("""{"generation":"result-high-42"}""")
        }

        store.prune(song, null)

        assertTrue(manifest.isFile)
        assertTrue(high.isDirectory)
    }

    @Test
    fun profilesKeepIndependentResultsForTheSameSong() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val fast = store.createOutput(song, StemQuality.FAST).also { writeTracks(it, 50) }
        val fastResult = store.publish(song, fast, 50, StemQuality.FAST)
        assertNull(store.find(song, StemQuality.HIGH))

        val high = store.createOutput(song, StemQuality.HIGH).also { writeTracks(it, 60) }
        val highResult = store.publish(song, high, 60, StemQuality.HIGH)

        assertTrue(high.directory.name.matches(Regex("result-high-[0-9]+")))
        assertEquals(fastResult, store.find(song, StemQuality.FAST))
        assertEquals(highResult, store.find(song, StemQuality.HIGH))
        assertNull(store.find(song.copy(modified = 2), StemQuality.HIGH))
        assertTrue(store.remove(song))
        assertNull(store.find(song, StemQuality.FAST))
        assertNull(store.find(song, StemQuality.HIGH))
    }

    @Test
    fun retryPrunesOldGenerationsOnlyAfterPlaybackStops() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val fast = store.createOutput(song).also { writeTracks(it, 50) }
        val fastResult = store.publish(song, fast, 50)
        val oldHigh = store.createOutput(song, StemQuality.HIGH).also { writeTracks(it, 60) }
        store.publish(song, oldHigh, 60, StemQuality.HIGH)
        val retry = store.createOutput(song, StemQuality.HIGH).also { writeTracks(it, 70) }
        val retryResult = store.publish(song, retry, 70, StemQuality.HIGH)

        store.prune(song, oldHigh.directory)

        assertTrue(oldHigh.directory.isDirectory)
        assertEquals(fastResult, store.find(song))
        assertEquals(retryResult, store.find(song, StemQuality.HIGH))

        store.prune(song, null)
        assertFalse(oldHigh.directory.exists())
    }

    @Test
    fun highCacheRequiresMatchingProfileModelWeightsPipelineAndGeneration() {
        val store = StemStore(temp.root)
        val song = StemSource("content://media/1", "Track", 1200, 1)
        val high = store.createOutput(song, StemQuality.HIGH).also { writeTracks(it, 60) }
        store.publish(song, high, 60, StemQuality.HIGH)
        val manifest = high.directory.resolveSibling("manifest-high.json")
        val original = manifest.readText()
        val fast = store.createOutput(song).also { writeTracks(it, 60) }

        for ((field, invalid) in mapOf(
            "profile" to "FAST",
            "model" to "obsolete-model",
            "weightsSha256" to JSONArray(listOf("obsolete-digest")),
            "pipelineVersion" to 0,
            "generation" to fast.directory.name,
        )) {
            manifest.writeText(JSONObject(original).put(field, invalid).toString())
            assertNull(field, store.find(song, StemQuality.HIGH))
        }
    }

    private fun writeTracks(output: StemOutput, frames: Long) {
        for (track in listOf(output.vocals, output.accompaniment)) {
            RandomAccessFile(track, "rw").use { it.setLength(44L + frames * 4) }
        }
    }
}
