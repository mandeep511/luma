package app.luma.core.imageloading

/**
 * How big a stored thumbnail is, in pixels.
 *
 * The grid cell is square and centre-crops its thumbnail, but the viewer shows the **whole frame**.
 * A centre-cropped square bitmap therefore cannot be the viewer's placeholder: the bands it is
 * missing are the content the user is about to see, so the first frames show a different picture
 * that then jumps when the preview lands (the reported open flash).
 *
 * So a thumbnail keeps the source's aspect ratio and is sized by its **short side**:
 *
 * - the centre square of the bitmap is exactly [shortSidePx] wide and tall, so the grid's crop is
 *   as sharp as it was when the bitmap was a square crop;
 * - the whole frame is present, so the viewer can draw it contain-fitted at the final photo rect
 *   from the first frame and let the preview develop over it.
 *
 * Very wide or tall frames are capped at [MAX_LONG_SIDE_RATIO] times the short side: an unbounded
 * 10:1 panorama would otherwise multiply the thumbnail cache by ten. Past the cap the frame is
 * scaled down (still the whole frame), which only softens the grid crop of extreme aspect ratios.
 *
 * Pure JVM math (no Android types) so the rule is unit tested.
 */
object ThumbnailFrame {
    /** A stored frame's long side never exceeds this multiple of its short side. */
    const val MAX_LONG_SIDE_RATIO = 2

    /** The stored size for a source of [widthPx] x [heightPx] requested at [shortSidePx]. */
    fun sizeFor(widthPx: Int, heightPx: Int, shortSidePx: Int): FrameSize {
        val short = shortSidePx.coerceAtLeast(1)
        if (widthPx <= 0 || heightPx <= 0) return FrameSize(short, short)
        val longSide = maxOf(widthPx, heightPx)
        val shortSide = minOf(widthPx, heightPx)
        val scaledLong =
            ((short.toLong() * longSide + shortSide / 2) / shortSide)
                .coerceIn(short.toLong(), short.toLong() * MAX_LONG_SIDE_RATIO)
                .toInt()
        return if (widthPx >= heightPx) FrameSize(scaledLong, short)
        else FrameSize(short, scaledLong)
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
}
