package com.pisces312.piscesplayer.presentation.navigation

import android.net.Uri
import androidx.compose.runtime.Immutable


@Immutable
sealed class Screen(val route: String) {
    object Home : Screen("home")
    object Search : Screen("search")
    object Library : Screen("library")
    object Settings : Screen("settings")
    object ThirdPartyImport : Screen("third_party_import")
    object AiRequestLog : Screen("ai_request_log")
    object Accounts : Screen("settings_accounts?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "settings_accounts?highlightKey=$highlightKey" else "settings_accounts"
    }
    object SettingsCategory : Screen("settings_category/{categoryId}?highlightKey={highlightKey}") {
        fun createRoute(categoryId: String, highlightKey: String? = null) =
            if (highlightKey != null) "settings_category/$categoryId?highlightKey=$highlightKey" else "settings_category/$categoryId"
    }
    object PaletteStyle : Screen("palette_style_settings?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "palette_style_settings?highlightKey=$highlightKey" else "palette_style_settings"
    }
    object Experimental : Screen("experimental_settings?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "experimental_settings?highlightKey=$highlightKey" else "experimental_settings"
    }
    object NavBarCrRad : Screen("nav_bar_corner_radius?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "nav_bar_corner_radius?highlightKey=$highlightKey" else "nav_bar_corner_radius"
    }
    object PlaylistDetail : Screen("playlist_detail/{playlistId}") {
        const val ARG_PLAYLIST_ID = "playlistId"

        fun createRoute(playlistId: String) = "playlist_detail/$playlistId"
    }

    object  DailyMixScreen : Screen("daily_mix")
    object RecentlyPlayed : Screen("recently_played")
    object AiMixes : Screen("ai_mixes")
    object StatsHotSongs : Screen("stats_hot_songs")
    object StatsTopArtists : Screen("stats_top_artists")
    object StatsTopAlbums : Screen("stats_top_albums")
    object Duplicates : Screen("duplicates?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "duplicates?highlightKey=$highlightKey" else "duplicates"
    }
    object GenreDetail : Screen("genre_detail/{genreId}") {
        fun createRoute(genreId: String) = "genre_detail/$genreId"
    }
    object DJSpace : Screen("dj_space")
    object AlbumDetail : Screen("album_detail/{albumId}") {
        fun createRoute(albumId: Long) = "album_detail/$albumId"
    }

    object ArtistDetail : Screen("artist_detail/{artistId}") {
        fun createRoute(artistId: Long) = "artist_detail/$artistId"
    }

    object YearDetail : Screen("year_detail/{year}") {
        fun createRoute(year: Int) = "year_detail/$year"
    }

    object EditTransition : Screen("edit_transition?playlistId={playlistId}") {
        fun createRoute(playlistId: String?) =
            if (playlistId != null) "edit_transition?playlistId=$playlistId" else "edit_transition"
    }

    object About : Screen("about")
    object EasterEgg : Screen("easter_egg")

    object ArtistSettings : Screen("artist_settings?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "artist_settings?highlightKey=$highlightKey" else "artist_settings"
    }
    object DelimiterConfig : Screen("delimiter_config")
    object WordDelimiterConfig : Screen("word_delimiter_config")
    object Equalizer : Screen("equalizer?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "equalizer?highlightKey=$highlightKey" else "equalizer"
    }
    object DeviceCapabilities : Screen("device_capabilities?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "device_capabilities?highlightKey=$highlightKey" else "device_capabilities"
    }
    object NavidromeDashboard : Screen("navidrome_dashboard")
    object JellyfinDashboard : Screen("jellyfin_dashboard")
    object CloudDownloads : Screen("cloud_downloads")
    object Updates : Screen("updates")

    object AudioBookmarks : Screen("audio_bookmarks")
    object AudioBookmarkFolder : Screen("audio_bookmarks/{songId}") {
        fun createRoute(songId: String) = "audio_bookmarks/${Uri.encode(songId)}"
    }

    object ChordProgression : Screen("chord_progression/{songId}") {
        fun createRoute(songId: String) = "chord_progression/${Uri.encode(songId)}"
    }
    object Medley : Screen("medley/{songId}") {
        fun createRoute(songId: String) = "medley/${Uri.encode(songId)}"
    }

