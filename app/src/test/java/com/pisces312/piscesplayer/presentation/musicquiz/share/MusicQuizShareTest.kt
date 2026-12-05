package com.pisces312.piscesplayer.presentation.musicquiz.share

import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.musicquiz.MusicQuizAnswerRecord
import com.pisces312.piscesplayer.data.musicquiz.MusicQuizQuestion
import com.pisces312.piscesplayer.data.musicquiz.MusicQuizRunSummary
import com.pisces312.piscesplayer.data.musicquiz.MusicQuizTrack
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicQuizShareTest {
    private fun record(
        index: Int,
        title: String,
        artist: String = "Artist",
        isCorrect: Boolean = true,
        timedOut: Boolean = false,
    ) = MusicQuizAnswerRecord(
        roundIndex = index,
        question = MusicQuizQuestion(
            track = MusicQuizTrack(
                id = "track-$index",
                title = title,
                artist = artist,
                albumArtUriString = null,
                durationMs = 180_000,
                playbackUri = "file:///music/$index",
            ),
            clipStartMs = 0,
            options = emptyList(),
        ),
        selectedOptionId = if (isCorrect) "track-$index" else null,
        isCorrect = isCorrect,
        timedOut = timedOut,
        scoreAwarded = if (isCorrect) 100 else 0,
        activeElapsedMs = 1_200,
    )

    @Test
    fun `empty run has no marks, songs or badges`() {
        val share = MusicQuizRunSummary(0, 0, 0, 0, 0, emptyList())
            .toQuizShareResult("Endless", newRecord = false, newStreak = false)

        assertEquals(emptyList<MusicQuizShareMark>(), share.marks)
        assertEquals(emptyList<String>(), share.songs)
        assertEquals(emptyList<Int>(), share.badges)
    }

    @Test
    fun `marks split correct, wrong and timed out answers`() {
        val summary = MusicQuizRunSummary(
            score = 320,
            correctCount = 2,
            totalRounds = 4,
            maxStreak = 2,
            averageCorrectAnswerMs = 1_240,
            records = listOf(
                record(0, "First"),
                record(1, "Second", isCorrect = false),
                record(2, "Third", isCorrect = false, timedOut = true),
                record(3, "Fourth"),
            ),
        )

        val share = summary.toQuizShareResult("Classic", newRecord = false, newStreak = false)

        assertEquals(
            listOf(
                MusicQuizShareMark.CORRECT,
                MusicQuizShareMark.WRONG,
                MusicQuizShareMark.TIMEOUT,
                MusicQuizShareMark.CORRECT,
            ),
            share.marks,
        )
        assertEquals(1, share.wrongCount)
        assertEquals(1, share.timeoutCount)
        assertEquals(listOf("First · Artist", "Second · Artist", "Third · Artist", "Fourth · Artist"), share.songs)
    }

    @Test
    fun `blank artist keeps only the title in the song list`() {
        val share = MusicQuizRunSummary(100, 1, 1, 1, 1_000, listOf(record(0, "Solo", artist = "")))
            .toQuizShareResult("Standard", newRecord = false, newStreak = false)

        assertEquals(listOf("Solo"), share.songs)
    }

    @Test
    fun `a perfect round earns the all correct badge next to the records`() {
        val summary = MusicQuizRunSummary(
            score = 1_280,
            correctCount = 2,
            totalRounds = 2,
            maxStreak = 2,
            averageCorrectAnswerMs = 900,
            records = listOf(record(0, "First"), record(1, "Second")),
        )

        val share = summary.toQuizShareResult("Standard", newRecord = true, newStreak = true)

        assertEquals(
            listOf(
                R.string.game_share_new_record,
                R.string.music_quiz_new_streak_record,
                R.string.quiz_share_all_correct,
            ),
            share.badges,
        )
    }

    @Test
    fun `one miss drops the all correct badge`() {
        val summary = MusicQuizRunSummary(
            score = 900,
            correctCount = 1,
            totalRounds = 2,
            maxStreak = 1,
            averageCorrectAnswerMs = 900,
            records = listOf(record(0, "First"), record(1, "Second", isCorrect = false)),
        )

        val share = summary.toQuizShareResult("Standard", newRecord = false, newStreak = false)

        assertEquals(emptyList<Int>(), share.badges)
    }
}
