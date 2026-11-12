package app.luma.core.imageloading

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The stored size of a whole-frame thumbnail: the photo at its **own aspect ratio**, sized so its
 * short side is the grid cell and its total area stays bounded.
 *
 * Why the whole frame: the viewer's placeholder must be the same picture, in the same rect, as the
 * preview that replaces it. A square centre crop drawn in the photo's fit rect is a different
 * picture and visibly jumps when the preview lands - the reported "thumbnail flashes first" bug.
 * The grid still centre-crops the frame into its square cell, so the cell crop is exactly
 * [FrameSize.shortSide] pixels: as sharp as the old square, but the right content.
 *
 * Why an area budget rather than a long-side clamp: clamping one side while pinning the other
 * changes the aspect ratio, which squashes the frame (and therefore distorts the grid crop). For a
 * panorama the whole frame is scaled down until its area fits [MAX_AREA_RATIO] times the square
 * cell, so the aspect stays true and both sides shrink together. It also keeps the short side high
 * enough for [ThumbnailPipeline.peek] to accept the frame instead of re-decoding it forever.
 *
 * Pure JVM math (no Android types) so the rule is unit tested.
 */
object ThumbnailFrame {
    /**
     * A stored frame's pixel area never exceeds this multiple of the square cell's area.
     *
     * A 3-column phone cell is roughly 366 px, so the worst case (an extreme panorama) is about
     * 4 x 366 x 366 px = 2.1 MB instead of the 0.5 MB square. Ordinary 3:2 / 4:3 photos sit at
     * 1.3-1.5x and are unaffected; ratios up to about 16:1 keep their short side above half the
     * cell, so the pipeline never treats them as too small.
     */
    const val MAX_AREA_RATIO = 4

    /** The stored size for a source of [widthPx] x [heightPx] requested at [shortSidePx]. */
    fun sizeFor(widthPx: Int, heightPx: Int, shortSidePx: Int): FrameSize {
        val short = shortSidePx.coerceAtLeast(1)
        if (widthPx <= 0 || heightPx <= 0) return FrameSize(short, short)
        val shortSide = minOf(widthPx, heightPx)
        val area = widthPx.toDouble() * heightPx
        val maxArea = short.toLong() * short * MAX_AREA_RATIO
        // Both limits preserve the aspect: one pins the short side, the other the area budget.
        val scale = minOf(short.toDouble() / shortSide, sqrt(maxArea.toDouble() / area))
        var w = (widthPx * scale).roundToInt().coerceAtLeast(1)
        var h = (heightPx * scale).roundToInt().coerceAtLeast(1)
        // Rounding can push the frame a pixel over the budget; take it from the long side.
        if (w.toLong() * h > maxArea) {
            if (w >= h) w = (maxArea / h).coerceAtLeast(1).toInt()
            else h = (maxArea / w).coerceAtLeast(1).toInt()
        }
        return FrameSize(w, h)
    }

    /** The short side a stored frame of [widthPx] x [heightPx] was sized for. */
    fun shortSideOf(widthPx: Int, heightPx: Int): Int = minOf(widthPx, heightPx)
}

/** A plain pixel size. Local to this module so the rule stays free of Android types. */
data class FrameSize(val width: Int, val height: Int) {
    val longSide: Int
        get() = maxOf(width, height)

    val shortSide: Int
        get() = minOf(width, height)

    val area: Long
        get() = width.toLong() * height
}