    object ScoreChoice : Screen("score_choice/{songId}") {
        fun createRoute(songId: String) = "score_choice/${Uri.encode(songId)}"
    }

    object OriginalAudioScore : Screen("original_audio_score/{songId}?pianoMode={pianoMode}") {
        fun createRoute(songId: String, piano: Boolean) = "original_audio_score/${Uri.encode(songId)}?pianoMode=$piano"
    }
    object MelodyScore : Screen("melody_score/{songId}?scoreRequest={scoreRequest}") {
        internal fun createRoute(songId: String, request: com.pisces312.piscesplayer.presentation.score.ScoreRequest) =
            "melody_score/${Uri.encode(songId)}?scoreRequest=${request.name}"
    }

    object MusicGameHub : Screen("music_games")
    object TalkingPiano : Screen("talking_piano")
    object KaraokePicker : Screen("karaoke_picker")
    object KaraokeStage : Screen("karaoke_stage?songId={songId}&startMs={startMs}&fromPlayer={fromPlayer}") {
        fun createRoute(songId: String, startMs: Long = 0, fromPlayer: Boolean = false) =
            "karaoke_stage?songId=${Uri.encode(songId)}&startMs=${startMs.coerceAtLeast(0)}&fromPlayer=$fromPlayer"

        const val draftRoute = "karaoke_stage"
    }

    /** 「音乐学习」第五个 root tab：古典熏陶入口 + 练耳/节拍器等学习功能。 */
    object MusicLearning : Screen("music_learning")

    /** 古典熏陶：作曲家紧凑列表 / 收藏乐曲 双 tab。 */
    object ClassicalBrowse : Screen("classical_browse")

    /** 古典熏陶：某作曲家的作品集分组页。 */
    object ClassicalComposer : Screen("classical_composer/{albumId}") {
        fun createRoute(albumId: Long) = "classical_composer/$albumId"
    }

    /** 古典熏陶：某作品集（跨作曲家「作品集」tab 点入）的详情页。 */
    object ClassicalWork : Screen("classical_work/{albumId}/{workKey}") {
        fun createRoute(albumId: Long, workKey: String) =
            "classical_work/$albumId/${Uri.encode(workKey)}"
    }

    /** 「MIDI 曲库」：内置非古典 MIDI + 用户自己的 MIDI 文件。 */
    object MidiLibrary : Screen("midi_library")

    object SleepSoundscape : Screen("sleep_soundscape")
    object Metronome : Screen("metronome")

    object MusicQuiz : Screen("music_quiz")

    object RhythmSongPicker : Screen("rhythm_song_picker")

    object GameBenchmark : Screen("game_benchmark")

    object RhythmSetup : Screen("rhythm_setup/{songId}") {
        fun createRoute(songId: String) = "rhythm_setup/${Uri.encode(songId)}"
    }

    object RhythmGame : Screen("rhythm_game/{songId}/{chartId}") {
        fun createRoute(songId: String, chartId: String) =
            "rhythm_game/${Uri.encode(songId)}/${Uri.encode(chartId)}"
    }

    /**
     * Quick start: prepare the missing charts (master + Easy/Hard under the v1 preset) and jump
     * straight into the game. [difficulty] is [DIFFICULTY_EASY] / [DIFFICULTY_HARD] to start
     * that rung directly, [DIFFICULTY_PREPARE] to prepare first and then pop the rung chooser
     * (the song picker's game icon), or [DIFFICULTY_PICK] to pop the chooser first (the
     * song-info game button).
     */
    object RhythmQuick : Screen("rhythm_quick/{songId}/{difficulty}") {
        const val DIFFICULTY_PICK = "pick"
        const val DIFFICULTY_PREPARE = "prepare"
        const val DIFFICULTY_EASY = "easy"
        const val DIFFICULTY_HARD = "hard"

        fun createRoute(songId: String, difficulty: String = DIFFICULTY_PICK) =
            "rhythm_quick/${Uri.encode(songId)}/$difficulty"
    }

    object RhythmRecord : Screen("rhythm_record/{songId}") {
        fun createRoute(songId: String) = "rhythm_record/${Uri.encode(songId)}"
    }

}
