package com.pisces312.piscesplayer.utils

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.pisces312.piscesplayer.MainActivity
import com.pisces312.piscesplayer.MainActivityIntentContract
import com.pisces312.piscesplayer.data.home.HomeCard
import com.pisces312.piscesplayer.data.home.HomeCardSize
import com.pisces312.piscesplayer.data.home.HomeCardType
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppShortcutManagerTest {
    private val platform = mockk<ShortcutManager>()
    private val context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        override fun getSystemService(name: String): Any? =
            if (name == Context.SHORTCUT_SERVICE) platform else super.getSystemService(name)
    }
    private val manager = AppShortcutManager(context, mockk())
    private val targetId = "server/playlist?#%2F"
    private val id = "home_card_playlist_$targetId"
    private val card = HomeCard("card", HomeCardType.PLAYLIST, targetId, HomeCardSize.S_1x1)
    private val reuseFlags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP

    @Test
    fun existingPinDoesNotBlockTheCurrentLauncherAndLaunchReusesMainActivity() = runBlocking {
        val request = slot<ShortcutInfo>()
        every { platform.isRequestPinShortcutSupported } returns true
        every { platform.pinnedShortcuts } returns listOf(pinnedShortcut(reuseFlags))
        every { platform.requestPinShortcut(capture(request), any()) } returns true
        manager.refreshHomePins()
        assertThat(manager.homePins.value.pinnedIds).containsExactly(id)

        assertThat(manager.pinHomeCard(card, "Playlist")).isEqualTo(AppShortcutManager.PinResult.Requested)

        assertThat(request.captured.id).isEqualTo(id)
        assertLaunchIntent(checkNotNull(request.captured.intent))
        verify(exactly = 0) { platform.updateShortcuts(any()) }
    }

    @Test
    fun refreshUpdatesTheLaunchIntentOfPreviouslyPinnedCardsInPlace() = runBlocking {
        val updates = slot<List<ShortcutInfo>>()
        val unrelated = ShortcutInfo.Builder(context, "last_playlist")
            .setIntent(Intent(MainActivityIntentContract.ACTION_OPEN_PLAYLIST))
            .setShortLabel("Last playlist")
            .build()
        every { platform.isRequestPinShortcutSupported } returns true
        every { platform.pinnedShortcuts } returns listOf(pinnedShortcut(0), unrelated)
        every { platform.updateShortcuts(capture(updates)) } returns true

        manager.refreshHomePins()

        val update = updates.captured.single()
        assertThat(update.id).isEqualTo(id)
        assertLaunchIntent(checkNotNull(update.intent))
    }

    private fun pinnedShortcut(flags: Int): ShortcutInfo = ShortcutInfo.Builder(context, id)
        .setShortLabel("Playlist")
        .setIntent(Intent(context, MainActivity::class.java).apply {
            action = MainActivityIntentContract.ACTION_OPEN_HOME_CARD
            putExtra(MainActivityIntentContract.EXTRA_HOME_CARD_TYPE, card.type.name)
            putExtra(MainActivityIntentContract.EXTRA_HOME_CARD_TARGET_ID, targetId)
            addFlags(flags)
        })
        .build()

    private fun assertLaunchIntent(intent: Intent) {
        assertThat(intent.component?.className).isEqualTo(MainActivity::class.java.name)
        assertThat(intent.action).isEqualTo(MainActivityIntentContract.ACTION_OPEN_HOME_CARD)
        assertThat(intent.flags).isEqualTo(reuseFlags)
        assertThat(intent.getStringExtra(MainActivityIntentContract.EXTRA_HOME_CARD_TYPE)).isEqualTo(card.type.name)
        assertThat(intent.getStringExtra(MainActivityIntentContract.EXTRA_HOME_CARD_TARGET_ID)).isEqualTo(targetId)
    }
}
