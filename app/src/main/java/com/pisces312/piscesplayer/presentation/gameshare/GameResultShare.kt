package com.pisces312.piscesplayer.presentation.gameshare

import androidx.annotation.StringRes
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.musicquiz.MusicQuizRunSummary
import com.pisces312.piscesplayer.presentation.rhythm.RhythmJudgement
import com.pisces312.piscesplayer.presentation.rhythm.RhythmSessionResult
import java.util.Locale

internal data class ShareSong(val title: String, val artist: String)

internal data class ShareMetric(@StringRes val label: Int, val value: String)

internal data class GameResultShare(
    @StringRes val game: Int,
    val mode: String,
    val score: Int,
    val stats: List<ShareMetric>,
    val details: List<ShareMetric>,
    val badges: List<Int>,
    val song: ShareSong? = null,
) {
    fun withoutSong(): GameResultShare = copy(song = null)
}

internal fun RhythmSessionResult.toShareResult(
    song: ShareSong?,
    completed: Boolean,
    newRecord: Boolean,
    locale: Locale,
): GameResultShare {
    val misses = counts[RhythmJudgement.MISS] ?: 0
    return GameResultShare(
        game = R.string.rhythm_setup_title,
        mode = difficultyName,
        score = score,
        stats = listOf(
            ShareMetric(R.string.game_share_accuracy, String.format(locale, "%.2f%%", accuracy * 100)),
            ShareMetric(R.string.game_share_combo, String.format(locale, "%,d", maxCombo)),
        ),
        details = listOf(
            ShareMetric(R.string.game_share_perfect, String.format(locale, "%,d", counts[RhythmJudgement.PERFECT] ?: 0)),
            ShareMetric(R.string.game_share_great, String.format(locale, "%,d", counts[RhythmJudgement.GREAT] ?: 0)),
            ShareMetric(R.string.game_share_good, String.format(locale, "%,d", counts[RhythmJudgement.GOOD] ?: 0)),
            ShareMetric(R.string.game_share_miss, String.format(locale, "%,d", misses)),
        ),
        badges = buildList {
            if (!completed) {
                add(R.string.game_share_unfinished)
            } else {
                if (newRecord) add(R.string.game_share_new_record)
                if (noteCount > 0 && maxCombo == noteCount && misses == 0) add(R.string.game_share_full_combo)
            }
        },
        song = song,
    )
}

internal fun MusicQuizRunSummary.toShareResult(
    mode: String,
    newRecord: Boolean,
    newStreak: Boolean,
    locale: Locale,
): GameResultShare = GameResultShare(
    game = R.string.music_games_quiz_title,
    mode = mode,
    score = score,
    stats = buildList {
        if (totalRounds > 0) {
            add(ShareMetric(R.string.game_share_correct, String.format(locale, "%,d / %,d", correctCount, totalRounds)))
        }
        add(ShareMetric(R.string.game_share_streak, String.format(locale, "%,d", maxStreak)))
    },
    details = if (correctCount > 0) {
        listOf(ShareMetric(R.string.game_share_average_time, String.format(locale, "%.1f", averageCorrectAnswerMs / 1_000.0)))
    } else {
        emptyList()
    },
    badges = buildList {
        if (newRecord) add(R.string.game_share_new_record)
        if (newStreak) add(R.string.music_quiz_new_streak_record)
    },
)
