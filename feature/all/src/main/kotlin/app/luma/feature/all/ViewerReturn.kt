package app.luma.feature.all

/**
 * One continuity request from the viewer: the photo it was opened at and the photo the user last
 * settled on. `:app` builds it when the viewer starts closing, from the settled id the viewer
 * reported through `ViewerScreen(onCurrentChanged = ...)`.
 *
 * Raw longs keep it trivially saveable and free of `:core:model` imports at the call site.
 */
data class ViewerReturnRequest(val openedId: Long, val settledId: Long)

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
