package app.luma.feature.all

import android.graphics.Bitmap
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * App bridge to the All grid: real laid-out rects and memory-cache pixels only, never a query or a
 * decode. Two consumers:
 *
 * - the first-run overlay's warm-up probe ([bounds], [thumbnail], the counters), which is strictly
 *   read-only;
 * - the viewer's shared-element flight ([boundsOf], [ensureVisible], [setHidden], [isHidden]),
 *   which asks the screen's own settle-only follow to move the grid, and is only ever reached while
 *   All is covered by the viewer.
 */
interface AllFirstGrid {
    /** Warm-up probe: bounds of the first few ordinals, only when actually laid out. */
    fun bounds(position: Int): Rect?

    /**
     * The tile rect of [mediaId] in root (window) px, only when that item is loaded and at least
     * half of its tile is inside the grid viewport. Null is an honest "no tile": the viewer then
     * fades instead of flying to a guessed rect (off-screen, not yet scrolled to, or gone from the
     * layout).
     */
    fun boundsOf(mediaId: Long): Rect?

    /**
     * True when [mediaId]'s tile is already at the return's reveal line (its top one grid gutter
     * below the status bar). A close with a tile in that position flies; otherwise it fades and
     * [ensureVisible] positions the grid first.
     */
    fun isAtRest(mediaId: Long): Boolean

    /**
     * Brings [mediaId]'s tile into the laid-out window. One resolve off Main plus one
     * `requestScrollToItem`, the same machinery as pinch and the close return. Called once per
     * settled viewer page, never per drag frame.
     */
    fun ensureVisible(mediaId: Long)

    /**
     * The tile draws as a hole while its photo is in flight (motion.md 8a); null shows every tile.
     * A hole only exists when the viewer has a rect to fly to, so a fade never leaves one behind.
     */
    fun setHidden(mediaId: Long?)

    /** Read in draw: whether [mediaId]'s tile is the hole. */
    fun isHidden(mediaId: Long): Boolean

    fun thumbnail(position: Int): Bitmap?

    val ready: StateFlow<Int>
    val scrolling: Boolean
    val allowsInvitation: Boolean
        get() = true
    val visiblePhotos: Int
    val lastTouchAtMs: Long?
    val viewportCompletedAtMs: Long?
}

