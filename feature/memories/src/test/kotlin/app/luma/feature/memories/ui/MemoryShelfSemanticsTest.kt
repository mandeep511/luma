package app.luma.feature.memories.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.core.model.MemoryId
import app.luma.designsystem.foundation.LocalRootPageInteracting
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.memories.FakePipeline
import app.luma.feature.memories.MemoryFixtures
import app.luma.feature.memories.state.MemoryCopy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemoryShelfSemanticsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun initialShelfWaitsForRootGestureButRemovalNeverWaits() {
        val card = MemoryFixtures.card()
        var dragging by mutableStateOf(true)
        var cards by mutableStateOf(listOf(card))
        rule.setContent {
            LumaTheme {
                CompositionLocalProvider(LocalRootPageInteracting provides { dragging }) {
                    MemoryShelf(cards, FakePipeline(), onOpen = { _, _ -> }, onSeeAll = {})
                }
            }
        }
        val description = MemoryCopy.card(card).description
        rule.onNodeWithContentDescription(description).assertDoesNotExist()
        rule.runOnIdle { dragging = false }
        rule.onNodeWithContentDescription(description).assertExists()
        rule.runOnIdle {
            dragging = true
            cards = emptyList()
        }
        rule.onNodeWithContentDescription(description).assertDoesNotExist()
    }

    @Test
    fun individualMemoryAndWholePageHaveSeparateActions() {
        val card = MemoryFixtures.card()
        var opened: MemoryId? = null
        var pageOpens = 0
        rule.setContent {
            LumaTheme {
                MemoryShelf(
                    cards = listOf(card),
                    thumbnails = FakePipeline(),
                    onOpen = { selected, _ -> opened = selected.id },
                    onSeeAll = { pageOpens++ },
                )
            }
        }
        rule.onNodeWithContentDescription(MemoryCopy.card(card).description).performClick()
        assertEquals(card.id, opened)
        assertEquals(0, pageOpens)
        rule.onNodeWithText("See all").performClick()
        assertEquals(1, pageOpens)
    }
}
