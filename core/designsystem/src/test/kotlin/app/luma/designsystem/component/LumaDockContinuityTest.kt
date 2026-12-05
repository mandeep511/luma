package app.luma.designsystem.component

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-port-mdpi")
class LumaDockContinuityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun eachNamedTabOwnsItsActionAndSelectionInTheUnmergedTree() {
        assertNamedTabOwnership(LumaDockOrientation.Horizontal, fontScale = 1f)
    }

    @Test
    fun iconOnlyRailKeepsItsNameActionAndSelectionTogether() {
        assertNamedTabOwnership(LumaDockOrientation.Vertical, fontScale = 2f)
    }

    private fun assertNamedTabOwnership(orientation: LumaDockOrientation, fontScale: Float) {
        var selected by mutableIntStateOf(0)
        val taps = mutableListOf<Int>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                LumaTheme(reducedMotion = true) {
                    LumaRootDock(selected, { taps += it; selected = it }, {}, orientation = orientation)
                }
            }
        }
        val all = rule.onNodeWithContentDescription("All", useUnmergedTree = true)
        val folders = rule.onNodeWithContentDescription("Folders", useUnmergedTree = true)
        val explore = rule.onNodeWithContentDescription("Explore", useUnmergedTree = true)
        all.assertHasClickAction().assertIsSelected()
        folders.assertHasClickAction().assertIsNotSelected()
        explore.assertHasClickAction().assertIsNotSelected()
        folders.performClick()
        folders.assertIsSelected()
        all.assertIsNotSelected()
        // Reselect remains a real semantic action even if Android reports a selected tab's
        // native clickable flag as false (framework tab convention).
        folders.performClick()
        assertEquals(listOf(1, 1), taps)
    }

    @Test
    fun switchingDestinationsNeverMovesTheirTapBounds() {
        var selected by mutableIntStateOf(0)
        rule.setContent {
            LumaTheme {
                Box(Modifier.width(360.dp)) {
                    LumaRootDock(selected, { selected = it }, {})
                }
            }
        }
        val names = listOf("All", "Folders", "Explore", "Search")
        val before = names.map {
            rule.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot
        }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { selected = 1 }
        repeat(8) {
            rule.mainClock.advanceTimeBy(32)
            names.forEachIndexed { index, name ->
                assertEquals(
                    "$name target moved during the switch",
                    before[index],
                    rule.onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot,
                )
            }
        }
        names.forEach {
            rule
                .onNodeWithContentDescription(it)
                .assertHeightIsAtLeast(56.dp)
                .assertWidthIsAtLeast(56.dp)
        }
        rule.mainClock.autoAdvance = true
    }

    @Test
    fun largeTextKeepsEveryDestinationReachableInsideACompactWindow() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 2f)) {
                LumaTheme {
                    Box(Modifier.width(320.dp)) {
                        LumaRootDock(1, {}, {})
                    }
                }
            }
        }
        listOf("All", "Folders", "Explore", "Search").forEach {
            val node = rule.onNodeWithContentDescription(it)
            node.assertHeightIsAtLeast(56.dp).assertWidthIsAtLeast(56.dp)
            val bounds = node.fetchSemanticsNode().boundsInRoot
            assertTrue("$it must fit inside the window", bounds.left >= 0f && bounds.right <= 320f)
        }
    }
}
