package app.luma.feature.all

/**
 * One continuity request from the viewer: the photo it was opened at and the photo the user last
 * settled on. `:app` builds it when the viewer starts closing, from the settled id the viewer
 * reported through `ViewerScreen(onCurrentChanged = ...)`.
 *
 * Raw longs keep it trivially saveable and free of `:core:model` imports at the call site.
 */
data class ViewerReturnRequest(
    val openedId: Long,
    val settledId: Long,
    /**
     * False when the All grid is supplying the close flight: the settle-only follow has already
     * positioned the tile (with the reveal margin), and scrolling again at close would invalidate
     * the rect the flight is aiming at. The request still reaches All so a late follow is cancelled.
     */
    val moveGrid: Boolean = true,
)

/**
 * The media ordinal the closing viewer asks the grid to reveal, or null when the grid must stay
 * exactly where it is.
 *
 * - Nothing settled (`settledId == null`): the viewer never left its opening photo, and the grid is
 *   already at it.
 * - The settled photo is the one the viewer opened at: same answer, so a swipe away and back costs
 *   no scroll.
 * - The id is gone (`ordinal == null`, e.g. trashed or deleted elsewhere): leave the grid alone.
 *   Never fall back to index 0 - the grid's position is still meaningful and the user did not ask
 *   to be sent to the top.
 *
 * The ordinal itself is resolved through [app.luma.core.model.TimelineLayout] by the caller (one
 * indexed read for the row plus a rank within its day), never by scanning the catalog.
 */
internal fun viewerReturnOrdinal(openedId: Long, settledId: Long?, ordinal: Int?): Int? =
    when {
        settledId == null -> null
        settledId == openedId -> null
        ordinal == null -> null
        else -> ordinal
    }

/**
 * The scroll offset handed to `requestScrollToItem` when the viewer reveals a settled photo.
 *
 * A positive offset would push the row above the viewport's top edge; the viewer wants the opposite:
 * the row must come to rest *below* the status bar with a reveal margin, so [statusBarPx] and
 * [revealMarginPx] are returned as a negative offset. The list clamps at its own start, which is the
 * correct result for a photo in the first rows (the title block stays above it).
 */
internal fun viewerReturnScrollOffset(statusBarPx: Int, revealMarginPx: Int): Int =
    -(statusBarPx.coerceAtLeast(0) + revealMarginPx.coerceAtLeast(0))
