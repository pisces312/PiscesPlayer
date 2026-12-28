package com.pisces312.piscesplayer.inference

import android.net.Uri
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.pisces312.piscesplayer.data.database.LYRICS_REVIEW_SOURCE
import com.pisces312.piscesplayer.data.database.LyricsEntity
import com.pisces312.piscesplayer.data.database.PiscesPlayerDatabase
import com.pisces312.piscesplayer.data.lyrics.compareLyricLines
import com.pisces312.piscesplayer.data.lyrics.lyricModelDirectory
import com.pisces312.piscesplayer.data.lyrics.toReviewLines
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.utils.LyricsUtils
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LyricInferenceDeviceTest {
    @Test
    fun separatesOnDeviceAndReviewsTheOriginalAudio() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixtures = File(context.cacheDir, "lyrics-device-test")
        val weights = listOf("vocals.fp16.onnx", "accompaniment.fp16.onnx").map { File(fixtures, it) }
        val original = File(fixtures, "sung-mix.wav")
        val reference = File(fixtures, "sung-reference.lrc")
        assumeTrue("Requires the local song, reference and both model sets",
            (weights + original + reference + File(lyricModelDirectory(context), "model.int8.onnx")).all(File::isFile))
        val client = inferenceEntryPoint(context).inferenceClient()
        val scratch = File(fixtures, "cold.pcm")
        val vocals = File(fixtures, "cold-vocals.wav")
        val backing = File(fixtures, "cold-backing.wav")
        try {
            val pcm = withContext(Dispatchers.IO) {
                RhythmPcmDecoder.decodeToFile(context, Uri.fromFile(original), "audio/wav", scratch) {}
            }
            assertTrue(client.separate(pcm, weights, vocals, backing, {}, {}) > 0)
            val draft = client.lyrics(pcm, vocals, "zh") {}
            File(fixtures, "cold-result.json").writeText(Json.encodeToString(draft))
            assertTrue(requireNotNull(draft.firstOrNull()?.timeMs) in 30_000..34_000)
            val referenceLines = LyricsUtils.parseLyrics(reference.readText()).toReviewLines(0)
            val rows = compareLyricLines(referenceLines, draft)
            assertTrue(rows.count { it.original != null && it.suggestion != null } >= 15)
            val changed = rows.first { it.original != null && it.suggestion != null &&
                it.original.text != it.suggestion.text && it.original.timeMs != it.suggestion.timeMs }
            assertEquals(changed.original?.timeMs, changed.acceptText().selected?.timeMs)
            assertEquals(changed.suggestion?.text, changed.acceptText().selected?.text)
            assertEquals(changed.original?.text, changed.acceptTime().selected?.text)
            assertEquals(changed.suggestion?.timeMs, changed.acceptTime().selected?.timeMs)
        } finally {
            listOf(scratch, vocals, backing).forEach(File::delete)
        }
    }

    @Test
    fun appliesAndRestoresBothNewAndExistingLyrics() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, PiscesPlayerDatabase::class.java).build()
        try {
            withContext(Dispatchers.IO) {
                val sqlite = db.openHelper.writableDatabase
                PiscesPlayerDatabase.installSongsSearchSyncTriggers(sqlite)
                val dao = db.lyricsDao()
                val original = LyricsEntity(12, "[00:04.000]original", true, "remote")
                val reviewed = LyricsEntity(12, "[00:07.500]reviewed", true, LYRICS_REVIEW_SOURCE)
                val newLyrics = reviewed.copy(songId = 13)
                dao.insert(original)
                assertTrue(dao.replaceReviewedLyrics(12, original, reviewed))
                assertFalse(dao.replaceReviewedLyrics(12, original, original))
                dao.insert(original.copy(content = "background update"))
                assertEquals(reviewed, dao.getLyrics(12))
                sqlite.query("SELECT content FROM lyrics_fts WHERE rowid = 12").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(reviewed.content, it.getString(0))
                }
                assertTrue(dao.replaceReviewedLyrics(12, reviewed, original))
                assertEquals(original, dao.getLyrics(12))
                assertTrue(dao.replaceReviewedLyrics(13, null, newLyrics))
                assertTrue(dao.replaceReviewedLyrics(13, newLyrics, null))
                assertNull(dao.getLyrics(13))
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun recognizesTimedLyricsAndRejectsInstrumentalFixture() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixtures = File(context.cacheDir, "lyrics-device-test")
        assumeTrue("Requires the local reference fixtures and downloaded models",
            listOf("sung-mix.wav", "sung-vocals.wav", "instrumental-mix.wav", "instrumental-vocals.wav").all {
                File(fixtures, it).isFile
            } && File(lyricModelDirectory(context), "model.int8.onnx").isFile)
        val client = inferenceEntryPoint(context).inferenceClient()
        for ((name, language) in listOf("sung" to "zh", "instrumental" to "en")) {
            val original = File(fixtures, "$name-mix.wav")
            val vocals = File(fixtures, "$name-vocals.wav")
            val scratch = File(fixtures, "$name.pcm")
            try {
                val pcm = withContext(Dispatchers.IO) {
                    RhythmPcmDecoder.decodeToFile(context, Uri.fromFile(original), "audio/wav", scratch) {}
                }
                val lines = client.lyrics(pcm, vocals, language) {}
                File(fixtures, "$name-result.json").writeText(Json.encodeToString(lines))
                if (name == "sung") {
                    val times = lines.map { requireNotNull(it.timeMs) }
                    assertTrue("Expected a usable draft", times.size >= 10)
                    assertTrue("First onset is relative to the original track", times.first() in 30_000..34_000)
                    assertTrue("Timestamps advance across windows", times.zipWithNext().all { it.first < it.second })
                } else {
                    assertTrue("Instrumental fixture should not generate lyrics", lines.isEmpty())
                }
            } finally {
                scratch.delete()
            }
        }
    }
}
