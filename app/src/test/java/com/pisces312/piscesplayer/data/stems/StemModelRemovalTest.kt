package com.pisces312.piscesplayer.data.stems

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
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
    fun removingHighModelKeepsFastModelAndGeneratedTracks() = runTest {
        val separation = StemSeparation(
            mockk<Context> { every { noBackupFilesDir } returns temp.root },
            backgroundScope,
            mockk(),
            mockk { every { lastStemQualityFlow } returns flowOf(StemQuality.FAST) },
        )
        val fast = temp.root.resolve("models/${StemQuality.FAST.modelId}").apply { mkdirs() }
        fast.resolve("vocals.fp16.onnx").writeBytes(ByteArray(2))
        val high = temp.root.resolve("models/${StemQuality.HIGH.modelId}").apply { mkdirs() }
        val interruptedImport = high.resolve("import-stale").apply { mkdirs() }
        interruptedImport.resolve("melband_roformer_vocals.onnx").writeBytes(ByteArray(3))
        val tracks = temp.root.resolve("stems/song/result-high-1").apply { mkdirs() }
        val vocals = tracks.resolve("song.vocals.wav").apply { writeBytes(ByteArray(4)) }

        val storage = separation.modelStorage.produceIn(backgroundScope)
        assertEquals(mapOf(StemQuality.FAST to 2L, StemQuality.HIGH to 3L), storage.receive().bytes)
        assertTrue(separation.removeModel(StemQuality.HIGH))
        assertFalse(high.exists())
        assertTrue(vocals.isFile)
        assertEquals(mapOf(StemQuality.FAST to 2L), storage.receive().bytes)
        assertTrue(separation.removeModel(StemQuality.HIGH))
    }
}
