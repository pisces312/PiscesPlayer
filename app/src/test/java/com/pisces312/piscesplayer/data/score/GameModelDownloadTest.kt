package com.pisces312.piscesplayer.data.score

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class GameModelDownloadTest {
    private val letters = "abc".encodeToByteArray()
    private val lettersHash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test
    fun verifiesExactArchiveAndReportsCompletedProgress() {
        val saved = ByteArrayOutputStream()
        val progress = mutableListOf<Float>()
        copyVerifiedGameArchive(ByteArrayInputStream(letters), saved, 3, lettersHash, {}, progress::add)
        assertArrayEquals(letters, saved.toByteArray())
        assertEquals(1f, progress.last())
    }

    @Test
    fun rejectsTruncationOversizeAndSameSizeCorruption() {
        for (data in listOf("ab", "abcd", "abd")) {
            val saved = ByteArrayOutputStream()
            assertThrows(IOException::class.java) {
                copyVerifiedGameArchive(ByteArrayInputStream(data.encodeToByteArray()), saved, 3, lettersHash, {}, {})
            }
            check(saved.size() <= 3)
        }
    }

    @Test
    fun propagatesCancellationBeforeWriting() {
        val saved = ByteArrayOutputStream()
        assertThrows(CancellationException::class.java) {
            copyVerifiedGameArchive(ByteArrayInputStream(letters), saved, 3, lettersHash, {
                throw CancellationException()
            }, {})
        }
        assertEquals(0, saved.size())
    }
}
