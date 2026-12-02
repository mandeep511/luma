package app.luma.feature.viewer.image

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Pure geometry for progressive decoding: preview sizing, when region tiles are worth it, which
 * sample size and which tiles. No Android types, so every rule here is unit tested on the JVM.
 *
 * Coordinates: "source" is the oriented full-resolution image (RegionSource.widthPx/heightPx);
 * "normalized" is 0..1 of that image, the same space as ViewerZoomReadout.visibleRegion.
 */
internal object TileMath {
    /** Tile edge in decoded (sampled) pixels. ~1 MiB of ARGB per full tile. */
    const val TILE_PX = 512

    /** Tile bitmaps for the active page. Covers a full phone screen of worst-case tiles. */
    const val TILE_BUDGET_BYTES = 32L * 1024 * 1024

    /** Upper bound for a preview or screen-nail long side. */
    const val PREVIEW_CAP_PX = 2560

    /**
     * The preview must be at least this dense relative to the screen before tiles become
     * unnecessary. 1.05 is effectively "one preview pixel per screen pixel": a 2424 px preview
     * covers a landscape 1080 fit through 2.2x zoom, which is where the old 1.2 headroom
     * started swapping in tiles while the preview was still oversampled.
     */
    const val PREVIEW_HEADROOM = 1.05f

    /**
     * Below this zoom the preview is always the whole image, even for a portrait fit where the
     * preview is exactly one screen pixel per screen pixel. Normal pinch-zoom stays a single
     * uniform picture; tiles are a deep-zoom detail layer, as in Google Photos' 1-up before its
     * `SubsamplingScaleImageView` base layer is engaged.
     */
    const val MIN_TILE_SCALE = 1.5f

    /** Extra ring decoded around the viewport, as a fraction of one tile. */
    const val MARGIN_TILES = 0.25f

    /**
     * The three-stage ladder for one active page, in delivery order: the grid thumbnail that is
     * already on screen, then [nailSidePx] (0 = no separate rung), then [previewSidePx].
     */
    internal data class PreviewLadder(val nailSidePx: Int, val previewSidePx: Int) {
        /** The first rung the viewer decodes. */
        val firstSidePx: Int
            get() = if (nailSidePx > 0) nailSidePx else previewSidePx
    }

    /** Screen nail: half the display's long side (teardown §3.1 `aayx.g()`), capped. */
    fun screenNailSide(displayLongPx: Int): Int =
        if (displayLongPx <= 0) 0 else min(displayLongPx / 2, PREVIEW_CAP_PX)

    /**
     * The preview ladder (teardown §3.2/§3.3, adapted to three locally decoded stages).
     *
     * - Neighbours get exactly the fit size: pixel-perfect at fit is all they can show.
     * - The active page gets a **screen nail at half the display's long side** first, then the
     *   final preview at the **display's long side**, capped at [PREVIEW_CAP_PX]. The display long
     *   side is not the fit long side: a landscape photo's fit long side is the screen's *short*
     *   side. [displayLongPx] <= 0 means unknown, and the fit long side stands in.
     * - Never above the source's long side ([sourceLongPx] <= 0 means unknown), and the preview is
     *   never below fit: a window longer than the cap still gets one pixel per fit pixel.
     * - The nail is skipped when it is no larger than the grid thumbnail's short side (no sharpness
     *   gain there) or when the source is already at or below it (the preview is the only rung).
     */
    fun previewLadder(
        fitLongPx: Int,
        displayLongPx: Int,
        sourceLongPx: Int,
        thumbShortPx: Int,
        active: Boolean,
    ): PreviewLadder {
        if (fitLongPx <= 0) return PreviewLadder(0, 0)
        val fit = if (sourceLongPx > 0) min(fitLongPx, sourceLongPx) else fitLongPx
        if (!active) return PreviewLadder(0, fit)
        val display = if (displayLongPx > 0) displayLongPx else fitLongPx
        val want = max(fitLongPx, min(display, PREVIEW_CAP_PX))
        val preview = if (sourceLongPx > 0) min(want, sourceLongPx) else want
        val nailWant = screenNailSide(display)
        val nail =
            when {
                nailWant <= 0 -> 0
                thumbShortPx > 0 && nailWant < thumbShortPx -> 0
                sourceLongPx > 0 && sourceLongPx <= nailWant -> 0
                nailWant >= preview -> 0
                else -> nailWant
            }
        return PreviewLadder(nail, preview)
    }

    /**
     * Largest power of two so that the sampled source still has at least as many pixels as the
     * screen shows ([displayedLongPx] = fit long side x zoom scale). Tile pixels are then between
     * 1x and 2x screen pixels: always sharp, never more than 4x the memory needed.
     */
    fun sampleSizeFor(sourceLongPx: Int, displayedLongPx: Float): Int {
        if (sourceLongPx <= 0 || displayedLongPx <= 0f) return 1
        var s = 1
        while (s < 1 shl 20 && sourceLongPx / (s * 2f) >= displayedLongPx) s *= 2
        return s
    }

    /**
     * True when the preview cannot resolve what the screen shows at [scale], and the source has
     * pixels the preview lacks.
     */
    fun needsTiles(
        scale: Float,
        previewLongPx: Int,
        sourceLongPx: Int,
        displayedLongPx: Float,
    ): Boolean {
        if (scale <= MIN_TILE_SCALE || sourceLongPx <= 0) return false
        if (sourceLongPx <= previewLongPx) return false // the preview is already full resolution
        if (previewLongPx >= displayedLongPx * PREVIEW_HEADROOM) return false
        // Tiles at the chosen sample must actually beat the preview.
        return sourceLongPx / sampleSizeFor(sourceLongPx, displayedLongPx) > previewLongPx
    }

