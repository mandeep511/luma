package app.luma.feature.viewer.transition

import androidx.compose.ui.geometry.Rect

/**
 * The grid work one viewer asks for, decided from facts only (pure, so it is unit tested).
 *
 * - A tile is hidden only when its rect is known. Without a rect the viewer fades in place, and a
 *   hidden tile would leave a hole in the grid where the photo should be.
 * - The grid follows a settled page at most once. The pager reports pages it adopted, never drag
 *   frames, so a swipe costs one scroll at its end and nothing while the finger moves.
 * - Nothing is followed after the close began: the close has already positioned the grid, and a
 *   late follow would move it out from under the landing.
 * - Reduced motion has no flight, only a fade, so it hides nothing either.
 * - Selection context is not a special case: it is the same photo and the same tile, and Back must
 *   land on that tile still selecting.
 */
internal class ViewerFlight(private val reducedMotion: Boolean = false) {
    private var closing = false
    private var followed = NO_ID

    /** The viewer opened on [mediaId] with [tileBounds]: the tile to hide, or null to show it. */
    fun onOpen(mediaId: Long, tileBounds: Rect?): Long? {
        closing = false
        followed = NO_ID
        return hidden(mediaId, tileBounds)
    }

    /** A settled page: the id the grid should bring into view, or null when it must not move. */
    fun onSettle(mediaId: Long): Long? {
        if (closing || mediaId == followed) return null
        followed = mediaId
        return mediaId
    }

    /** The close is starting: the tile to hide for the flight, or null for the fade. */
    fun onClose(mediaId: Long, tileBounds: Rect?): Long? {
        closing = true
        return hidden(mediaId, tileBounds)
    }

    private fun hidden(mediaId: Long, tileBounds: Rect?): Long? =
        if (reducedMotion || tileBounds == null) null else mediaId

    private companion object {
        /** Media ids are row ids, so a negative sentinel can never be one. */
        const val NO_ID = Long.MIN_VALUE
    }
}

/**
 * The rect an opening flight grows from, from the tile's current rect and the rect captured at the
 * tap.
 *
 * The live rect wins. The grid's idle event fires on the same release as the tap, so a staged
 * insert can publish - and move the tapped tile - between the capture and the first frame of the
 * flight; growing from the capture then shows the photo leaving a place the tile has already left,
 * which reads as the photo jumping out of the grid before the zoom starts. A tile that is no longer
 * in the laid-out window has no live rect, and the capture is still the best answer.
 */
internal fun openingOrigin(live: Rect?, captured: Rect?): Rect? = live ?: captured