package app.luma.app.navigation

import androidx.navigation3.runtime.NavKey
import app.luma.feature.all.AllRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScope
import app.luma.feature.search.ExploreRoute
import app.luma.feature.viewer.ViewerRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The navigation model under the root layer, exercised as plain lists: which root the layer shows
 * after every switch, whether back lands where the user came from, and which Folders entry draws
 * itself. These are the decisions the layer makes; the rendering is covered by RootScreensTest and
 * the device smoke test still owns insets, focus and the actual pixels.
 */
class RootLayerNavigationTest {
    private val folders = FoldersRoute(FoldersScope.Folders)
    private val collections = FoldersRoute(FoldersScope.Collections)

    private fun stack(vararg keys: NavKey) = keys.toMutableList()

    @Test
    fun switchingRootsKeepsThePhysicalRootsAndBackWalksThemBack() {
        val backStack = stack(AllRoute)

        backStack.selectRoot(1, FoldersScope.Folders)
        assertEquals(listOf<NavKey>(AllRoute, folders), backStack)
        assertEquals(1, activeRootOf(backStack))

        backStack.selectRoot(2, FoldersScope.Folders)
        assertEquals(listOf<NavKey>(AllRoute, folders, ExploreRoute), backStack)
        assertEquals(2, activeRootOf(backStack))

        // Back pops one root and the layer follows it.
        backStack.removeAt(backStack.lastIndex)
        assertEquals(1, activeRootOf(backStack))

        backStack.selectRoot(0, FoldersScope.Folders)
        assertEquals(listOf<NavKey>(AllRoute), backStack)
        assertEquals(0, activeRootOf(backStack))
    }

    @Test
    fun selectingARootAlreadyInTheStackTrimsInsteadOfStackingIt() {
        val backStack = stack(AllRoute, folders, ExploreRoute)
        backStack.selectRoot(1, FoldersScope.Folders)
        assertEquals(listOf<NavKey>(AllRoute, folders), backStack)
        assertEquals(1, activeRootOf(backStack))
    }

    @Test
    fun reselectingTheActiveRootIsNotAStackChange() {
        var reselected = -1
        val backStack = stack(AllRoute, folders)
        backStack.selectRoot(1, FoldersScope.Folders) { reselected = it }
        assertEquals(1, reselected)
        assertEquals(listOf<NavKey>(AllRoute, folders), backStack)
    }

    @Test
    fun aChildLeavesItsRootVisibleUnderneath() {
        val backStack = stack(AllRoute, folders)
        backStack.add(ViewerRoute(7L))
        assertEquals(1, activeRootOf(backStack))
        backStack.removeAt(backStack.lastIndex)
        assertEquals(1, activeRootOf(backStack))
    }

    @Test
    fun collectionsOpensAboveThePhysicalRootAndTheLayerKeepsTheRoot() {
        val backStack = stack(AllRoute, folders)
        assertTrue(backStack.openCollectionsScope())

        assertEquals(listOf<NavKey>(AllRoute, folders, collections), backStack)
        assertEquals("the layer stays on the physical Folders tab", 1, activeRootOf(backStack))
        assertNotNull("the layer still owns the physical root", layerFoldersRoute(backStack))
        assertTrue("the Collections entry draws itself", collections.drawnByEntry())
    }

    @Test
    fun collectionsOpenedFromElsewhereDoesNotBorrowTheLayer() {
        // Explore opens Collections with no physical Folders entry in the stack.
        val backStack = stack(AllRoute, collections)
        assertEquals(1, activeRootOf(backStack))
        assertNull(layerFoldersRoute(backStack))
        assertTrue(collections.drawnByEntry())
    }
}
