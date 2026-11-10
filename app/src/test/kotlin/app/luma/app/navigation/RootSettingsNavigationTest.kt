package app.luma.app.navigation

import androidx.navigation3.runtime.NavKey
import app.luma.feature.all.AllRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.search.ExploreRoute
import app.luma.feature.settings.SettingsRoute
import app.luma.feature.viewer.ViewerRoute
import org.junit.Assert.*
import org.junit.Test

class RootSettingsNavigationTest {
    @Test
    fun eachRootRetainsItsExistingEntryAndBackReturnsToThatCaller() {
        for ((caller, label) in
            listOf(AllRoute to "All", FoldersRoute() to "Folders", ExploreRoute to "Explore")) {
            val stack = mutableListOf<NavKey>(AllRoute)
            if (caller != AllRoute) stack.add(caller)
            val original = stack.toList()
            stack.openRootSettings(caller, label)
            assertEquals(original + SettingsRoute(from = label), stack)
            stack.openRootSettings(caller, label)
            assertEquals(original.size + 1, stack.size)
            stack.removeAt(stack.lastIndex)
            assertEquals(original, stack)
            assertSame(caller, stack.last())
        }
    }

    @Test
    fun viewOptionsDeepLinkKeepsItsAppearanceAnchorAndCaller() {
        val stack = mutableListOf<NavKey>(AllRoute)
        stack.openRootSettings(AllRoute, "All", "appearance.grid_columns")
        assertEquals(
            SettingsRoute(highlightKey = "appearance.grid_columns", from = "All"),
            stack.last(),
        )
        stack.removeAt(stack.lastIndex)
        assertSame(AllRoute, stack.single())
    }

    @Test
    fun callbackFromAnInactiveRootCannotInterruptAnotherTask() {
        val viewer = ViewerRoute(1)
        val stack = mutableListOf<NavKey>(AllRoute, FoldersRoute(), viewer)
        val original = stack.toList()
        stack.openRootSettings(AllRoute, "All")
        stack.openRootSettings(FoldersRoute(), "Folders")
        assertEquals(original, stack)
    }
}
