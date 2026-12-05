package com.pisces312.piscesplayer.presentation.gameshare

import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.musicquiz.MusicQuizRunSummary
import com.pisces312.piscesplayer.presentation.rhythm.RhythmJudgement
import com.pisces312.piscesplayer.presentation.rhythm.RhythmSessionResult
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

    @Test
    fun `empty quiz run omits accuracy and average time`() {
        val poster = MusicQuizRunSummary(0, 0, 0, 0, 0, emptyList())
            .toShareResult("Endless", newRecord = false, newStreak = false, Locale.US)

        assertEquals(listOf(R.string.game_share_streak), poster.stats.map { it.label })
        assertEquals(emptyList<ShareMetric>(), poster.details)
    }

    @Test
    fun `quiz shows the answered fraction and real correct answer time`() {
        val poster = MusicQuizRunSummary(820, 2, 3, 2, 1_240, emptyList())
            .toShareResult("Classic", newRecord = true, newStreak = true, Locale.US)

        assertEquals(listOf("2 / 3", "2"), poster.stats.map { it.value })
        assertEquals("1.2", poster.details.single().value)
        assertEquals(listOf(R.string.game_share_new_record, R.string.music_quiz_new_streak_record), poster.badges)
    }
}
