package com.pisces312.piscesplayer.presentation.home

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.home.HomeCard
import com.pisces312.piscesplayer.data.home.HomeCardSize
import com.pisces312.piscesplayer.data.home.HomeCardType
import com.pisces312.piscesplayer.utils.AppShortcutManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class HomeShortcutSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun systemPinStillOffersToAddToTheCurrentLauncher() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val card = HomeCard("card", HomeCardType.SETTINGS, size = HomeCardSize.S_1x1)
        val requested = AtomicBoolean(false)
        val shortcutManager = mockk<AppShortcutManager> {
            every { homePins } returns MutableStateFlow(
                AppShortcutManager.HomePins(pinnedIds = setOf("home_card_settings"), supported = true),
            )
            coEvery { refreshHomePins() } returns Unit
            coEvery { pinHomeCard(card, any()) } coAnswers {
                requested.set(true)
                AppShortcutManager.PinResult.Requested
            }
        }
        composeRule.setContent {
            HomeShortcutSheet(listOf(card), emptyMap(), shortcutManager, onDismiss = {}, onAddCards = {})
        }

        composeRule.onNodeWithText(context.getString(R.string.home_grid_shortcut_add))
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil { requested.get() }
    }
}
