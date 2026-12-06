package com.pisces312.piscesplayer.data.stems

import java.io.File
import kotlinx.coroutines.CancellationException
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StemModelInstallerTest {
    @get:Rule val temp = TemporaryFolder()

    private val wanted = setOf("vocals.fp16.onnx", "accompaniment.fp16.onnx")

    private fun archive(vararg entries: Pair<String, ByteArray>): File {
        val file = temp.newFile("model.tar.bz2")
        file.outputStream().use { out ->
            BZip2CompressorOutputStream(out).use { compressed ->
                TarArchiveOutputStream(compressed).use { tar ->
                    entries.forEach { (name, bytes) ->
                        val entry = TarArchiveEntry(name)
                        entry.size = bytes.size.toLong()
                        tar.putArchiveEntry(entry)
                        tar.write(bytes)
                        tar.closeArchiveEntry()
                    }
                }
            }
        }
        return file
    }

    @Test
    fun extractsOnlyTheTwoWeightsRegardlessOfDirectoryLevel() {
        val vocals = ByteArray(300_000) { 7 }
        val accompaniment = ByteArray(200_000) { 9 }
        val archive = archive(
            "sherpa-onnx-spleeter-2stems-fp16/vocals.fp16.onnx" to vocals,
            "sherpa-onnx-spleeter-2stems-fp16/accompaniment.fp16.onnx" to accompaniment,
            "sherpa-onnx-spleeter-2stems-fp16/README.md" to "notes".toByteArray(),
        )
        val target = temp.newFolder("extracted")
        var lastProgress = 0f

        extractSpleeterModels(archive, target, wanted, 500_000L, {}, { lastProgress = it })

        assertEquals(wanted, target.listFiles()!!.map { it.name }.toSet())
        assertArrayEquals(vocals, File(target, "vocals.fp16.onnx").readBytes())
        assertArrayEquals(accompaniment, File(target, "accompaniment.fp16.onnx").readBytes())
        assertTrue(lastProgress > 0f)
    }

    @Test
    fun missingWeightIsReportedAsMismatch() {
        val archive = archive("sherpa-onnx-spleeter-2stems-fp16/vocals.fp16.onnx" to ByteArray(16))
        val target = temp.newFolder("extracted")

        val error = assertThrows(StemModelInstallException::class.java) {
            extractSpleeterModels(archive, target, wanted, 32L, {}, {})
        }

        assertEquals(StemModelInstallFailure.MISMATCH, error.failure)
    }

    @Test
    fun cancellationStopsExtraction() {
        val archive = archive(
            "sherpa-onnx-spleeter-2stems-fp16/vocals.fp16.onnx" to ByteArray(200_000),
            "sherpa-onnx-spleeter-2stems-fp16/accompaniment.fp16.onnx" to ByteArray(200_000),
        )
        val target = temp.newFolder("extracted")

        assertThrows(CancellationException::class.java) {
            extractSpleeterModels(archive, target, wanted, 400_000L, { throw CancellationException() }, {})
        }
    }
}
