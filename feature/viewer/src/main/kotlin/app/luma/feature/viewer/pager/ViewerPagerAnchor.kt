package app.luma.feature.viewer.pager

import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem

/**
 * Where the pager must be, derived from the media id the viewer is showing — never from a page
 * number remembered when the pager was created.
 *
 * The window is not static: it starts as one item and grows when newer/older blocks arrive
 * ([ViewerWindow.prepend] / [append]) and shrinks when it is trimmed around the current photo.
 * Every one of those edits moves the anchor's *index* without moving the pager, so a page number is
 * not an identity. Two rules keep the two in step (see [ViewerContent]):
 *
 * 1. After a window change, scroll to [pageFor] before any page can be adopted.
 * 2. Only a page the user actually settled on may move the anchor ([mayAdopt]).
 *
 * Pure so the prepend-while-open and swipe-then-share regressions are unit tested without Compose.
 */
internal object ViewerPagerAnchor {
    /** The page showing [currentId] in [window], or null when it is already there. */
    fun pageFor(window: ViewerWindow, currentId: MediaId, currentPage: Int): Int? {
        val index = window.indexOf(currentId)
        if (index < 0 || index == currentPage) return null
        return index
    }

    /**
     * The item that takes the place of an anchor that left the collection: whatever now sits at the
     * page the pager is on, clamped into the window (the older neighbour usually, because removing
     * an item shifts the rest down).
     */
    fun replacement(window: ViewerWindow, page: Int): MediaItem? {
        if (window.size == 0) return null
        return window.items[page.coerceIn(0, window.size - 1)]
    }

    /**
     * Whether a settled page may become the anchor.
     *
     * - [reanchoring]: our own `scrollToPage` is in flight, so the page is not a user decision.
     * - [settledPage] == [anchoredPage]: nothing moved.
     * - [firstObservation]: the collector's initial value describes the page the viewer opened on,
     *   not a swipe. Adopting it was the "a different photo opens" race: a prepend can land between
     *   the first composition and the collector's first emission, leaving page 0 on a neighbour.
     */
    fun mayAdopt(
        settledPage: Int,
        anchoredPage: Int,
        reanchoring: Boolean,
        firstObservation: Boolean,
    ): Boolean = !reanchoring && !firstObservation && settledPage != anchoredPage

    /**
     * Whether the grid may be touched at all right now. A drag owns the page until it settles, so
     * no grid work (follow, hide, scroll) may happen while the finger is down: the settle that ends
     * the swipe is the only report that counts.
     */
    fun mayFollow(scrolling: Boolean): Boolean = !scrolling
}
