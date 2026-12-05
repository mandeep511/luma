package app.luma.app.navigation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.luma.designsystem.component.LumaRootDock
import app.luma.designsystem.component.LumaRootScaffold
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.all.AllRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScope
import app.luma.feature.search.ExploreRoute
import app.luma.feature.settings.SettingsRoute
import app.luma.feature.viewer.ViewerRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Exercises the same movable dock, scene strategy and transition specs used by the app host. */
@RunWith(RobolectricTestRunner::class)
@Config(
    application = android.app.Application::class,
    sdk = [35],
    qualifiers = "w360dp-h800dp-port-mdpi",
)
class RootDockSceneTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val destinations = listOf("All", "Folders", "Explore", "Search")

    @Test
    fun rootScenesMoveOneDockWithoutCloningItsStateOrMovingTapTargets() {
        val stack = mutableStateListOf<NavKey>(AllRoute)
        var identity: Any? = null
        rule.setContent { SceneHost(stack) { identity = it } }
        rule.waitForIdle()
        val initialBounds = dockBounds()
        rule.mainClock.autoAdvance = false

        for (index in listOf(1, 2, 1, 0, 2)) {
            rule.runOnIdle { stack.selectRoot(index, FoldersScope.Folders) }
            repeat(8) {
                rule.mainClock.advanceTimeBy(32)
                assertOneDock()
                assertEquals("tab switches must not slide the dock with the page", initialBounds, dockBounds())
            }
            // After the switch settles there is one dock, and its selected destination is the
            // new tab; a stale second pill is the bug this guards.
            rule.onNodeWithContentDescription(destinations[index]).assertIsSelected()
        }
        rule.mainClock.autoAdvance = true
    }

    @Test
    fun viewerSettingsRoundTripNeverComposesTwoCopiesOfTheDock() {
        val stack = mutableStateListOf<NavKey>(AllRoute)
        var identity: Any? = null
        rule.setContent { SceneHost(stack) { identity = it } }
        rule.waitForIdle()
        val initialBounds = dockBounds()
        rule.mainClock.autoAdvance = false

        rule.runOnIdle { stack.add(ViewerRoute(1)) }
        rule.mainClock.advanceTimeBy(96)
        assertOneDock()
        assertEquals(initialBounds, dockBounds())

        rule.runOnIdle { stack.add(SettingsRoute()) }
        advanceCheckingNoDuplicates()
        destinations.forEach { rule.onAllNodesWithContentDescription(it).assertCountEquals(0) }

        rule.runOnIdle { stack.removeAt(stack.lastIndex) }
        advanceCheckingNoDuplicates()
        assertOneDock()
        assertEquals(initialBounds, dockBounds())
        val restoredIdentity = identity!!

        rule.runOnIdle { stack.removeAt(stack.lastIndex) }
        rule.mainClock.advanceTimeBy(96)
        assertOneDock()
        assertEquals(initialBounds, dockBounds())
        rule.runOnIdle { assertSame(restoredIdentity, identity) }
        rule.mainClock.autoAdvance = true
    }

    private fun advanceCheckingNoDuplicates() {
        repeat(25) {
            rule.mainClock.advanceTimeBy(32)
            destinations.forEach { name ->
                assertTrue("$name was duplicated while exchanging an overlay and child scene",
                    rule.onAllNodesWithContentDescription(name).fetchSemanticsNodes().size <= 1)
            }
        }
    }

    private fun assertOneDock() {
        destinations.forEach { rule.onAllNodesWithContentDescription(it).assertCountEquals(1) }
    }

    private fun dockBounds(): List<Rect> =
        destinations.map { rule.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot }

    @Composable
    private fun SceneHost(stack: MutableList<NavKey>, onDockIdentity: (Any) -> Unit) {
        val currentIdentity by rememberUpdatedState(onDockIdentity)
        val sharedDock = remember {
            movableContentOf<Int> { index ->
                val marker = remember { Any() }
                SideEffect { currentIdentity(marker) }
                LumaRootDock(
                    selectedIndex = index,
                    onSelect = { stack.selectRoot(it, FoldersScope.Folders) },
                    onSearch = {},
                )
            }
        }
        LumaTheme(reducedMotion = false) {
            val transitions = remember { LumaNavTransitions(rtl = false, reduced = false) }
            val activeKeys = stack.toList()
            // The app host gives the floating dock to exactly one root; the outgoing scene yields
            // it in the same composition instead of composing a second copy for a frame. A viewer
            // overlay keeps the root under it as the owner.
            val top = activeKeys.lastOrNull()
            val dockOwnerIndex =
                when {
                    top == AllRoute -> 0
                    top is FoldersRoute -> 1
                    top == ExploreRoute -> 2
                    top is ViewerRoute ->
                        when (activeKeys.getOrNull(activeKeys.lastIndex - 1)) {
                            AllRoute -> 0
                            is FoldersRoute -> 1
                            ExploreRoute -> 2
                            else -> -1
                        }
                    else -> -1
                }
            val decorated = rememberDecoratedNavEntries(
                backStack = rememberRootEntryCache(activeKeys),
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
                entryProvider = entryProvider<NavKey> {
                    entry<AllRoute>(metadata = mapOf(ROOT_PAGE to true)) {
                        LumaRootScaffold(dock = { if (dockOwnerIndex == 0) sharedDock(0) }) {}
                    }
                    entry<FoldersRoute>(metadata = mapOf(ROOT_PAGE to true)) {
                        LumaRootScaffold(dock = { if (dockOwnerIndex == 1) sharedDock(1) }) {}
                    }
                    entry<ExploreRoute>(metadata = mapOf(ROOT_PAGE to true)) {
                        LumaRootScaffold(dock = { if (dockOwnerIndex == 2) sharedDock(2) }) {}
                    }
                    entry<ViewerRoute>(metadata = mapOf(VIEWER_OVERLAY to true)) {
                        Box(Modifier.fillMaxSize().testTag("viewer_overlay"))
                    }
                    entry<SettingsRoute> {
                        Box(Modifier.fillMaxSize().testTag("settings_child"))
                    }
                },
            )
            NavDisplay(
                entries = decorated.takeLast(activeKeys.size),
                onBack = { stack.removeAt(stack.lastIndex) },
                sceneStrategies = listOf(remember { ViewerSceneStrategy() }),
                sizeTransform = null,
                transitionSpec = transitions.forward,
                popTransitionSpec = transitions.back,
                predictivePopTransitionSpec = transitions.predictive,
            )
        }
    }
}
