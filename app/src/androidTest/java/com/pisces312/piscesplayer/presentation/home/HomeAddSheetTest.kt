package com.pisces312.piscesplayer.presentation.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.platform.app.InstrumentationRegistry
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.home.HomeCard
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test

class HomeAddSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun karaokeShowsAddedWithoutReopeningTheSheet() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val karaokeTitle = context.getString(R.string.karaoke_title)
        var cards by mutableStateOf(persistentListOf<HomeCard>())
        composeRule.setContent {
            MaterialTheme {
                HomeAddSheet(
                    paddingValues = PaddingValues(),
                    cards = cards,
                    playlists = emptyList(),
                    onAddType = { type ->
                        cards = cards.adding(HomeCard("karaoke", type, size = HomeCardCatalog.forType(type).defaultSize))
                    },
                    onAddPlaylist = {},
                    onChoosePlaylist = {},
                    onEditLayout = {},
                    onOpenShortcuts = {},
                )
            }
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(karaokeTitle))
        composeRule.onNode(
            hasText(context.getString(R.string.home_grid_add)) and hasClickAction() and
                hasAnyAncestor(hasText(karaokeTitle)),
        ).performClick()

        composeRule.onNodeWithText(context.getString(R.string.home_grid_added)).assertIsDisplayed()
    }
}
