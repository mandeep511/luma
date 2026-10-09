package app.luma.designsystem

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaNumberField
import app.luma.designsystem.screenshot.SheetScreen
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port-420dpi")
class InteractionTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun backEvent(progress: Float) =
        BackEventCompat(100f * progress, 1200f, progress, BackEventCompat.EDGE_LEFT)

    @Test
    fun predictiveBackCommitDismissesSheet() {
        var dismissed = false
        rule.setContent { LumaTheme { SheetScreen(onDismiss = { dismissed = true }) } }
        rule.waitForIdle()
        val d = rule.activity.onBackPressedDispatcher
        rule.runOnUiThread {
            d.dispatchOnBackStarted(backEvent(0f))
            d.dispatchOnBackProgressed(backEvent(0.5f))
        }
        rule.waitForIdle()
        assertFalse("progress alone must not dismiss", dismissed)
        rule.runOnUiThread { d.onBackPressed() }
        rule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun predictiveBackCancelKeepsSheet() {
        var dismissed = false
        rule.setContent { LumaTheme { SheetScreen(onDismiss = { dismissed = true }) } }
        rule.waitForIdle()
        val d = rule.activity.onBackPressedDispatcher
        rule.runOnUiThread {
            d.dispatchOnBackStarted(backEvent(0f))
            d.dispatchOnBackProgressed(backEvent(0.7f))
            d.dispatchOnBackCancelled()
        }
        rule.waitForIdle()
        assertFalse(dismissed)
        rule.onNodeWithText("Organize 3 photos").assertExists()
        // The sheet still owns back after a cancel.
        rule.runOnUiThread { d.onBackPressed() }
        rule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun stepperChevronsHave48dpTargetsWithoutGrowingTheField() {
        var value by mutableIntStateOf(4)
        rule.setContent {
            LumaTheme {
                Box(Modifier.padding(top = 40.dp, start = 16.dp)) {
                    LumaNumberField(
                        value.toString(),
                        {},
                        "Width",
                        onIncrement = { value++ },
                        onDecrement = { value-- },
                        modifier = Modifier.width(180.dp),
                    )
                }
            }
        }
        val up = rule.onNodeWithContentDescription("Increase Width")
        val down = rule.onNodeWithContentDescription("Decrease Width")
        up.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        down.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        // The field keeps its 56dp height (compact visuals, expanded hit area).
        rule.onNodeWithContentDescription("Width").assertHeightIsEqualTo(56.dp)

        // Taps on the overhang (outside the field) still land.
        up.performTouchInput { click(Offset(centerX, 2f)) }
        rule.waitForIdle()
        assertEquals(5, value)
        down.performTouchInput { click(Offset(centerX, height - 2f)) }
        down.performTouchInput { click(Offset(centerX, height - 2f)) }
        rule.waitForIdle()
        assertEquals(3, value)

        // TalkBack: custom actions on the field itself.
        val actions =
            rule
                .onNodeWithContentDescription("Width")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsActions.CustomActions)
                .orEmpty()
        assertEquals(listOf("Increase Width", "Decrease Width"), actions.map { it.label })
        rule.runOnUiThread { actions.first().action() }
        rule.waitForIdle()
        assertEquals(4, value)
    }
}