    // Tile keys: log2(sample) in 6 bits, column and row in 24 bits each. Allocation-free identity.
    fun tileKey(sample: Int, col: Int, row: Int): Long =
        (Integer.numberOfTrailingZeros(sample).toLong() shl 48) or
            (col.toLong() and 0xFFFFFF shl 24) or
            (row.toLong() and 0xFFFFFF)

    fun sampleOf(key: Long): Int = 1 shl (key ushr 48).toInt()

    fun colOf(key: Long): Int = (key ushr 24 and 0xFFFFFF).toInt()

    fun rowOf(key: Long): Int = (key and 0xFFFFFF).toInt()

    /** Tile edge in source pixels at [sample]. */
    fun tileSourcePx(sample: Int): Int = TILE_PX * sample

    fun columns(sourceW: Int, sample: Int): Int = ceilDiv(sourceW, tileSourcePx(sample))

    fun rows(sourceH: Int, sample: Int): Int = ceilDiv(sourceH, tileSourcePx(sample))

    /**
     * Writes the inclusive tile range [colMin, rowMin, colMax, rowMax] that intersects the
     * normalized region plus [MARGIN_TILES] into [out]. Empty when colMax < colMin.
     */
    fun visibleRange(
        sourceW: Int,
        sourceH: Int,
        sample: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        out: IntArray,
    ) {
        val tile = tileSourcePx(sample).toFloat()
        val margin = tile * MARGIN_TILES
        val cols = columns(sourceW, sample)
        val rows = rows(sourceH, sample)
        if (cols <= 0 || rows <= 0 || right <= left || bottom <= top) {
            out[0] = 0
            out[1] = 0
            out[2] = -1
            out[3] = -1
            return
        }
        out[0] = floor((left * sourceW - margin) / tile).toInt().coerceIn(0, cols - 1)
        out[1] = floor((top * sourceH - margin) / tile).toInt().coerceIn(0, rows - 1)
        out[2] = (ceil((right * sourceW + margin) / tile).toInt() - 1).coerceIn(0, cols - 1)
        out[3] = (ceil((bottom * sourceH + margin) / tile).toInt() - 1).coerceIn(0, rows - 1)
    }

    /**
     * Tile keys for the region, nearest to the region's centre first (decoding develops outward
     * from where the user looks). Called once per settled view, not per frame.
     */
    fun visibleTiles(
        sourceW: Int,
        sourceH: Int,
        sample: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        range: IntArray = IntArray(4),
    ): LongArray {
        visibleRange(sourceW, sourceH, sample, left, top, right, bottom, range)
        if (range[2] < range[0] || range[3] < range[1]) return LongArray(0)
        val tile = tileSourcePx(sample).toFloat()
        val cx = (left + right) / 2f * sourceW / tile - 0.5f
        val cy = (top + bottom) / 2f * sourceH / tile - 0.5f
        val keys = ArrayList<Long>((range[2] - range[0] + 1) * (range[3] - range[1] + 1))
        for (row in range[1]..range[3]) for (col in range[0]..range[2]) {
            keys += tileKey(sample, col, row)
        }
        keys.sortBy {
            val dx = colOf(it) - cx
            val dy = rowOf(it) - cy
            dx * dx + dy * dy
        }
        return keys.toLongArray()
    }

    /** Normalized bounds of a tile, written as [left, top, right, bottom] into [out]. */
    fun tileBounds(sourceW: Int, sourceH: Int, key: Long, out: FloatArray) {
        val tile = tileSourcePx(sampleOf(key))
        val col = colOf(key)
        val row = rowOf(key)
        out[0] = col * tile / sourceW.toFloat()
        out[1] = row * tile / sourceH.toFloat()
        out[2] = min((col + 1) * tile, sourceW) / sourceW.toFloat()
        out[3] = min((row + 1) * tile, sourceH) / sourceH.toFloat()
    }

    /**
     * Maps a normalized region of the oriented image to the same region of the stored (raw) image,
     * given the clockwise rotation [degrees] that turns raw into oriented. Writes
     * [left, top, right, bottom] normalized to the raw image into [out].
     */
    fun orientedToRaw(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        degrees: Int,
        out: FloatArray,
    ) {
        when (normalizeDegrees(degrees)) {
            90 -> {
                out[0] = top
                out[1] = 1f - right
                out[2] = bottom
                out[3] = 1f - left
            }
            180 -> {
                out[0] = 1f - right
                out[1] = 1f - bottom
                out[2] = 1f - left
                out[3] = 1f - top
            }
            270 -> {
                out[0] = 1f - bottom
                out[1] = left
                out[2] = 1f - top
                out[3] = right
            }
            else -> {
                out[0] = left
                out[1] = top
                out[2] = right
                out[3] = bottom
            }
        }
    }

    /** 0, 90, 180 or 270. Anything not a right angle is treated as 0. */
    fun normalizeDegrees(degrees: Int): Int =
        when (val d = ((degrees % 360) + 360) % 360) {
            90,
            180,
            270 -> d
            else -> 0
        }

    private fun ceilDiv(a: Int, b: Int): Int = if (a <= 0) 0 else (a + b - 1) / b
}
