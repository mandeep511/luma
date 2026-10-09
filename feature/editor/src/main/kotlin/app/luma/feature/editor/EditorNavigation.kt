package app.luma.feature.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.MediaId
import app.luma.feature.editor.ui.EditorRoot
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.serialization.Serializable

/** Navigation 3 key for this feature. Ids are raw longs so the key stays trivially serializable. */
@Serializable data class EditorRoute(val mediaId: Long) : NavKey

/**
 * Non-destructive editor (Frame / Adjust / Markup). Done saves an original-preserving recipe;
 * Export copy writes a separate image. Navigation out of the feature is a callback; `:app` owns the
 * back stack. [onDone] is called after Done saved, or after Cancel (discarding the draft).
 */
@Composable
fun EditorScreen(
    mediaId: MediaId,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EditorViewModel = metroViewModel(),
) {
    EditorRoot(mediaId = mediaId, viewModel = viewModel, onExit = onDone, modifier = modifier)
}
