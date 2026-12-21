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
import androidx.test.platform.app.InstrumentationRegistry
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.chords.ChordClip
import com.pisces312.piscesplayer.data.chords.ChordSegment
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import io.github.pisces312.music.score.ChordSymbol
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

    @Test
    fun selectsFourChordsForSearchWithoutStartingOriginalPlayback() {
        val timeline = ChordTimeline(5_000L, listOf("D", "C", "G", "Am", "F").mapIndexed { index, chord ->
            ChordSegment(index * 1_000L, requireNotNull(ChordSymbol.parse(chord)))
        })
        val find = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.chord_match_find)
        var query: ChordClip? = null
        var jumped = false
        compose.setContent {
            MaterialTheme {
                ChordProgressionContent(
                    timeline = timeline,
                    playingSong = false,
                    positionMs = { 0L },
                    transpose = 0,
                    onTranspose = {},
                    saving = false,
                    saveFailed = false,
                    onJump = { jumped = true },
                    onCorrect = { _, _, _ -> },
                    onFindMatches = { query = it },
                )
            }
        }
        compose.onNodeWithText(find).performClick()
        compose.onNodeWithText("C").performClick()
        compose.onNodeWithText("C → G → Am → F").assertExists()
        compose.onNodeWithText(find).performClick()
        compose.runOnIdle {
            assertEquals(1_000L, query?.startMs)
            assertEquals(5_000L, query?.endMs)
            assertEquals(false, jumped)
        }
    }
}
