package app.luma.feature.viewer.zoom

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure zoom geometry. The photo box is laid out at its fit rect (centre `fitCx, fitCy`, size `fitW
 * x fitH`) inside a viewport of `viewW x viewH`; zoom is `scale` about the box centre plus a
 * translation `offset`. Everything is in pixels and allocation-free (results are written into a
 * caller-owned [FloatArray] where a pair is needed).
 */
object ZoomMath {
    /** Lowest pinch scale while fingers are down (rubber), and the resting minimum. */
    const val MIN_GESTURE_SCALE = 0.75f
    const val MIN_SCALE = 1f

    /** Double-tap detail scale floor (spec: "toggles a useful detail scale"). */
    const val DOUBLE_TAP_SCALE = 2.5f

    /**
     * Maximum scale: enough to see real pixels at 3 screen px each, never below 4x and never above
     * 16x (a 200 MP panorama would otherwise allow absurd zoom).
     */
    fun maxScale(imageWidthPx: Int, fitW: Float): Float {
        if (fitW <= 0f || imageWidthPx <= 0) return 4f
        return (imageWidthPx / fitW * 3f).coerceIn(4f, 16f)
    }

    /**
     * Allowed offset range on one axis for [scale]: the zoomed image covers the viewport where it
     * can, and stays centred where it is smaller. Writes `[min, max]` into [out].
     */
    fun offsetBounds(view: Float, fitCentre: Float, fitSize: Float, scale: Float, out: FloatArray) {
        val half = fitSize * scale / 2f
        if (half * 2f <= view) {
            val centred = view / 2f - fitCentre
            out[0] = centred
            out[1] = centred
        } else {
            out[0] = view - fitCentre - half
            out[1] = half - fitCentre
        }
    }

    /**
     * Offset after changing scale from [fromScale] to [toScale] so the content point under [anchor]
     * (screen px) stays under it. Pinch keeps the source coordinate beneath its centroid.
     */
    fun offsetForZoomAbout(
        anchor: Float,
        fitCentre: Float,
        offset: Float,
        fromScale: Float,
        toScale: Float,
    ): Float {
        if (fromScale == 0f) return offset
        val contentPoint = (anchor - fitCentre - offset) / fromScale
        return anchor - fitCentre - contentPoint * toScale
    }

    /**
     * The viscous edge from motion.md §4.3: an overshoot of [distance] past a limit displays as
     * `d·L/(|d|+L)`, so resistance grows smoothly and never hits a wall.
     */
    fun viscous(distance: Float, limit: Float): Float =
        if (limit <= 0f) 0f else distance * limit / (abs(distance) + limit)

    /** Applies [viscous] to a value outside `[lo, hi]`; inside it is returned unchanged. */
    fun rubber(value: Float, lo: Float, hi: Float, limit: Float): Float =
        when {
            value < lo -> lo + viscous(value - lo, limit)
            value > hi -> hi + viscous(value - hi, limit)
            else -> value
        }

    /** Inverse of [viscous] (for converting a displayed overshoot back to finger distance). */
    fun unviscous(shown: Float, limit: Float): Float {
        val s = shown.coerceIn(-limit * 0.999f, limit * 0.999f)
        return s * limit / (limit - abs(s))
    }

    /** Scale rubber-banding below [MIN_SCALE] and above [max], in log space. */
    fun rubberScale(scale: Float, max: Float): Float =
        when {
            scale < MIN_SCALE ->
                max(MIN_GESTURE_SCALE, MIN_SCALE - viscous(MIN_SCALE - scale, 0.35f))
            scale > max -> max + viscous(scale - max, max * 0.25f)
            else -> scale
        }

    /**
     * Double tap target: from fit, zoom to the larger of [DOUBLE_TAP_SCALE] and the scale that
     * fills the viewport (a portrait photo on a tall phone fills its height), capped at [max]. From
     * any zoomed state, return to fit.
     */
    fun doubleTapTarget(
        current: Float,
        fitW: Float,
        fitH: Float,
        viewW: Float,
        viewH: Float,
        max: Float,
    ): Float {
        if (current > MIN_SCALE + 0.05f) return MIN_SCALE
        val fill = if (fitW > 0f && fitH > 0f) max(viewW / fitW, viewH / fitH) else 1f
        return min(max(DOUBLE_TAP_SCALE, fill), max)
    }

    /** True when [offset] is at (or past) the edge in the direction of [delta] on that axis. */
    fun atEdge(offset: Float, lo: Float, hi: Float, delta: Float, slack: Float = 0.5f): Boolean =
        (delta > 0f && offset >= hi - slack) || (delta < 0f && offset <= lo + slack)

    /**
     * Visible normalized span on one axis: writes `[start, end]` (0..1 of the image) into [out].
     */
    fun visibleSpan(
        view: Float,
        fitCentre: Float,
        fitSize: Float,
        scale: Float,
        offset: Float,
        out: FloatArray,
    ) {
        val size = fitSize * scale
        if (size <= 0f) {
            out[0] = 0f
            out[1] = 1f
            return
        }
        val start = fitCentre + offset - size / 2f
        out[0] = ((0f - start) / size).coerceIn(0f, 1f)
        out[1] = ((view - start) / size).coerceIn(0f, 1f)
    }
}
