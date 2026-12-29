package com.pisces312.piscesplayer.presentation.navigation

import android.os.Parcel
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.pisces312.piscesplayer.data.home.HomeCardType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.parcelize.parcelableCreator
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCardShortcutNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val pending = MutableStateFlow<HomeCardShortcutRequest?>(null)
    private val confirmed = mutableListOf<String>()
    private val setupComplete = mutableStateOf(true)
    private val playerExpanded = mutableStateOf(false)
    private val pagesOpened = mutableListOf<String?>()
    private lateinit var navController: NavHostController

    @Test
    fun playlistIdsRoundTripAndDifferentPlaylistsRetainBackHistory() {
        val first = "external/folder?#%2F"
        val second = "external/folder?#/"
        setContent()

        open("first", HomeCardType.PLAYLIST, first)
        composeRule.onNodeWithText(first).assertIsDisplayed()
        val firstEntry = composeRule.runOnIdle { navController.currentBackStackEntry }
        open("repeat", HomeCardType.PLAYLIST, first)
        composeRule.runOnIdle {
            assertThat(navController.currentBackStackEntry).isSameInstanceAs(firstEntry)
        }
        open("second", HomeCardType.PLAYLIST, second)
        composeRule.onNodeWithText(second).assertIsDisplayed()

        composeRule.runOnIdle { navController.popBackStack() }
        composeRule.onNodeWithText(first).assertIsDisplayed()
        composeRule.runOnIdle { navController.popBackStack() }
        composeRule.onNodeWithText("Library").assertIsDisplayed()
    }

    @Test
    fun streamingOpensHomeFromLibraryAndWaitsForTheSheetToConfirm() {
        setContent()
        composeRule.onNodeWithText("Library").assertIsDisplayed()
        open("stream", HomeCardType.STREAMING)
        composeRule.onNodeWithText("Home").assertIsDisplayed()
        composeRule.runOnIdle {
            assertThat(pending.value?.requestId).isEqualTo("stream")
            assertThat(pagesOpened).isEmpty()
            confirm("stream")
            navController.popBackStack()
        }
        composeRule.onNodeWithText("Library").assertIsDisplayed()
    }

    @Test
    fun settingsShortcutClosesTheExpandedPlayerAfterOpeningThePage() {
        playerExpanded.value = true
        setContent()
        composeRule.onNodeWithText("Expanded player").assertIsDisplayed()

        open("settings", HomeCardType.SETTINGS)

        composeRule.onNodeWithText("Settings").assertIsDisplayed()
        composeRule.onNodeWithText("Expanded player").assertDoesNotExist()
        composeRule.runOnIdle {
            assertThat(pagesOpened).containsExactly(Screen.Settings.route)
            assertThat(confirmed).containsExactly("settings")
            navController.popBackStack()
        }
        composeRule.onNodeWithText("Library").assertIsDisplayed()
    }

    @Test
    fun restoredRequestWaitsForSetupAndIsConsumedOnce() {
        setupComplete.value = false
        val request = HomeCardShortcutRequest("restored", HomeCardType.PLAYLIST, "restored/id")
        val parcel = Parcel.obtain()
        try {
            request.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            pending.value = parcelableCreator<HomeCardShortcutRequest>().createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }

        setContent()
        composeRule.onNodeWithText("Setup").assertIsDisplayed()
        composeRule.runOnIdle {
            assertThat(confirmed).isEmpty()
            assertThat(pending.value).isEqualTo(request)
            setupComplete.value = true
        }
        composeRule.onNodeWithText("restored/id").assertIsDisplayed()
        composeRule.runOnIdle {
            assertThat(confirmed).containsExactly("restored")
            assertThat(pending.value).isNull()
        }
    }

    private fun open(id: String, type: HomeCardType, targetId: String? = null) {
        composeRule.runOnIdle { pending.value = HomeCardShortcutRequest(id, type, targetId) }
    }

    private fun confirm(id: String) {
        if (pending.value?.requestId == id) {
            confirmed += id
            pending.value = null
        }
    }

    private fun setContent() {
        composeRule.setContent {
            if (setupComplete.value) {
                val nav = rememberNavController()
                navController = nav
                LaunchedEffect(nav) {
                    nav.consumeHomeCardShortcuts(pending, ::confirm) {
                        pagesOpened += nav.currentDestination?.route
                        playerExpanded.value = false
                    }
                }
                NavHost(nav, startDestination = Screen.Library.route) {
                    composable(Screen.Library.route) { Text("Library") }
                    composable(Screen.Home.route) { Text("Home") }
                    composable(Screen.Settings.route) { Text("Settings") }
                    composable(
                        Screen.PlaylistDetail.route,
                        arguments = listOf(navArgument(Screen.PlaylistDetail.ARG_PLAYLIST_ID) { type = NavType.StringType }),
                    ) { entry ->
                        Text(entry.arguments?.getString(Screen.PlaylistDetail.ARG_PLAYLIST_ID).orEmpty())
                    }
                }
                if (playerExpanded.value) Text("Expanded player")
            } else {
                Text("Setup")
            }
        }
    }
}
