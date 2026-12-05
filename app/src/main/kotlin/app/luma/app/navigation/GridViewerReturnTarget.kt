package app.luma.app.navigation

import androidx.compose.ui.geometry.Rect
import app.luma.designsystem.photo.PhotoGridTarget
import app.luma.feature.viewer.transition.ViewerReturnTarget

/**
 * The viewer's view of any photo grid that supplies a [PhotoGridTarget] (a folder, a collection, a
 * person, a search result). The lambda is read at the moment of the question, so a cached entry
 * that re-registers its grid after a recomposition is always the current one; a missing target
 * answers null for everything, and the viewer fades instead of flying to a guessed rect.
 */
internal class GridViewerReturnTarget(
    private val target: () -> PhotoGridTarget?,
) : ViewerReturnTarget {
    override fun boundsOf(mediaId: Long): Rect? = target()?.boundsOf(mediaId)

    override fun isAtRest(mediaId: Long): Boolean = target()?.isAtRest(mediaId) == true

    override fun ensureVisible(mediaId: Long) {
        target()?.ensureVisible(mediaId)
    }

    override fun setHidden(mediaId: Long?) {
        target()?.setHidden(mediaId)
    }
}
