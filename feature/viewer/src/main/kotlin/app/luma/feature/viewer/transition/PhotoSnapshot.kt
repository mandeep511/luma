package app.luma.feature.viewer.transition

import androidx.compose.ui.geometry.Rect
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The photo as one snapshot (motion.md §8a): a transform of the fit box (scale about its top-left,
 * then translation, in px) plus a clip rect and corner radius in the box's own local coordinates.
 * Open and close are `lerp(tile, current, p)`. Mutable and reused so frames allocate nothing.
 */
class PhotoSnapshot {
    var scale = 1f
    var tx = 0f
    var ty = 0f
    var clipL = 0f
    var clipT = 0f
    var clipR = 0f
    var clipB = 0f
    /** Corner radius in local (pre-scale) px. */
    var corner = 0f

    fun set(o: PhotoSnapshot) {
        scale = o.scale
        tx = o.tx
        ty = o.ty
        clipL = o.clipL
        clipT = o.clipT
        clipR = o.clipR
        clipB = o.clipB
        corner = o.corner
    }

    /** At fit: identity, clip = whole box. */
    fun setFit(fit: Rect) {
        scale = 1f
        tx = 0f
        ty = 0f
        clipL = 0f
        clipT = 0f
        clipR = fit.width
        clipB = fit.height
        corner = 0f
    }

    /**
     * The grid tile: the image covers [tile] (centre crop) and is clipped to it, with the tile's
     * corner radius [tileCornerPx] (screen px).
     */
    fun setTile(fit: Rect, tile: Rect, tileCornerPx: Float) {
        if (fit.width <= 0f || fit.height <= 0f) return setFit(fit)
        val c = max(tile.width / fit.width, tile.height / fit.height)
        val imageLeft = tile.center.x - fit.width * c / 2f
        val imageTop = tile.center.y - fit.height * c / 2f
        scale = c
        tx = imageLeft - fit.left
        ty = imageTop - fit.top
        clipL = (tile.left - imageLeft) / c
        clipT = (tile.top - imageTop) / c
        clipR = (tile.right - imageLeft) / c
        clipB = (tile.bottom - imageTop) / c
        corner = tileCornerPx / c
    }

    /**
     * The photo as the user currently holds it: zoom ([zoom] about the box centre plus
     * [zoomX]/[zoomY]) and then the dismiss drag (scale [dragScale] about [pivotX]/[pivotY], plus
     * [dragX]/[dragY]). Clip covers what is on screen.
     */
    fun setHeld(
        fit: Rect,
        viewW: Float,
        viewH: Float,
        zoom: Float,
        zoomX: Float,
        zoomY: Float,
        dragScale: Float,
        pivotX: Float,
        pivotY: Float,
        dragX: Float,
        dragY: Float,
    ) {
        // Zoom about centre, expressed as scale about the box's top-left.
        val zs = zoom
        val ztx = fit.width / 2f * (1f - zs) + zoomX
        val zty = fit.height / 2f * (1f - zs) + zoomY
        // Then the drag: screen' = pivot + (screen - pivot) * d + drag.
        val d = dragScale
        scale = zs * d
        tx = (fit.left + ztx - pivotX) * d + pivotX + dragX - fit.left
        ty = (fit.top + zty - pivotY) * d + pivotY + dragY - fit.top
        // Clip to the viewport (zoomed images overflow it) mapped into local coordinates.
        val left = fit.left + ztx
        val top = fit.top + zty
        clipL = max(0f, (0f - left) / zs)
        clipT = max(0f, (0f - top) / zs)
        clipR = minOf(fit.width, (viewW - left) / zs)
        clipB = minOf(fit.height, (viewH - top) / zs)
        corner = 0f
    }

    /** this = lerp(a, b, t). */
    fun lerp(a: PhotoSnapshot, b: PhotoSnapshot, t: Float) {
        scale = a.scale + (b.scale - a.scale) * t
        tx = a.tx + (b.tx - a.tx) * t
        ty = a.ty + (b.ty - a.ty) * t
        clipL = a.clipL + (b.clipL - a.clipL) * t
        clipT = a.clipT + (b.clipT - a.clipT) * t
        clipR = a.clipR + (b.clipR - a.clipR) * t
        clipB = a.clipB + (b.clipB - a.clipB) * t
        corner = a.corner + (b.corner - a.corner) * t
    }

    /** Screen-space centre of the clipped photo. */
    fun centreX(fit: Rect): Float = fit.left + tx + (clipL + clipR) / 2f * scale

    fun centreY(fit: Rect): Float = fit.top + ty + (clipT + clipB) / 2f * scale
}

/** Release and commit rules for drag-to-dismiss (motion.md §8a), pure for unit tests. */
object DismissMath {
    /** Projection time for commit decisions (motion.md §3.2). */
    const val PROJECTION_S = 0.18f
    const val COMMIT_DP = 120f
    const val FLING_DP_PER_S = 900f
    const val SCALE_TRAVEL_DP = 600f
    const val MIN_SCALE_DROP = 0.3f
    const val CANVAS_TRAVEL_DP = 260f
    const val CANVAS_DROP = 0.92f
    /** Upward drag meets a viscous edge (L = 48dp). */
    const val UP_EDGE_DP = 48f

    fun projected(dy: Float, vy: Float): Float = dy + vy * PROJECTION_S

    /** Commit when the projected drop passes 120dp or the downward fling is fast. */
    fun shouldDismiss(dyPx: Float, vyPxPerS: Float, density: Float): Boolean =
        projected(dyPx, vyPxPerS) > COMMIT_DP * density || vyPxPerS > FLING_DP_PER_S * density

    fun isArmed(dyPx: Float, vyPxPerS: Float, density: Float): Boolean =
        projected(dyPx, vyPxPerS) > COMMIT_DP * density

    /** Photo scale while dragging: 1 − 0.3 × clamp(dy / 600dp). */
    fun dragScale(dyPx: Float, density: Float): Float =
        1f - MIN_SCALE_DROP * (dyPx / (SCALE_TRAVEL_DP * density)).coerceIn(0f, 1f)

    /** Viewer canvas opacity: 1 − 0.92 × clamp(dy / 260dp). */
    fun canvasAlpha(dyPx: Float, density: Float): Float =
        1f - CANVAS_DROP * (dyPx / (CANVAS_TRAVEL_DP * density)).coerceIn(0f, 1f)

    /**
     * Finger velocity projected onto the travel from the current snapshot to the tile, as progress
     * per second (motion.md §3.2), clamped to [-4, 10]. Progress runs 1 (held) → 0 (tile), so a
     * velocity toward the tile yields a negative value.
     */
    fun progressVelocity(vx: Float, vy: Float, dx: Float, dy: Float): Float {
        val d2 = dx * dx + dy * dy
        if (d2 < 1f) return 0f
        val toward = (vx * dx + vy * dy) / d2
        return (-toward).coerceIn(-10f, 4f)
    }

    fun distance(dx: Float, dy: Float): Float = sqrt(dx * dx + dy * dy)
}
