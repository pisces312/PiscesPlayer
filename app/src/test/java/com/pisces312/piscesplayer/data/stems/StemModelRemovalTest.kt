package com.pisces312.piscesplayer.data.stems

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StemModelRemovalTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun removingLegacyModelKeepsSpleeterAndGeneratedTracks() = runTest {
        val separation = StemSeparation(
            mockk<Context> { every { noBackupFilesDir } returns temp.root },
            backgroundScope,
            mockk(),
            mockk(),
        )
        val fast = temp.root.resolve("models/sherpa-spleeter-2stems-fp16").apply { mkdirs() }
        fast.resolve("vocals.fp16.onnx").writeBytes(ByteArray(2))
        val high = temp.root.resolve("models/mel-band-roformer-kj-60cb6b4").apply { mkdirs() }
        val interruptedImport = high.resolve("import-stale").apply { mkdirs() }
        interruptedImport.resolve("melband_roformer_vocals.onnx").writeBytes(ByteArray(3))
        val tracks = temp.root.resolve("stems/song/result-high-1").apply { mkdirs() }
        val vocals = tracks.resolve("song.vocals.wav").apply { writeBytes(ByteArray(4)) }

        val storage = separation.modelStorage.produceIn(backgroundScope)
        assertEquals(mapOf(StoredStemModel.SPLEETER to 2L, StoredStemModel.LEGACY to 3L), storage.receive().bytes)
        assertTrue(separation.removeModel(StoredStemModel.LEGACY))
        assertFalse(high.exists())
        assertTrue(vocals.isFile)
        assertEquals(mapOf(StoredStemModel.SPLEETER to 2L), storage.receive().bytes)
        assertTrue(separation.removeModel(StoredStemModel.LEGACY))
    }
}
