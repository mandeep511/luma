package app.luma.designsystem.photo

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.max
import kotlin.math.min

/**
 * A photo grid as the viewer's shared-element hand-off: the laid-out rect of one media id, the one
 * tile hidden while its photo flies, and a way to bring a settled photo into the window.
 *
 * It lives in the design system (not `:feature:viewer`) so a folder, a person or a search result can
 * supply one without depending on another feature. `:app` is the only place that knows which grid
 * is underneath a viewer, and it passes that grid's target into the viewer entry.
 */
interface PhotoGridTarget {
    /** The tile rect in root (window) px, or null when that tile is not usefully on screen. */
    fun boundsOf(mediaId: Long): Rect?

    /**
     * True when a close may fly to [mediaId]'s tile instead of fading and scrolling the grid
     * underneath. A plain grid is at rest whenever the tile is actually on screen.
     */
    fun isAtRest(mediaId: Long): Boolean = boundsOf(mediaId) != null

    /** Instantly brings [mediaId] into the laid-out window (behind an overlay). */
    fun ensureVisible(mediaId: Long)

    /** The tile draws as a hole while its photo is in flight; null shows every tile. */
    fun setHidden(mediaId: Long?)
}

/** Per-entry target holder, provided by `:app`; the screen writes its grid into it. */
@Stable
class PhotoGridTargetHolder {
    var target: PhotoGridTarget? = null
}

/**
 * Null outside a photo surface. The screen registers the target of the grid it is showing; `:app`
 * keeps one holder per navigation entry and reads the holder of the entry under the viewer.
 */
val LocalPhotoGridTarget = compositionLocalOf<PhotoGridTargetHolder?> { null }

/**
 * The common implementation over a [LazyGridState] whose item keys are media ids (`Long`).
 *
 * [indexOf] supplies the full item list's index for a media id; the grid state only knows the
 * visible window. [hidden] is the same state the cells read, so the hole and the flight agree.
 */
@Stable
class LazyPhotoGridTarget(
    private val grid: LazyGridState,
    private val contentPadding: PaddingValues,
    private val layoutDirection: LayoutDirection,
    private val density: Density,
    private val indexOf: (mediaId: Long) -> Int?,
    private val hidden: MutableState<Long?>,
) : PhotoGridTarget {
    /** The grid's top-left in root coordinates; set from `onGloballyPositioned`. */
    var rootOffset: Offset = Offset.Zero

    override fun boundsOf(mediaId: Long): Rect? {
        val viewport = grid.layoutInfo.viewportSize
        val info =
            grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == mediaId } ?: return null
        val contentLeft = with(density) { contentPadding.calculateStartPadding(layoutDirection).toPx() }
        val contentTop = with(density) { contentPadding.calculateTopPadding().toPx() }
        val left = rootOffset.x + contentLeft + info.offset.x
        val top = rootOffset.y + contentTop + info.offset.y
        if (!tileIsOnScreen(info.offset.x, info.offset.y, info.size.width, info.size.height, viewport.width, viewport.height)) {
            return null
        }
        return Rect(left, top, left + info.size.width, top + info.size.height)
    }

    override fun ensureVisible(mediaId: Long) {
        val index = indexOf(mediaId) ?: return
        grid.requestScrollToItem(index, 0)
    }

    override fun setHidden(mediaId: Long?) {
        hidden.value = mediaId
    }
}

/**
 * A tile is a legitimate flight origin or destination when at least half of it is inside the
 * grid viewport. A sliver the user did not aim at is not; the viewer fades instead.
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

/** Convenience for screens: remember a target over the current grid/padding/list. */
@Composable
fun rememberLazyPhotoGridTarget(
    grid: LazyGridState,
    contentPadding: PaddingValues,
    indexOf: (mediaId: Long) -> Int?,
    hidden: MutableState<Long?>,
): LazyPhotoGridTarget {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    return remember(grid, contentPadding, layoutDirection, density, hidden) {
        LazyPhotoGridTarget(grid, contentPadding, layoutDirection, density, indexOf, hidden)
    }
}
