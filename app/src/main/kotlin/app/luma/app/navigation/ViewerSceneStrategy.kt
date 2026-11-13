package app.luma.app.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope

internal const val VIEWER_OVERLAY = "luma.viewer.overlay"
internal const val MEMORIES_STORY_OVERLAY = "luma.memories.story.overlay"

/** Keeps the originating grid composed beneath the viewer for its return animation. */
internal class ViewerSceneStrategy : SceneStrategy<NavKey> {
    override fun SceneStrategyScope<NavKey>.calculateScene(
        entries: List<NavEntry<NavKey>>
    ): Scene<NavKey>? {
        val entry = entries.lastOrNull() ?: return null
        val overlay =
            entry.metadata[VIEWER_OVERLAY] == true || entry.metadata[MEMORIES_STORY_OVERLAY] == true
        if (!overlay || entries.size < 2) return null
        return ViewerScene(entry.contentKey, entries.dropLast(1), entry)
    }
}

private data class ViewerScene(
    override val key: Any,
    override val previousEntries: List<NavEntry<NavKey>>,
    private val entry: NavEntry<NavKey>,
) : OverlayScene<NavKey> {
    override val overlaidEntries = previousEntries
    override val entries = listOf(entry)
    override val content: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize()) { entry.Content() }
    }
}
