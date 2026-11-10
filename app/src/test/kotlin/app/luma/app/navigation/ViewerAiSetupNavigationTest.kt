package app.luma.app.navigation

import androidx.navigation3.runtime.NavKey
import app.luma.core.model.ViewerOrigin
import app.luma.feature.all.AllRoute
import app.luma.feature.settings.SettingsRoute
import app.luma.feature.viewer.ViewerRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ViewerAiSetupNavigationTest {
    @Test
    fun setupIsPushedOverTheExactViewerAndBackKeepsIt() {
        val viewer = ViewerRoute(42, origin = ViewerOrigin.Folder(7L))
        val stack = mutableListOf<NavKey>(AllRoute, viewer)

        stack.openViewerAiSetup()

        assertEquals(
            SettingsRoute(highlightKey = "ai.understand_enabled", from = "Viewer"),
            stack.last(),
        )
        assertSame(viewer, stack[stack.lastIndex - 1])

        stack.removeAt(stack.lastIndex)
        assertEquals(listOf<NavKey>(AllRoute, viewer), stack)
        assertSame(viewer, stack.last())
    }

    @Test
    fun inactiveViewerCannotInterruptAnotherTask() {
        val stack = mutableListOf<NavKey>(AllRoute, ViewerRoute(42), SettingsRoute())
        val original = stack.toList()

        stack.openViewerAiSetup()

        assertEquals(original, stack)
    }
}
