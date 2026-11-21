package app.luma.feature.search.state

import app.luma.core.model.NormBox
import kotlin.math.max

/** One grab point on a selected region. */
enum class RegionHandle {
    TopLeft,
    Top,
    TopRight,
    Right,
    BottomRight,
    Bottom,
    BottomLeft,
    Left,
    Inside,
    None,
}

/**
 * Pure region math for "search inside this photo".
 *
 * The editor never zooms or re-lays-out the photo: it maps pointer positions to this unit square
 * and edits a [NormBox] in normalized coordinates. The raw drag is a bounding shape; on release
 * [fit] pads it, gives it a usable minimum, and snaps it to the image edges. Everything is
 * reversible and non-destructive.
 */
object RegionMath {
    /** Breathing room around the user's drag, as a share of the whole image on each side. */
    const val PADDING = 0.035f

    /** Smallest selectable side; a tap still produces an editable, meaningful region. */
    const val MIN_SIZE = 0.08f

    /** Snap threshold for handles, as a share of the image's short side. */
    const val HANDLE_SLOP = 0.055f

    fun fit(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        padding: Float = PADDING,
    ): NormBox {
        val rawLeft = minOf(left, right).coerceIn(0f, 1f)
        val rawRight = maxOf(left, right).coerceIn(0f, 1f)
        val rawTop = minOf(top, bottom).coerceIn(0f, 1f)
        val rawBottom = maxOf(top, bottom).coerceIn(0f, 1f)
        val cx = (rawLeft + rawRight) / 2f
        val cy = (rawTop + rawBottom) / 2f
        var w = (rawRight - rawLeft) + padding * 2f
        var h = (rawBottom - rawTop) + padding * 2f
        w = w.coerceAtLeast(MIN_SIZE).coerceAtMost(1f)
        h = h.coerceAtLeast(MIN_SIZE).coerceAtMost(1f)
        val l = (cx - w / 2f).coerceIn(0f, 1f - w)
        val t = (cy - h / 2f).coerceIn(0f, 1f - h)
        return NormBox(l, t, l + w, t + h)
    }

    /** Translate the whole box, keeping its size and staying inside the image. */
    fun move(box: NormBox, dx: Float, dy: Float): NormBox {
        val w = box.width.coerceAtMost(1f)
        val h = box.height.coerceAtMost(1f)
        val l = (box.left + dx).coerceIn(0f, 1f - w)
        val t = (box.top + dy).coerceIn(0f, 1f - h)
        return NormBox(l, t, l + w, t + h)
    }

    /**
     * Move one edge or corner by ([dx], [dy]), preserving a usable minimum and the image bounds.
     */
    fun resize(box: NormBox, handle: RegionHandle, dx: Float, dy: Float): NormBox {
        var l = box.left
        var t = box.top
        var r = box.right
        var b = box.bottom
        when (handle) {
            RegionHandle.Left,
            RegionHandle.TopLeft,
            RegionHandle.BottomLeft -> l = (l + dx).coerceIn(0f, r - MIN_SIZE)
            RegionHandle.Right,
            RegionHandle.TopRight,
            RegionHandle.BottomRight -> r = (r + dx).coerceIn(l + MIN_SIZE, 1f)
            else -> Unit
        }
        when (handle) {
            RegionHandle.Top,
            RegionHandle.TopLeft,
            RegionHandle.TopRight -> t = (t + dy).coerceIn(0f, b - MIN_SIZE)
            RegionHandle.Bottom,
            RegionHandle.BottomLeft,
            RegionHandle.BottomRight -> b = (b + dy).coerceIn(t + MIN_SIZE, 1f)
            else -> Unit
        }
        return NormBox(l, t, r, b)
    }

    /** Which part of [box] a pointer at ([x], [y]) grabs; [slop] is in normalized units. */
    fun handleAt(
        box: NormBox?,
        x: Float,
        y: Float,
        slop: Float = HANDLE_SLOP,
    ): RegionHandle {
        if (box == null) return RegionHandle.None
        val nearLeft = kotlin.math.abs(x - box.left) <= slop
        val nearRight = kotlin.math.abs(x - box.right) <= slop
        val nearTop = kotlin.math.abs(y - box.top) <= slop
        val nearBottom = kotlin.math.abs(y - box.bottom) <= slop
        val inX = x >= box.left - slop && x <= box.right + slop
        val inY = y >= box.top - slop && y <= box.bottom + slop
        return when {
            nearLeft && nearTop -> RegionHandle.TopLeft
            nearRight && nearTop -> RegionHandle.TopRight
            nearLeft && nearBottom -> RegionHandle.BottomLeft
            nearRight && nearBottom -> RegionHandle.BottomRight
            nearLeft && inY -> RegionHandle.Left
            nearRight && inY -> RegionHandle.Right
            nearTop && inX -> RegionHandle.Top
            nearBottom && inX -> RegionHandle.Bottom
            x >= box.left && x <= box.right && y >= box.top && y <= box.bottom ->
                RegionHandle.Inside
            else -> RegionHandle.None
        }
    }

    /** Fraction of the image's area the region covers, for the live "this part" readout. */
    fun areaOf(box: NormBox): Float =
        max(0f, box.width).coerceAtMost(1f) * max(0f, box.height).coerceAtMost(1f)

    /** True when the box is a real selection rather than a zero-size artifact. */
    fun isUsable(box: NormBox?): Boolean =
        box != null && box.width >= MIN_SIZE * 0.5f && box.height >= MIN_SIZE * 0.5f
}
