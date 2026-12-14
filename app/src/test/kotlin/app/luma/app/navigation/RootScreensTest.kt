package app.luma.app.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.luma.feature.all.AllRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScope
import app.luma.feature.search.ExploreRoute
import app.luma.feature.viewer.ViewerRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The keep-alive contract for the three roots: every root is composed once for the session, a
 * hidden root is still measured at the visible size, and a hidden root is invisible to the user,
 * the pointer and accessibility.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, sdk = [35])
class RootScreensTest {
    @get:Rule val rule = createComposeRule()

    private class Probe {
        val created = ArrayList<Int>()
        val measuredWidth = HashMap<Int, Int>()
    }

    private fun content(probe: Probe): @Composable (Int) -> Unit = { index ->
        // Return the index rather than Unit: RememberReturnType treats a Unit-returning remember
        // as a mistake even when the side effect is intentional in a test probe.
        remember {
            probe.created += index
            index
        }
        Box(
            Modifier.fillMaxSize()
                .testTag("root$index")
                .layout { measurable, constraints ->
                    probe.measuredWidth[index] = constraints.maxWidth
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .background(Color.Red)
        ) {
            BasicText("root$index")
        }
    }

    @Test
    fun everyRootIsComposedOnceAndStaysComposedAcrossSwitches() {
        val probe = Probe()
        var active by mutableIntStateOf(0)
        rule.setContent { RootScreens(activeIndex = active, content = content(probe)) }
        rule.waitForIdle()
        assertEquals("launch composes only the root on screen", listOf(0), probe.created)

        rule.runOnIdle { active = 1 }
        rule.waitForIdle()
        assertEquals("a first visit composes its root once", listOf(0, 1), probe.created)
        rule.runOnIdle { active = 2 }
        rule.waitForIdle()

        assertEquals("a switch must never recreate a root", listOf(0, 1, 2), probe.created)
    }

    @Test
    fun aHiddenRootIsStillMeasuredAtTheVisibleSize() {
        val probe = Probe()
        var active by mutableIntStateOf(1)
        rule.setContent { RootScreens(activeIndex = active, content = content(probe)) }
        rule.waitForIdle()
        val full = probe.measuredWidth[1]
        assertTrue("the active root must be measured with a real width", (full ?: 0) > 0)
        rule.runOnIdle { active = 0 }
        rule.waitForIdle()
        assertEquals("a visited, hidden root keeps its measured layout", full, probe.measuredWidth[0])
        assertTrue("a root never visited is not composed at all", probe.measuredWidth[2] == null)
    }

    @Test
    fun onlyTheActiveRootIsVisibleAndReachable() {
        var active by mutableIntStateOf(0)
        rule.setContent { RootScreens(activeIndex = active, content = content(Probe())) }
        rule.waitForIdle()

        rule.onNodeWithText("root0").assertIsDisplayed()
        rule.onAllNodesWithText("root1").assertCountEquals(0)
        rule.onAllNodesWithText("root2").assertCountEquals(0)

        rule.runOnIdle { active = 1 }
        rule.waitForIdle()
        rule.onNodeWithText("root1").assertIsDisplayed()
        rule.onAllNodesWithText("root0").assertCountEquals(0)
    }

    @Test
    fun theActiveRootFillsItsSlot() {
        rule.setContent {
            Box(Modifier.size(240.dp, 480.dp)) {
                RootScreens(activeIndex = 2, content = content(Probe()))
            }
        }
        rule.waitForIdle()
        val node = rule.onNodeWithText("root2").fetchSemanticsNode()
        assertTrue("the active root must occupy its slot", node.size.width > 0 && node.size.height > 0)
    }
// --- which root the layer shows, and which Folders entry draws itself ---------------------

    @Test
    fun theLayerKeepsTheRootThatSitsUnderAChild() {
        assertEquals(
            1,
            activeRootOf(listOf(AllRoute, FoldersRoute(FoldersScope.Folders), ViewerRoute(7L))),
        )
        assertEquals(2, activeRootOf(listOf(AllRoute, ExploreRoute, ViewerRoute(7L))))
    }

    @Test
    fun aStackWithoutARootFallsBackToAll() {
        assertEquals(0, activeRootOf(emptyList()))
        assertEquals(0, activeRootOf(listOf(ViewerRoute(7L))))
    }

    @Test
    fun aCollectionsEntryDoesNotTakeTheLayerFromThePhysicalRoot() {
        val physical = FoldersRoute(FoldersScope.Folders)
        val collections = FoldersRoute(FoldersScope.Collections)

        // Opened above the physical root: the layer still owns the physical page.
        assertNotNull(layerFoldersRoute(listOf(AllRoute, physical, collections)))
        // Collections opened from Explore: no physical root exists, so the entry draws itself.
        assertNull(layerFoldersRoute(listOf(AllRoute, collections)))

        assertFalse(physical.drawnByEntry())
        assertTrue(collections.drawnByEntry())
    }
}