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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Feedback is one physical deck, not an invisible queue or a growing column: the newest card is
 * readable, older ones recede behind it, the count handle fans them only on request, and every card
 * keeps its own Undo, close and swipe while fanned.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class LumaSnackbarStackTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var state: LumaSnackbarHostState
    private lateinit var scope: CoroutineScope

    private fun show(vararg messages: String, durationMillis: Int = 60_000) {
        rule.setContent {
            LumaTheme(reducedMotion = true) {
                state = remember { LumaSnackbarHostState() }
                scope = rememberCoroutineScope()
                LumaSnackbarHost(state, Modifier.fillMaxSize())
            }
        }
        rule.runOnIdle {
            messages.forEach { message ->
                scope.launch { state.show(message, durationMillis = durationMillis) }
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText(messages.last()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun theDeckKeepsOneCardAndOnlyItsControls() {
        show("One", "Two", "Three")

        rule.waitUntil(5_000) { state.current.size == 3 }
        rule.onNodeWithText("Three").assertExists()
        rule.onAllNodesWithContentDescription("Dismiss").assertCountEquals(1)
        rule.onNodeWithText("2 more").assertExists()
    }

    @Test
    fun theHandleFansTheDeckAndFoldsItAgain() {
        show("One", "Two", "Three")

        rule.onNodeWithText("2 more").performClick()
        rule.onNodeWithText("Hide").assertExists()
        rule.onNodeWithText("One").assertExists()
        rule.onNodeWithText("Two").assertExists()
        rule.onNodeWithText("Three").assertExists()
        rule.onAllNodesWithContentDescription("Dismiss").assertCountEquals(3)

        rule.onNodeWithText("Hide").performClick()
        rule.onNodeWithText("2 more").assertExists()
        rule.onAllNodesWithContentDescription("Dismiss").assertCountEquals(1)
    }

    @Test
    fun theCloseButtonDismissesThatCardOnly() {
        show("One", "Two", "Three")
        rule.onNodeWithText("2 more").performClick()

        rule.onAllNodesWithContentDescription("Dismiss")[0].performClick()

        rule.waitUntil(5_000) { state.current.size == 2 }
        rule.onNodeWithText("One").assertDoesNotExist()
        rule.onNodeWithText("Two").assertExists()
        rule.onNodeWithText("Three").assertExists()
    }

    @Test
    fun aHorizontalSwipeDismissesTheFrontCard() {
        show("One", "Two")

        // Composition order is oldest first; the newest card is the front of the deck.
        rule.onAllNodesWithTag(SNACKBAR_CARD_TAG)[1].performTouchInput { swipeLeft() }

        rule.waitUntil(5_000) { state.current.size == 1 }
        rule.onNodeWithText("One").assertExists()
        rule.onNodeWithText("Two").assertDoesNotExist()
    }

    @Test
    fun theFrontCardsActionStillResolves() {
        var result: LumaSnackbarResult? = null
        rule.setContent {
            LumaTheme(reducedMotion = true) {
                state = remember { LumaSnackbarHostState() }
                scope = rememberCoroutineScope()
                LumaSnackbarHost(state, Modifier.fillMaxSize())
            }
        }
        rule.runOnIdle {
            scope.launch {
                result =
                    state.show("Action me", actionLabel = "Undo", durationMillis = 60_000)
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Action me").fetchSemanticsNodes().isNotEmpty()
        }
        // The deck animates its height and card offset in; a touch injected mid-entrance can land
        // outside the moving card. Settle the entrance first, as a user would before tapping.
        rule.waitForIdle()
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(5_000) { result == LumaSnackbarResult.ActionPerformed }
    }

    @Test
    fun aLoneCardStillTimesOut() {
        show("Only", durationMillis = 600)

        rule.waitUntil(5_000) { state.current.isEmpty() }
        rule.onNodeWithText("Only").assertDoesNotExist()
    }

    @Test
    fun aFourthMessageRetiresTheOldest() {
        show("One", "Two", "Three", "Four")

        rule.waitUntil(5_000) { state.current.size == 3 }
        rule.onNodeWithText("2 more").performClick()
        rule.onNodeWithText("One").assertDoesNotExist()
        rule.onNodeWithText("Two").assertExists()
        rule.onNodeWithText("Three").assertExists()
        rule.onNodeWithText("Four").assertExists()
    }
}
