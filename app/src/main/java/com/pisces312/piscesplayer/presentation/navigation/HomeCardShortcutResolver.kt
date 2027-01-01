package com.pisces312.piscesplayer.presentation.navigation

import android.net.Uri
import android.os.Parcelable
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import com.pisces312.piscesplayer.data.home.HomeCard
import com.pisces312.piscesplayer.data.home.HomeCardType
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.parcelize.Parcelize
import timber.log.Timber

sealed interface HomeCardDestination {
    data class Page(val screen: Screen) : HomeCardDestination
    data class Playlist(val id: String) : HomeCardDestination
    data object Streaming : HomeCardDestination
}

@Parcelize
data class HomeCardShortcutRequest(
    val requestId: String,
    val type: HomeCardType,
    val targetId: String?,
) : Parcelable

object HomeCardShortcutResolver {
    const val ID_PREFIX = "home_card_"

    fun resolve(type: HomeCardType, targetId: String?): HomeCardDestination? = when (type) {
        HomeCardType.AI_PLAYLIST -> HomeCardDestination.Page(Screen.AiMixes)
        HomeCardType.DAILY_MIX -> HomeCardDestination.Page(Screen.DailyMixScreen)
        HomeCardType.GAME_RHYTHM -> HomeCardDestination.Page(Screen.RhythmSongPicker)
        HomeCardType.GAME_QUIZ -> HomeCardDestination.Page(Screen.MusicQuiz)
        HomeCardType.GAME_KARAOKE -> HomeCardDestination.Page(Screen.KaraokePicker)
        HomeCardType.GAME_TALKING_PIANO -> HomeCardDestination.Page(Screen.TalkingPiano)
        HomeCardType.SOUNDSCAPE -> HomeCardDestination.Page(Screen.SleepSoundscape)
        HomeCardType.LEARN_CLASSICAL -> HomeCardDestination.Page(Screen.ClassicalBrowse)
        HomeCardType.LEARN_MIDI -> HomeCardDestination.Page(Screen.MidiLibrary)
        HomeCardType.LEARN_EAR -> null
        HomeCardType.LEARN_METRONOME -> HomeCardDestination.Page(Screen.Metronome)
        HomeCardType.STREAMING -> HomeCardDestination.Streaming
        HomeCardType.SETTINGS -> HomeCardDestination.Page(Screen.Settings)
        HomeCardType.PLAYLIST -> targetId?.takeIf { it.isNotBlank() }?.let { HomeCardDestination.Playlist(it) }
    }

    fun shortcutId(card: HomeCard): String? = when (val destination = resolve(card.type, card.targetId)) {
        null -> null
        is HomeCardDestination.Playlist -> "${ID_PREFIX}playlist_${destination.id}"
        else -> ID_PREFIX + card.type.name.lowercase()
    }

    fun parse(typeName: String?, targetId: String?, requestId: String): HomeCardShortcutRequest? {
        val type = HomeCardType.entries.firstOrNull { it.name == typeName } ?: return null
        val destination = resolve(type, targetId) ?: return null
        return HomeCardShortcutRequest(requestId, type, (destination as? HomeCardDestination.Playlist)?.id)
    }
}

internal fun NavController.navigateToHomeCard(destination: HomeCardDestination): Boolean {
    val current = currentBackStackEntry
    return when (destination) {
        is HomeCardDestination.Page -> {
            val route = destination.screen.route
            current?.destination?.route == route || navigateSafely(route)
        }
        is HomeCardDestination.Playlist -> {
            val onPlaylist = current?.destination?.route == Screen.PlaylistDetail.route
            if (onPlaylist && current.arguments?.getString(Screen.PlaylistDetail.ARG_PLAYLIST_ID) == destination.id) {
                true
            } else {
                navigateSafely(Screen.PlaylistDetail.createRoute(Uri.encode(destination.id))) {
                    launchSingleTop = !onPlaylist
                }
            }
        }
        HomeCardDestination.Streaming ->
            current?.destination?.route == Screen.Home.route || navigateSafely(Screen.Home.route)
    }
}

internal suspend fun NavController.consumeHomeCardShortcuts(
    pending: StateFlow<HomeCardShortcutRequest?>,
    confirm: (String) -> Unit,
    onPageOpened: () -> Unit,
) {
    combine(pending, currentBackStackEntryFlow) { request, entry -> request to entry }
        .collectLatest { (request, entry) ->
            if (request == null) return@collectLatest
            val state = entry.lifecycle.currentStateFlow.first {
                it == Lifecycle.State.DESTROYED || it.isAtLeast(Lifecycle.State.STARTED)
            }
            if (state == Lifecycle.State.DESTROYED ||
                currentBackStackEntry != entry ||
                pending.value?.requestId != request.requestId
            ) return@collectLatest

            val destination = HomeCardShortcutResolver.resolve(request.type, request.targetId)
            if (destination == null) {
                Timber.w("Ignoring invalid home card shortcut of type %s", request.type)
                confirm(request.requestId)
                return@collectLatest
            }
            try {
                // The Home screen confirms streaming after opening its provider sheet.
                if (navigateToHomeCard(destination) && destination != HomeCardDestination.Streaming) {
                    onPageOpened()
                    confirm(request.requestId)
                }
            } catch (e: IllegalArgumentException) {
                Timber.w(e, "Cannot open home card shortcut of type %s", request.type)
                confirm(request.requestId)
            } catch (e: IllegalStateException) {
                Timber.w(e, "Cannot open home card shortcut of type %s", request.type)
                confirm(request.requestId)
            }
        }
}
