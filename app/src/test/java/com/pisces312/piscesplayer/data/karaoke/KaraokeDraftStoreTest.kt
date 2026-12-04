package com.pisces312.piscesplayer.data.karaoke

import com.pisces312.piscesplayer.data.stems.wavHeader
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KaraokeDraftStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun restoresOnlyTheAlignedExcerptFromPrivateCopies() {
        val root = folder.newFolder()
        val backingPcm = ByteArray(24) { it.toByte() }
        val voicePcm = ByteArray(12) { (32 + it).toByte() }
        val backing = folder.newFile().apply { writeBytes(wavHeader(6) + backingPcm) }
        val voice = folder.newFile().apply { writeBytes(voicePcm) }

        val sealed = KaraokeDraftStore(root).seal(
            "彩排", true, -4, backing, voice, KaraokePcmWindow(2, 1, 3), 0.6f,
        )
        assertTrue(backing.delete())
        assertTrue(voice.delete())

        val loaded = checkNotNull(KaraokeDraftStore(root).load())
        assertEquals(sealed, loaded)
        assertEquals("彩排", loaded.songTitle)
        assertEquals(3L, loaded.frames)
        assertEquals(-4, loaded.semitones)
        assertEquals(0.6f, loaded.backingGain)
        assertTrue(loaded.interrupted)
        assertFalse(loaded.legacyMix)
        assertArrayEquals(wavHeader(3) + backingPcm.copyOfRange(8, 20), loaded.backing.readBytes())
        assertArrayEquals(voicePcm.copyOfRange(2, 8), checkNotNull(loaded.voice).readBytes())
    }

    @Test
    fun keepsLegacyMixByteForByteAndDiscardsItExplicitly() {
        val root = folder.newFolder()
        val wav = wavHeader(2) + ByteArray(8) { (it + 1).toByte() }
        val cachedMix = folder.newFile().apply { writeBytes(wav) }
        val store = KaraokeDraftStore(root)

        val legacy = store.recoverLegacy(cachedMix, "Legacy", false)
        assertTrue(legacy.legacyMix)
        assertNull(legacy.voice)
        assertArrayEquals(wav, legacy.backing.readBytes())
        assertEquals(legacy, KaraokeDraftStore(root).load())
        assertFalse(cachedMix.exists())

        store.discard()
        assertNull(KaraokeDraftStore(root).load())
        assertFalse(legacy.backing.exists())
    }

    @Test
    fun interruptedSealLeavesNoDraftAndAllowsRetry() {
        val root = folder.newFolder()
        val backing = folder.newFile().apply { writeBytes(wavHeader(6) + ByteArray(24)) }
        val voice = folder.newFile().apply { writeBytes(ByteArray(12)) }
        val store = KaraokeDraftStore(root)
        val window = KaraokePcmWindow(1, 1, 4)
        var copyChecks = 0
        assertThrows(CancellationException::class.java) {
            store.seal("Retry", false, 0, backing, voice, window, 1f) {
                if (++copyChecks == 2) throw CancellationException()
            }
        }

        assertNull(KaraokeDraftStore(root).load())
        assertTrue(root.listFiles().orEmpty().isEmpty())
        val sealed = store.seal("Retry", false, 0, backing, voice, window, 1f)
        assertThrows(IllegalStateException::class.java) {
            store.seal("Overwrite", false, 0, backing, voice, window, 1f)
        }
        assertEquals(sealed, KaraokeDraftStore(root).load())
    }
}
