package app.luma.app.navigation

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.Scene
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayTransitionTest {
    @Test
    fun viewerOwnsItsFlightInBothDirections() {
        val all = Page("all")
        val viewer = Overlay("viewer", listOf("all"))
        assertTrue(ownsOverlayTransition(all, viewer))
        assertTrue(ownsOverlayTransition(viewer, all))
    }

    @Test
    fun settingsAboveTheViewerKeepsOrdinaryPageMotionInBothDirections() {
        val viewer = Overlay("viewer", listOf("all"))
        val settings = Page("settings", listOf("all", "viewer"))
        assertFalse(ownsOverlayTransition(viewer, settings))
        assertFalse(ownsOverlayTransition(settings, viewer))
    }

    @Test
    fun aNewOverlayOwnsItsMotionAboveAnotherOverlay() {
        assertTrue(
            ownsOverlayTransition(
                Overlay("viewer", listOf("all")),
                Overlay("picker", listOf("all", "viewer")),
            )
        )
    }

    private open class Page(route: String, previous: List<String> = emptyList()) : Scene<String> {
        override val key: Any = route
        override val entries = listOf(NavEntry(route) {})
        override val previousEntries = previous.map { NavEntry(it) {} }
        override val content: @Composable () -> Unit = {}
    }

    private class Overlay(route: String, previous: List<String>) :
        Page(route, previous), OverlayScene<String> {
        override val overlaidEntries = previousEntries
    }
}