@Stable
internal class AllFirstGridState(
    private val grid: LazyGridState,
    private val window: TimelineWindow,
    private val pipeline: ThumbnailPipeline,
    /** The screen's settle-only follow: resolve the id off Main, then scroll once. */
    private val follow: (Long) -> Unit = {},
) : AllFirstGrid {
    var rootOffset = Offset.Zero
    var cellPx = 1
    /**
     * The grid's own content padding (outer inset + safe start, and any top inset) in px.
     * `LazyGridItemInfo.offset` is measured from the content start, excluding that padding, so a
     * tile's real rect is `rootOffset + contentStart + info.offset`. Missing this was the opening
     * photo's sideways pre-shift (the flight started 8dp left of the tile it was meant to cover).
     */
    var contentStart = Offset.Zero
    /** Screen y the settled row must rest at (status bar + one gutter). Set by the screen. */
    var revealTopPx = 0f
    var touchTime: Long? = null
    private val readyState = MutableStateFlow(0)
    override val ready: StateFlow<Int> = readyState
    val invitationAllowed = mutableStateOf(false)
    override val allowsInvitation: Boolean
        get() = invitationAllowed.value
    override val scrolling: Boolean
        get() = grid.isScrollInProgress

    override val lastTouchAtMs: Long?
        get() = touchTime

    override var viewportCompletedAtMs: Long? = null
        private set

    override val visiblePhotos: Int
        get() =
            grid.layoutInfo.visibleItemsInfo.count {
                it.index > 0 &&
                    it.index - 1 < window.layout.itemCount &&
                    !window.layout.isHeader(it.index - 1)
            }

    /** Snapshot state read only in the tile's draw, so a hole costs no recomposition. */
    private val hidden = mutableStateOf<Long?>(null)

    /**
     * The hole by media id, exposed as state so the grid can also read it in composition and
     * recompose the affected cell when it opens or clears. Each cell derives its own hidden flag,
     * so unrelated visible photos do not recompose. The tile node deliberately disables automatic
     * draw invalidation for performance, so a draw-only read alone could leave a cleared tile blank
     * until an unrelated redraw (the reported "tile stays blank after dismiss").
     */
    val hiddenMediaId: State<Long?> = hidden

    override fun bounds(position: Int): Rect? {
        if (position !in 0 until minOf(8, window.layout.mediaCount)) return null
        val index = window.layout.itemIndexOfOrdinal(position) + 1
        val info = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
        val left = rootOffset.x + contentStart.x + info.offset.x
        val top = rootOffset.y + contentStart.y + info.offset.y
        return Rect(left, top, left + info.size.width, top + info.size.height)
    }

    override fun boundsOf(mediaId: Long): Rect? {
        val layout = window.layout
        if (layout.mediaCount == 0) return null
        val viewport = grid.layoutInfo.viewportSize
        // Only the composed window is inspected (a screenful at most), and only cache hits are
        // read: no block load and no catalog query on the tap or close path.
        for (info in grid.layoutInfo.visibleItemsInfo) {
            val index = info.index - 1
            if (index < 0 || index >= layout.itemCount) continue
            val ordinal = layout.mediaOrdinalAt(index)
            if (ordinal < 0) continue
            val item = window.peek(ordinal) ?: continue
            if (item.id.value != mediaId) continue
            // The tile must be really on screen: at least half of it inside the grid's viewport.
            // Less than that is a sliver the user did not aim at; the caller fades instead. The
            // rect returned is the tile's own, so a flight to a half-clipped tile is clipped by
            // the window exactly like the tile is.
            if (
                !tileIsOnScreen(
                    (contentStart.x + info.offset.x).toInt(),
                    (contentStart.y + info.offset.y).toInt(),
                    info.size.width,
                    info.size.height,
                    viewport.width,
                    viewport.height,
                )
            )
                return null
            val left = rootOffset.x + contentStart.x + info.offset.x
            val top = rootOffset.y + contentStart.y + info.offset.y
            return Rect(left, top, left + info.size.width, top + info.size.height)
        }
        return null
    }

    override fun ensureVisible(mediaId: Long) = follow(mediaId)

    override fun isAtRest(mediaId: Long): Boolean {
        val rect = boundsOf(mediaId) ?: return false
        return kotlin.math.abs(rect.top - revealTopPx) <= REST_TOLERANCE_PX
    }

    override fun setHidden(mediaId: Long?) {
        android.util.Log.i("LumaViewer", "hole=$mediaId")
        hidden.value = mediaId
    }

    override fun isHidden(mediaId: Long): Boolean = hidden.value == mediaId

    override fun thumbnail(position: Int): Bitmap? {
        if (position !in 0 until minOf(8, window.layout.mediaCount)) return null
        val item = window.peek(position) ?: return null
        return pipeline.peek(ThumbnailKey(item.id, item.revision, 0), cellPx, cellPx)
    }

    fun sample(nowMs: Long) {
        val count =
            (0 until minOf(8, window.layout.mediaCount)).count {
                bounds(it) != null && thumbnail(it) != null
            }
        readyState.value = count
        if (viewportCompletedAtMs == null && count > 0 && visiblePhotos > 0) {
            val allReady =
                grid.layoutInfo.visibleItemsInfo.all { info ->
                    val index = info.index - 1
                    if (index !in 0 until window.layout.itemCount || window.layout.isHeader(index))
                        true
                    else {
                        val item = window.peek(window.layout.mediaOrdinalAt(index))
                        item != null &&
                            pipeline.peek(
                                ThumbnailKey(item.id, item.revision, 0),
                                cellPx,
                                cellPx,
                            ) != null
                    }
                }
            if (allReady) viewportCompletedAtMs = nowMs
        }
    }
}

private const val REST_TOLERANCE_PX = 2f

/**
 * Whether a laid-out tile is really on screen: at least half of its area inside the grid viewport.
 * Pure, so the flight's "never aim at a sliver" rule is pinned without a composition: a tile the
 * user can see most of is a legitimate origin/destination even when the viewport clips an edge.
 */
internal fun tileIsOnScreen(
    offsetX: Int,
    offsetY: Int,
    width: Int,
    height: Int,
    viewportWidth: Int,
    viewportHeight: Int,
): Boolean {
    if (width <= 0 || height <= 0) return false
    val w = min(offsetX + width, viewportWidth) - max(offsetX, 0)
    val h = min(offsetY + height, viewportHeight) - max(offsetY, 0)
    if (w <= 0 || h <= 0) return false
    return w.toLong() * h * 2 >= width.toLong() * height
}
