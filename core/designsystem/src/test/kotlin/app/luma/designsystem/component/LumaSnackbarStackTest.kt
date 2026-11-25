package app.luma.designsystem.component

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Feedback is a stack, not an invisible queue: several messages are readable at once, every card
 * has a visible dismiss route, and a swipe dismisses only the card under the finger.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class LumaSnackbarStackTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var state: LumaSnackbarHostState
    private lateinit var scope: CoroutineScope

    private fun show(vararg messages: String) {
        rule.setContent {
            LumaTheme(reducedMotion = true) {
                state = remember { LumaSnackbarHostState() }
                scope = rememberCoroutineScope()
                LumaSnackbarHost(state, Modifier.fillMaxSize())
            }
        }
        rule.runOnIdle {
            messages.forEach { message ->
                scope.launch { state.show(message, durationMillis = 60_000) }
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText(messages.last()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun threeCardsAreVisibleAtOnceAndTheOldestRetires() {
        show("One", "Two", "Three", "Four")

        rule.waitUntil(5_000) { state.current.size == 3 }
        rule.onAllNodesWithText("One").assertCountEquals(0)
        rule.onNodeWithText("Two").assertExists()
        rule.onNodeWithText("Three").assertExists()
        rule.onNodeWithText("Four").assertExists()
        rule.onAllNodesWithContentDescription("Dismiss").assertCountEquals(3)
    }

    @Test
    fun theCloseButtonDismissesThatCardOnly() {
        show("One", "Two")
        rule.onAllNodesWithContentDescription("Dismiss").assertCountEquals(2)

        rule.onAllNodesWithContentDescription("Dismiss")[0].performClick()

        rule.waitUntil(5_000) { state.current.size == 1 }
        rule.onNodeWithText("One").assertDoesNotExist()
        rule.onNodeWithText("Two").assertExists()
        assertEquals(1, rule.onAllNodesWithContentDescription("Dismiss").fetchSemanticsNodes().size)
    }

    @Test
    fun aHorizontalSwipeDismissesTheCard() {
        show("Swipe me away")

        rule.onAllNodesWithTag(SNACKBAR_CARD_TAG)[0].performTouchInput { swipeLeft() }

        rule.waitUntil(5_000) { state.current.isEmpty() }
        rule.onNodeWithText("Swipe me away").assertDoesNotExist()
    }
}
