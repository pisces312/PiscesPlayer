package com.pisces312.piscesplayer.presentation.navigation

import com.google.common.truth.Truth.assertThat
import com.pisces312.piscesplayer.data.home.HomeCard
import com.pisces312.piscesplayer.data.home.HomeCardSize
import com.pisces312.piscesplayer.data.home.HomeCardType
import org.junit.jupiter.api.Test

class HomeCardShortcutResolverTest {
    @Test
    fun eachCardResolvesToItsHomeDestination() {
        val routes = mapOf(
            HomeCardType.AI_PLAYLIST to HomeCardDestination.Page(Screen.AiMixes),
            HomeCardType.DAILY_MIX to HomeCardDestination.Page(Screen.DailyMixScreen),
            HomeCardType.GAME_RHYTHM to HomeCardDestination.Page(Screen.RhythmSongPicker),
            HomeCardType.GAME_QUIZ to HomeCardDestination.Page(Screen.MusicQuiz),
            HomeCardType.GAME_KARAOKE to HomeCardDestination.Page(Screen.KaraokePicker),
            HomeCardType.GAME_TALKING_PIANO to HomeCardDestination.Page(Screen.TalkingPiano),
            HomeCardType.SOUNDSCAPE to HomeCardDestination.Page(Screen.SleepSoundscape),
            HomeCardType.LEARN_CLASSICAL to HomeCardDestination.Page(Screen.ClassicalBrowse),
            HomeCardType.LEARN_MIDI to HomeCardDestination.Page(Screen.MidiLibrary),
            HomeCardType.LEARN_EAR to null,
            HomeCardType.LEARN_METRONOME to HomeCardDestination.Page(Screen.Metronome),
            HomeCardType.STREAMING to HomeCardDestination.Streaming,
            HomeCardType.SETTINGS to HomeCardDestination.Page(Screen.Settings),
            HomeCardType.PLAYLIST to HomeCardDestination.Playlist("id"),
        )
        assertThat(routes.keys).containsExactlyElementsIn(HomeCardType.entries)
        routes.forEach { (type, destination) ->
            val card = HomeCard("uid", type, "id", HomeCardSize.S_1x1)
            assertThat(HomeCardShortcutResolver.resolve(type, card.targetId)).isEqualTo(destination)
            assertThat(HomeCardShortcutResolver.shortcutId(card) != null).isEqualTo(destination != null)
        }
    }

    @Test
    fun playlistIdsSurviveLayoutChangesAndPreserveSpecialCharacters() {
        val id = "external/folder?#%2F"
        val card = HomeCard("first", HomeCardType.PLAYLIST, id, HomeCardSize.S_1x1)
        val shortcut = HomeCardShortcutResolver.shortcutId(card)
        assertThat(shortcut).isEqualTo("home_card_playlist_$id")
        assertThat(HomeCardShortcutResolver.shortcutId(card.copy(uid = "second", size = HomeCardSize.L_2x2)))
            .isEqualTo(shortcut)
        assertThat(HomeCardShortcutResolver.shortcutId(card.copy(targetId = "external/folder?#/")))
            .isNotEqualTo(shortcut)
        assertThat(HomeCardShortcutResolver.parse("PLAYLIST", id, "request")?.targetId).isEqualTo(id)
    }

    @Test
    fun incomingIntentsUseOnlyWhitelistedTypesAndRequirePlaylistIds() {
        assertThat(HomeCardShortcutResolver.parse(null, null, "request")).isNull()
        assertThat(HomeCardShortcutResolver.parse("settings?test=true", null, "request")).isNull()
        assertThat(HomeCardShortcutResolver.parse("LEARN_EAR", null, "request")).isNull()
        assertThat(HomeCardShortcutResolver.parse("PLAYLIST", null, "request")).isNull()
        assertThat(HomeCardShortcutResolver.parse("PLAYLIST", " \t", "request")).isNull()
        assertThat(HomeCardShortcutResolver.parse("SETTINGS", "ignored", "request"))
            .isEqualTo(HomeCardShortcutRequest("request", HomeCardType.SETTINGS, null))
    }
}
