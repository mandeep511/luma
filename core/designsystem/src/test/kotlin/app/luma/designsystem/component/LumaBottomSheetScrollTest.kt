package app.luma.designsystem.component

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sheet body is the one scroll owner: tall content reaches its last row, short content has no
 * range to bounce, the title stays put, and a drag that starts on the body still dismisses.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class LumaBottomSheetScrollTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(
        rows: Int,
        height: Int = 360,
        onDismiss: () -> Unit = {},
    ) {
        rule.setContent {
            LumaTheme {
                Box(Modifier.width(360.dp).height(height.dp)) {
                    LumaBottomSheet(
                        visible = true,
                        onDismissRequest = onDismiss,
                        title = "View options",
                    ) {
                        repeat(rows) { index ->
                            LumaListRow("Row $index", onClick = {})
                        }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    @Test
    fun aTallBodyReachesItsLastRow() {
        show(rows = 12)

        rule.onNodeWithText("Row 11").assertIsNotDisplayed()
        rule.onNodeWithText("Row 11").performScrollTo().assertIsDisplayed()
    }

    /**
     * Touch, not the semantics action: the sheet's no-op overscroll effect must forward the delta
     * to `performScroll`. It used to return zero without scrolling, which made every sheet body
     * dead to a finger while the programmatic path still worked.
     */
    @Test
    fun aBodyScrollsUnderAFinger() {
        show(rows = 12)
        rule.onNodeWithText("Row 0").assertIsDisplayed()

        rule.onNodeWithText("Row 0").performTouchInput { swipeUp() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()

        rule.onNodeWithText("Row 0").assertIsNotDisplayed()
    }

    @Test
    fun theTitleStaysFixedWhileTheBodyScrolls() {
        show(rows = 12)
        val before = rule.onNodeWithText("View options").getUnclippedBoundsInRoot()

        rule.onNodeWithText("Row 11").performScrollTo().assertIsDisplayed()

        val after = rule.onNodeWithText("View options").getUnclippedBoundsInRoot()
        assertEquals(before.top, after.top)
        assertEquals(before.bottom, after.bottom)
    }

    @Test
    fun aBodyThatFitsHasNoScrollRange() {
        show(rows = 2)

        val range =
            rule
                .onNode(hasScrollAction())
                .fetchSemanticsNode()
                .config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals(0f, range.maxValue())
    }

    @Test
    fun aDragOnTheTitleStillDismisses() {
        var dismissed = 0
        show(rows = 12, onDismiss = { dismissed++ })

        rule.onNodeWithText("View options").performTouchInput {
            swipe(
                start = center,
                end = center + Offset(0f, 240.dp.toPx()),
                durationMillis = 180,
            )
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()

        assertTrue("a title drag must reach the dismiss decision", dismissed > 0)
    }

    @Test
    fun aDragThatStartsOnTheBodyStillDismisses() {
        var dismissed = 0
        show(rows = 12, onDismiss = { dismissed++ })

        rule.onNodeWithText("Row 0").performTouchInput {
            swipe(
                start = center,
                end = center + Offset(0f, 200.dp.toPx()),
                durationMillis = 180,
            )
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()

        assertTrue("a body drag must reach the dismiss decision", dismissed > 0)
    }
}
