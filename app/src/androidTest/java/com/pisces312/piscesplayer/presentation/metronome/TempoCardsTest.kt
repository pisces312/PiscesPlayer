package com.pisces312.piscesplayer.presentation.metronome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TempoCardsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun presetCardsReorderAcrossColumnsWithoutSelectingTempo() = verifyDrag(columns = 2)

    @Test
    fun savedCardsReorderWithoutSelectingOrDeletingTempo() = verifyDrag(columns = 1)

    private fun verifyDrag(columns: Int) {
        val initial = (60..73).toList()
        var order by mutableStateOf(initial)
        var selected: Int? = null
        var longPressTimeout = 0L
        val commits = mutableListOf<List<Int>>()
        composeRule.setContent {
            longPressTimeout = LocalViewConfiguration.current.longPressTimeoutMillis
            MaterialTheme {
                Box(Modifier.fillMaxWidth().height(240.dp).testTag("grid")) {
                    TempoCards(order, columns, key = { it }, onReorder = { commits += it; order = it }) { bpm, drag, interaction, _ ->
                        Row {
                            TempoCard(
                                onClick = { selected = bpm },
                                modifier = Modifier.weight(1f).height(48.dp),
                                dragModifier = drag.testTag("tempo-$bpm"),
                                interactionSource = interaction,
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("$bpm") }
                            }
                            if (columns == 1) RemoveTempoButton(bpm) { order = order - bpm }
                        }
                    }
                }
            }
        }

        val grid = composeRule.onNodeWithTag("grid")
        val origin = grid.fetchSemanticsNode().boundsInRoot.topLeft
        val from = composeRule.onNodeWithTag("tempo-60").fetchSemanticsNode().boundsInRoot.center - origin
        val to = composeRule.onNodeWithTag("tempo-61").fetchSemanticsNode().boundsInRoot.center - origin
        grid.performTouchInput {
            down(from)
            advanceEventTime(longPressTimeout + 100)
            moveTo(to)
        }
        composeRule.waitForIdle()
        grid.performTouchInput { up() }
        composeRule.runOnIdle {
            assertThat(commits).hasSize(1)
            assertThat(order).containsExactlyElementsIn(listOf(61, 60) + initial.drop(2)).inOrder()
            assertThat(selected).isNull()
        }

        composeRule.onNodeWithTag("tempo-60").performTouchInput { click() }
        composeRule.runOnIdle { assertThat(selected).isEqualTo(60) }
    }
}
