package app.luma.app.navigation

import androidx.navigation3.runtime.NavKey
import app.luma.feature.all.AllRoute
import app.luma.feature.folders.FolderDetailRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScope
import app.luma.feature.search.ExploreRoute
import app.luma.feature.viewer.ViewerRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Root continuity over the real back stack shape: All stays at the bottom, a root that is already
 * in the stack is reused (never rebuilt), and Explore's Collections card opens the Collections
 * scope as its own entry so Back returns to the caller.
 */
class RootNavigationTest {
    private fun stack(vararg keys: NavKey): MutableList<NavKey> =
        mutableListOf(*keys)

    @Test
    fun theDockFoldersTabStillMeansThePhysicalFolderGrid() {
        assertEquals(FoldersScope.Folders, FoldersRoute().initialScope)
        assertEquals(FoldersScope.Folders, FoldersRoute(FoldersScope.Folders).initialScope)
        assertEquals(0, FoldersScope.Folders.tabIndex)
        assertEquals(1, FoldersScope.Collections.tabIndex)
        assertEquals(FoldersScope.Collections, FoldersScope.ofTab(1))
        assertEquals(FoldersScope.Folders, FoldersScope.ofTab(0))
        assertEquals(FoldersScope.Folders, FoldersScope.ofTab(7))
    }

    @Test
    fun repeatedRootTapsKeepASingleFoldersEntry() {
        val stack = stack(AllRoute)
        stack.selectRoot(1, FoldersScope.Folders)
        stack.selectRoot(1, FoldersScope.Folders)
        stack.selectRoot(1, FoldersScope.Collections)
        // The live entry owns its tab, so the stale remembered scope adds no second entry.
        assertEquals(listOf<NavKey>(AllRoute, FoldersRoute(FoldersScope.Folders)), stack)
    }

    @Test
    fun switchingRootsReusesTheEntryThatIsAlreadyInTheStack() {
        val stack = stack(AllRoute)
        stack.selectRoot(1, FoldersScope.Collections)
        stack.selectRoot(2, FoldersScope.Collections)
        assertEquals(
            listOf<NavKey>(AllRoute, FoldersRoute(FoldersScope.Collections), ExploreRoute),
            stack,
        )

        // Returning to Folders drops Explore but restores the same Folders entry, Collections
        // scope included (a stale remembered tab must not rewrite it).
        stack.selectRoot(1, FoldersScope.Folders)
        assertEquals(listOf<NavKey>(AllRoute, FoldersRoute(FoldersScope.Collections)), stack)
    }

    @Test
    fun allStaysAtTheBottomOfTheStack() {
        val stack = stack(AllRoute)
        stack.selectRoot(1, FoldersScope.Folders)
        stack.selectRoot(2, FoldersScope.Folders)
        stack.add(ViewerRoute(4))
        stack.selectRoot(0, FoldersScope.Folders)
        assertEquals(listOf<NavKey>(AllRoute), stack)
    }

    @Test
    fun childScreensKeepTheRootEntryBeneathThem() {
        val stack = stack(AllRoute)
        stack.selectRoot(1, FoldersScope.Collections)
        val root = stack.last()
        stack.add(FolderDetailRoute(9))

        stack.removeAt(stack.lastIndex) // Back
        assertSame(root, stack.last())
        assertEquals(FoldersScope.Collections, (stack.last() as FoldersRoute).initialScope)
    }

    @Test
    fun exploreCollectionsOpensTheCollectionsScopeAboveTheCaller() {
        val stack = stack(AllRoute, FoldersRoute(), ExploreRoute)
        assertTrue(stack.openCollectionsScope())
        assertEquals(
            listOf<NavKey>(
                AllRoute,
                FoldersRoute(FoldersScope.Folders),
                ExploreRoute,
                FoldersRoute(FoldersScope.Collections),
            ),
            stack,
        )

        // Rendering the same card twice must not stack a second scope entry; Back returns exactly
        // to Explore and the physical Folders entry underneath is untouched.
        assertFalse(stack.openCollectionsScope())
        assertEquals(4, stack.size)
        stack.removeAt(stack.lastIndex)
        assertEquals(
            listOf<NavKey>(AllRoute, FoldersRoute(FoldersScope.Folders), ExploreRoute),
            stack,
        )
    }

    @Test
    fun exploreCollectionsIsItsOwnRootWhenNoFoldersEntryExists() {
        val stack = stack(AllRoute, ExploreRoute)
        stack.openCollectionsScope()
        assertEquals(
            listOf<NavKey>(AllRoute, ExploreRoute, FoldersRoute(FoldersScope.Collections)),
            stack,
        )
        stack.removeAt(stack.lastIndex)
        assertEquals(listOf<NavKey>(AllRoute, ExploreRoute), stack)
    }

    @Test
    fun settingsOpenedFromACollectionsScopeReturnsToThatEntry() {
        val stack = stack(AllRoute, ExploreRoute, FoldersRoute(FoldersScope.Collections))
        val caller = stack.last()
        stack.openRootSettings(caller, "Folders")
        assertEquals(caller, stack[stack.lastIndex - 1])
        stack.removeAt(stack.lastIndex)
        assertSame(caller, stack.last())
        assertEquals(FoldersScope.Collections, (stack.last() as FoldersRoute).initialScope)
    }
}
