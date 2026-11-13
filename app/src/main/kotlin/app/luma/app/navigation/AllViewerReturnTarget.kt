package app.luma.app.navigation

import androidx.compose.ui.geometry.Rect
import app.luma.feature.all.AllFirstGrid
import app.luma.feature.viewer.transition.ViewerReturnTarget

/**
 * The All grid as the viewer's shared-element target (motion.md 8a): the tile rect by media id, one
 * settle-only scroll that keeps that tile laid out, and the hole left while the photo is in flight.
 *
 * Only All supplies one. The flight needs the rect from the grid that is actually under the viewer,
 * and All is the only grid that exposes it today; a viewer opened over Folders or a collection gets
 * `null` and keeps the fade (see `docs/features/viewer.md`).
 *
 * This bridge only forwards. Whether a follow may happen at all - a settled page, never a drag
 * frame, nothing after the close began, nothing for a fade - is decided by the viewer
 * (`ViewerFlight`), and the grid resolves the id off Main. A missing handle (All not composed, or
 * the entry below the viewer is not All) answers null for everything, so the viewer fades instead
 * of flying to a guessed rect.
 */
internal class AllViewerReturnTarget(private val grid: () -> AllFirstGrid?) : ViewerReturnTarget {
    override fun boundsOf(mediaId: Long): Rect? = grid()?.boundsOf(mediaId)

    override fun isAtRest(mediaId: Long): Boolean = grid()?.isAtRest(mediaId) == true

    override fun ensureVisible(mediaId: Long) {
        grid()?.ensureVisible(mediaId)
    }

    override fun setHidden(mediaId: Long?) {
        grid()?.setHidden(mediaId)
    }
}
