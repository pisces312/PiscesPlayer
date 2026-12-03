package com.pisces312.piscesplayer.data.stems

import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
}
