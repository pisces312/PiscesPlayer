package com.pisces312.piscesplayer.utils

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.pisces312.piscesplayer.MainActivity
import com.pisces312.piscesplayer.MainActivityIntentContract
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.home.HomeCard
import com.pisces312.piscesplayer.data.preferences.UserPreferencesRepository
import com.pisces312.piscesplayer.presentation.navigation.HomeCardShortcutResolver
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages launcher shortcuts and persists the last playlist for Quick Settings tiles.
 */
@Singleton
class AppShortcutManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val userPreferencesRepository: UserPreferencesRepository
) {
    companion object {
        private const val SHORTCUT_ID_LAST_PLAYLIST = "last_playlist"
        private const val HOME_CARD_LAUNCH_FLAGS = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val homePinMutex = Mutex()
    private val _homePins = MutableStateFlow(HomePins())
    val homePins = _homePins.asStateFlow()

    data class HomePins(
        val pinnedIds: Set<String>? = null,
        val supported: Boolean? = null,
        val queryFailed: Boolean = false,
    )

    enum class PinResult { Requested, Unsupported, Failed }

    suspend fun pinHomeCard(card: HomeCard, label: String): PinResult {
        val id = HomeCardShortcutResolver.shortcutId(card) ?: return PinResult.Failed
        return homePinMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
                        _homePins.value = _homePins.value.copy(supported = false)
                        return@withContext PinResult.Unsupported
                    }
                    val intent = Intent(context, MainActivity::class.java).apply {
                        action = MainActivityIntentContract.ACTION_OPEN_HOME_CARD
                        addFlags(HOME_CARD_LAUNCH_FLAGS)
                        putExtra(MainActivityIntentContract.EXTRA_HOME_CARD_TYPE, card.type.name)
                        card.targetId?.let { putExtra(MainActivityIntentContract.EXTRA_HOME_CARD_TARGET_ID, it) }
                    }
                    val shortcut = ShortcutInfoCompat.Builder(context, id)
                        .setActivity(LauncherIcon.current(context).component(context))
                        .setShortLabel(label)
                        .setLongLabel(label)
                        .setIcon(HomeShortcutIconFactory.createIcon(context, card.type))
                        .setIntent(intent)
                        .build()
                    val callback = Intent(context, ShortcutPinCallbackReceiver::class.java).apply {
                        action = ShortcutPinCallbackReceiver.ACTION_PINNED
                        data = Uri.Builder().scheme("piscesplayer").authority("shortcut-pinned").appendPath(id).build()
                    }
                    val sender = PendingIntent.getBroadcast(
                        context, 0, callback, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ).intentSender
                    // Android resolves the stable ID against the default launcher.
                    if (ShortcutManagerCompat.requestPinShortcut(context, shortcut, sender)) {
                        PinResult.Requested
                    } else {
                        PinResult.Failed
                    }
                } catch (e: RuntimeException) {
                    Timber.w(e, "Unable to request home card shortcut")
                    PinResult.Failed
                }
            }
        }
    }

    suspend fun refreshHomePins() = homePinMutex.withLock {
        val status = withContext(Dispatchers.IO) {
            try {
                val supported = ShortcutManagerCompat.isRequestPinShortcutSupported(context)
                val manager = checkNotNull(context.getSystemService(ShortcutManager::class.java))
                val pinned = manager.pinnedShortcuts.filter { it.id.startsWith(HomeCardShortcutResolver.ID_PREFIX) }
                updateHomeCardShortcuts(manager, pinned, LauncherIcon.current(context).component(context))
                HomePins(pinned.mapTo(mutableSetOf()) { it.id }, supported)
            } catch (e: RuntimeException) {
                Timber.w(e, "Unable to query pinned home card shortcuts")
                null
            }
        }
        _homePins.value = status ?: _homePins.value.copy(queryFailed = true)
    }

    private fun updateHomeCardShortcuts(
        manager: ShortcutManager,
        pinned: List<ShortcutInfo>,
        launcher: ComponentName,
    ) {
        try {
            val updates = pinned.mapNotNull { shortcut ->
                val intent = shortcut.intent
                if (shortcut.isImmutable || intent?.action != MainActivityIntentContract.ACTION_OPEN_HOME_CARD ||
                    (shortcut.activity == launcher && (intent.flags and HOME_CARD_LAUNCH_FLAGS) == HOME_CARD_LAUNCH_FLAGS)
                ) return@mapNotNull null
                ShortcutInfo.Builder(context, shortcut.id)
                    .setActivity(launcher)
                    .setIntent(intent.addFlags(HOME_CARD_LAUNCH_FLAGS))
                    .build()
            }
            if (updates.isNotEmpty() && !manager.updateShortcuts(updates)) {
                Timber.w("Home card shortcut updates are rate limited")
            }
        } catch (e: RuntimeException) {
            Timber.w(e, "Unable to update pinned home card shortcuts")
        }
    }

    internal suspend fun setLauncherIcon(icon: LauncherIcon) {
        homePinMutex.withLock {
            withContext(Dispatchers.IO) { LauncherIcon.apply(context, icon) }
        }
        refreshLauncherShortcuts()
    }

    suspend fun refreshLauncherShortcuts() {
        refreshHomePins()
        withContext(Dispatchers.IO) {
            try {
                val launcher = LauncherIcon.current(context).component(context)
                val manager = checkNotNull(context.getSystemService(ShortcutManager::class.java))
                if (manager.dynamicShortcuts.any { it.id == SHORTCUT_ID_LAST_PLAYLIST && it.activity == launcher }) {
                    return@withContext
                }
                val playlistId = userPreferencesRepository.lastPlaylistIdFlow.first() ?: return@withContext
                val playlistName = userPreferencesRepository.lastPlaylistNameFlow.first() ?: return@withContext
                publishLastPlaylistShortcut(playlistId, playlistName)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Unable to restore the last-playlist shortcut on the current launcher icon")
            }
        }
    }

    /**
     * Updates the dynamic shortcut for the last played playlist and persists
     * the playlist ID/name to DataStore for Quick Settings tile access.
     * @param playlistId The ID of the playlist
     * @param playlistName The display name of the playlist
     */
    fun updateLastPlaylistShortcut(playlistId: String, playlistName: String) {
        scope.launch {
            userPreferencesRepository.setLastPlaylist(playlistId, playlistName)
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) {
            return
        }
        publishLastPlaylistShortcut(playlistId, playlistName)
    }

    private fun publishLastPlaylistShortcut(playlistId: String, playlistName: String) {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivityIntentContract.ACTION_OPEN_PLAYLIST
            putExtra(MainActivityIntentContract.EXTRA_PLAYLIST_ID, playlistId)
        }

        val shortcut = ShortcutInfoCompat.Builder(context, SHORTCUT_ID_LAST_PLAYLIST)
            .setActivity(LauncherIcon.current(context).component(context))
            .setShortLabel(playlistName)
            .setLongLabel(playlistName)
            .setIcon(IconCompat.createWithResource(context, R.drawable.shortcut_playlist_purple))
            .setIntent(intent)
            .build()

        ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(SHORTCUT_ID_LAST_PLAYLIST))
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
    }

    /**
     * Removes the last playlist shortcut if it exists.
     */
    fun removeLastPlaylistShortcut() {
        scope.launch {
            userPreferencesRepository.clearLastPlaylist()
        }
        ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(SHORTCUT_ID_LAST_PLAYLIST))
    }
}
