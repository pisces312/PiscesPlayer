package com.pisces312.piscesplayer.presentation.musicquiz.share

import androidx.annotation.StringRes
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.musicquiz.MusicQuizAnswerRecord
import com.pisces312.piscesplayer.data.musicquiz.MusicQuizRunSummary

/** One answer-sheet cell: the quiz counterpart of the rhythm judgement breakdown. */
internal enum class MusicQuizShareMark { CORRECT, WRONG, TIMEOUT }

/**
 * Everything the quiz poster needs. Deliberately separate from the rhythm share model: a quiz run
 * has no chart, no single song to hide and no judgements, it has an answer sheet instead.
 */
internal data class MusicQuizShareResult(
    val mode: String,
    val score: Int,
    val correctCount: Int,
    val totalRounds: Int,
    val wrongCount: Int,
    val timeoutCount: Int,
    val maxStreak: Int,
    val averageCorrectAnswerMs: Long,
    val marks: List<MusicQuizShareMark>,
    val songs: List<String>,
    @StringRes val badges: List<Int>,
)

internal fun MusicQuizRunSummary.toQuizShareResult(
    mode: String,
    newRecord: Boolean,
    newStreak: Boolean,
): MusicQuizShareResult {
    val marks = records.map { it.shareMark() }
    return MusicQuizShareResult(
        mode = mode,
        score = score,
        correctCount = correctCount,
        totalRounds = totalRounds,
        wrongCount = marks.count { it == MusicQuizShareMark.WRONG },
        timeoutCount = marks.count { it == MusicQuizShareMark.TIMEOUT },
        maxStreak = maxStreak,
        averageCorrectAnswerMs = averageCorrectAnswerMs,
        marks = marks,
        songs = records.map { it.shareSongLine() },
        badges = buildList {
            if (newRecord) add(R.string.game_share_new_record)
            if (newStreak) add(R.string.music_quiz_new_streak_record)
            if (totalRounds > 0 && correctCount == totalRounds) add(R.string.quiz_share_all_correct)
        },
    )
}

private fun MusicQuizAnswerRecord.shareMark(): MusicQuizShareMark = when {
    isCorrect -> MusicQuizShareMark.CORRECT
    timedOut -> MusicQuizShareMark.TIMEOUT
    else -> MusicQuizShareMark.WRONG
}

private fun MusicQuizAnswerRecord.shareSongLine(): String {
    val track = question.track
    return if (track.artist.isBlank()) track.title else "${track.title} · ${track.artist}"
}
