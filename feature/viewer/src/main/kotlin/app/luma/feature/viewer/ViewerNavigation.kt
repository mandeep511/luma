package app.luma.feature.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.MediaId
import kotlinx.serialization.Serializable

/** Navigation 3 key for this feature. Ids are raw longs so the key stays trivially serializable. */
@Serializable data class ViewerRoute(val mediaId: Long) : NavKey

/**
 * Full-screen viewer: opens from the cached thumb, refines progressively.
 *
 * Placeholder entry point. Navigation out of the feature is a callback; `:app` owns the back stack.
 */
@Composable
fun ViewerScreen(
    mediaId: MediaId,
    onEdit: (MediaId) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { BasicText("Viewer") }
}
