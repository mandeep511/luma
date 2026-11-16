package app.luma.feature.all

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaSort
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The entry to Locked is a place, not a display preference: it must be the first row and clickable
 * at the sizes that used to push it out of the sheet. The sheet body owns the scroll; the title and
 * handle stay fixed. Real-device feel is still pending (no device in this pass).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class ViewOptionsSheetTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(
        height: Dp = 420.dp,
        fontScale: Float = 1f,
        lockedCount: Int = 1,
        debugTools: (@Composable ColumnScope.() -> Unit)? = null,
        onOpenLocked: () -> Unit = {},
        onOpenRecentlyDeleted: () -> Unit = {},
    ) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = density.density, fontScale = fontScale)
            ) {
                LumaTheme {
                    Box(Modifier.width(360.dp).height(height)) {
                        ViewOptionsSheet(
                            visible = true,
                            columns = 4,
                            sort = MediaSort.Taken,
                            onColumns = {},
                            onSort = {},
                            onDismiss = {},
                            debugTools = debugTools,
                            onOpenLocked = onOpenLocked,
                            lockedCount = MutableStateFlow(lockedCount),
                            onOpenRecentlyDeleted = onOpenRecentlyDeleted,
                            recentlyDeletedCount = MutableStateFlow(0),
                        )
                    }
                }
            }
        }
        // The sheet enters on its spring; settle it before asserting placement.
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    @Test
    fun lockedIsFirstAndClickableAtFontScaleTwo() {
        var opened = 0
        show(height = 420.dp, fontScale = 2f, onOpenLocked = { opened++ })

        rule.onNodeWithText("Locked").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(1, opened) }
    }

    @Test
    fun lockedIsFirstAndClickableOnASmallPhone() {
        var opened = 0
        show(height = 320.dp, fontScale = 1f, onOpenLocked = { opened++ })

        rule.onNodeWithText("Locked").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(1, opened) }
    }

    @Test
    fun lockedIsClickableWithDebugToolsPresent() {
        var opened = 0
        show(
            height = 360.dp,
            debugTools = {
                LumaText("Debug seeding")
                repeat(8) { index -> LumaListRow("Debug row $index", onClick = {}) }
            },
            onOpenLocked = { opened++ },
        )

        // The entry stays above the fold even with a debug block after the settings group.
        rule.onNodeWithText("Locked").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(1, opened) }

        // The general fix, not a one-off: the body scrolls to the last debug row.
        rule.onNodeWithText("Debug row 7").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun placesComeBeforeDisplayControls() {
        show(height = 420.dp, lockedCount = 0)

        val locked = rule.onNodeWithText("Locked").getUnclippedBoundsInRoot()
        val recentlyDeleted = rule.onNodeWithText("Recently deleted").getUnclippedBoundsInRoot()
        val density = rule.onNodeWithText("Density").getUnclippedBoundsInRoot()

        assertTrue("Locked must be the first door: $locked", locked.top < recentlyDeleted.top)
        assertTrue(
            "doors must precede display settings: $locked vs $density",
            locked.top < density.top,
        )
        assertTrue(
            "Recently deleted is a place too: $recentlyDeleted vs $density",
            recentlyDeleted.top < density.top,
        )
    }

    @Test
    fun lockedStaysVisibleAtZeroWithoutInventingACount() {
        show(height = 420.dp, lockedCount = 0)

        rule.onNodeWithText("Locked").assertIsDisplayed()
        rule.onNodeWithText("0 photos").assertDoesNotExist()
    }
}
