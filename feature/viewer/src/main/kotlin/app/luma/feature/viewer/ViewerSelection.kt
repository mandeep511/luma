package app.luma.feature.viewer

import androidx.compose.runtime.Stable

/**
 * The grid's selection, seen through the viewer's narrow needs.
 *
 * The viewer must not depend on the All feature (features depend only on core), so the host wires
 * its selection state to this interface. Only two questions matter while the viewer is open: is the
 * photo I am looking at selected, and can I flip it. Everything else (count, select-all, share,
 * trash) stays with the grid, which is still in the back stack underneath.
 *
 * Implementations read snapshot state, so a toggle recomposes only the control that asked.
 */
@Stable
interface ViewerSelection {
    fun isSelected(mediaId: Long): Boolean

    /** Flips [mediaId] and returns its new state. Selecting always (re)activates the mode. */
    fun toggle(mediaId: Long): Boolean
}
