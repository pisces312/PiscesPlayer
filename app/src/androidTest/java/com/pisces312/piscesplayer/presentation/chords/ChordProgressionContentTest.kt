package com.pisces312.piscesplayer.presentation.chords

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pisces312.piscesplayer.data.chords.ChordSegment
import com.pisces312.piscesplayer.data.chords.ChordSymbol
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChordProgressionContentTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun playheadHighlightAndChordClickUseOriginalTimelineAfterTranspose() {
        val timeline = ChordTimeline(2_000, listOf(
            ChordSegment(0, requireNotNull(ChordSymbol.parse("C"))),
            ChordSegment(1_000, requireNotNull(ChordSymbol.parse("G7/B"))),
        ))
        val position = mutableLongStateOf(0)
        val transpose = mutableIntStateOf(0)
        var jumpedTo = -1L
        compose.setContent {
            MaterialTheme {
                ChordProgressionContent(
                    timeline = timeline,
                    playingSong = true,
                    positionMs = { position.longValue },
                    transpose = transpose.intValue,
                    onTranspose = { transpose.intValue = it },
                    saving = false,
                    saveFailed = false,
                    onJump = { jumpedTo = it },
                    onCorrect = { _, _, _ -> },
                )
            }
        }
        compose.onNode(hasText("C") and hasAnyAncestor(isSelected()), useUnmergedTree = true).assertExists()

        compose.runOnIdle {
            transpose.intValue = 2
            position.longValue = 1_000
        }
        compose.onNode(hasText("A7/C♯") and hasAnyAncestor(isSelected()), useUnmergedTree = true).assertExists()
        compose.onNodeWithText("D").performClick()
        compose.runOnIdle { assertEquals(0L, jumpedTo) }
    }
}
