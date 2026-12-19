package com.pisces312.piscesplayer.presentation.gameshare

import androidx.annotation.StringRes
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.presentation.rhythm.skippedNoteCount
import io.github.pisces312.rhythm.RhythmJudgement
import io.github.pisces312.rhythm.RhythmSessionResult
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
    isPractice: Boolean = false,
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
        details = buildList {
            add(ShareMetric(R.string.game_share_perfect, String.format(locale, "%,d", counts[RhythmJudgement.PERFECT] ?: 0)))
            add(ShareMetric(R.string.game_share_great, String.format(locale, "%,d", counts[RhythmJudgement.GREAT] ?: 0)))
            add(ShareMetric(R.string.game_share_good, String.format(locale, "%,d", counts[RhythmJudgement.GOOD] ?: 0)))
            add(ShareMetric(R.string.game_share_miss, String.format(locale, "%,d", misses)))
            val skipped = skippedNoteCount
            if (isPractice && skipped > 0) {
                add(ShareMetric(R.string.game_share_skipped, String.format(locale, "%,d", skipped)))
            }
        },
        badges = buildList {
            if (isPractice) {
                add(R.string.rhythm_practice)
            } else if (!completed) {
                add(R.string.game_share_unfinished)
            } else {
                if (newRecord) add(R.string.game_share_new_record)
                if (noteCount > 0 && maxCombo == noteCount && misses == 0) add(R.string.game_share_full_combo)
            }
        },
        song = song,
    )
}
