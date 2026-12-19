package com.pisces312.piscesplayer.presentation.gameshare

import com.pisces312.piscesplayer.R
import io.github.pisces312.rhythm.RhythmJudgement
import io.github.pisces312.rhythm.RhythmSessionResult
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GameResultShareTest {
    private val rhythm = RhythmSessionResult(
        difficultyName = "Hard",
        noteCount = 4,
        score = 986_420,
        accuracy = 0.9874,
        maxCombo = 4,
        counts = mapOf(RhythmJudgement.PERFECT to 3, RhythmJudgement.GREAT to 1),
        errorsMs = listOf(99.0),
        offsetMs = 60.0,
    )

    @Test
    fun `completed full combo remains a full combo when saving the record fails`() {
        val poster = rhythm.toShareResult(null, completed = true, newRecord = false, Locale.US)

        assertEquals(listOf(R.string.game_share_full_combo), poster.badges)
        assertEquals("98.74%", poster.stats.first().value)
        assertEquals(listOf("3", "1", "0", "0"), poster.details.map { it.value })
    }

    @Test
    fun `early exit suppresses achievements even when its score is saved`() {
        val poster = rhythm.toShareResult(null, completed = false, newRecord = true, Locale.US)

        assertEquals(listOf(R.string.game_share_unfinished), poster.badges)
        assertEquals(986_420, poster.score)
    }

    @Test
    fun `practice poster labels skipped notes separately from misses`() {
        val poster = rhythm.copy(noteCount = 6, score = 650_000)
            .toShareResult(null, completed = true, newRecord = false, Locale.US, isPractice = true)

        assertEquals(listOf(R.string.rhythm_practice), poster.badges)
        assertEquals(650_000, poster.score)
        assertEquals(ShareMetric(R.string.game_share_miss, "0"), poster.details[3])
        assertEquals(ShareMetric(R.string.game_share_skipped, "2"), poster.details[4])
    }

    @Test
    fun `miss on a completed run prevents a full combo badge`() {
        val poster = rhythm.copy(maxCombo = 3, counts = mapOf(RhythmJudgement.MISS to 1))
            .toShareResult(null, completed = true, newRecord = true, Locale.US)

        assertEquals(listOf(R.string.game_share_new_record), poster.badges)
    }

    @Test
    fun `hidden song details leave the difficulty visible`() {
        val poster = rhythm.toShareResult(
            ShareSong("Secret Song", "Secret Artist"),
            completed = true,
            newRecord = false,
            Locale.US,
        ).withoutSong()

        assertNull(poster.song)
        assertEquals("Hard", poster.mode)
    }
}
