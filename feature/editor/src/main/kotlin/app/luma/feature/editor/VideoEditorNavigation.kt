package app.luma.feature.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.MediaId
import app.luma.feature.editor.video.ui.VideoEditorRoot
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.serialization.Serializable

/** Navigation 3 key for the video trim editor. */
@Serializable data class VideoEditorRoute(val mediaId: Long) : NavKey

/**
 * Video trim editor: in/out points, mute, measured export copy. There is no original-preserving
 * recipe for video yet, so the primary action is Export copy; Cancel discards the unsaved trim and
 * leaves the source untouched. `:app` owns the back stack.
 */
@Composable
fun VideoEditorScreen(
    mediaId: MediaId,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: VideoEditorViewModel = metroViewModel(),
) {
    VideoEditorRoot(mediaId = mediaId, viewModel = viewModel, onExit = onDone, modifier = modifier)
}
