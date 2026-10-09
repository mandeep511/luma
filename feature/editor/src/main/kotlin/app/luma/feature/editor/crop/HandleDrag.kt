package app.luma.feature.editor.crop

import app.luma.feature.editor.recipe.CropBox
import app.luma.feature.editor.recipe.CropMath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Which frame edges a handle moves (bit flags; a corner sets two). */
object Edge {
    const val Left = 1
    const val Top = 2
    const val Right = 4
    const val Bottom = 8
}

/**
 * Resizes the crop from a frame handle while the photo stays still (the view is frozen). Pure and
 * allocation-free after construction: one instance lives for the canvas, [start] captures a
 * gesture, [drag] maps the total finger travel to a crop.
 *
 * Rules:
 * - The opposite edge or corner stays anchored. A locked ratio drives the other axis: corners
 *   project the finger onto the frame diagonal, edges grow symmetrically about the frame centre.
 * - Limits: minimum frame size, the viewport, and the photo (the rotated crop must stay inside the
 *   image). The photo limit is found by bisection from the last valid frame, and in Free mode the
 *   two axes are limited independently so a corner slides along a boundary instead of sticking.
 */
class HandleDrag {
    private var edges = 0
    private val start = FloatArray(4)
    private val valid = FloatArray(4)
    private val want = FloatArray(4)
    private val probe = FloatArray(4)
    private val vp = FloatArray(4)
    private val view = CropView()
    private val box = CropBox()
    private var deg = 0f
    private var bw = 1f
    private var bh = 1f
    private var ratio = 0f
    private var minFrame = 0f

    val activeEdges: Int
        get() = edges

    fun start(
        edges: Int,
        frame: FloatArray,
        view: CropView,
        deg: Float,
        bw: Float,
        bh: Float,
        ratio: Float?,
        viewport: FloatArray,
        minFramePx: Float,
    ) {
        this.edges = edges
        frame.copyInto(start)
        frame.copyInto(valid)
        viewport.copyInto(vp)
        this.view.set(view)
        this.deg = deg
        this.bw = bw
        this.bh = bh
        this.ratio = ratio ?: 0f
        minFrame = max(minFramePx, CropMath.MinCropPx * view.k)
    }

    /** Total finger travel since [start] -> the crop for this frame, written to [out]. */
    fun drag(dx: Float, dy: Float, out: CropBox): CropBox {
        desired(dx, dy, want)
        if (ratio > 0f) {
            limit(valid, want, valid)
        } else {
            // Horizontal first, then vertical, each against the photo.
            probe[0] = want[0]
            probe[1] = valid[1]
            probe[2] = want[2]
            probe[3] = valid[3]
            limit(valid, probe, valid)
            probe[0] = valid[0]
            probe[1] = want[1]
            probe[2] = valid[2]
            probe[3] = want[3]
            limit(valid, probe, valid)
        }
        return view.boxFromFrame(valid[0], valid[1], valid[2], valid[3], deg, out)
    }

    private fun desired(dx: Float, dy: Float, o: FloatArray) {
        start.copyInto(o)
        val w0 = start[2] - start[0]
        val h0 = start[3] - start[1]
        val left = edges and Edge.Left != 0
        val right = edges and Edge.Right != 0
        val top = edges and Edge.Top != 0
        val bottom = edges and Edge.Bottom != 0
        if (ratio <= 0f) {
            if (left) o[0] = min(start[0] + dx, start[2] - minFrame)
            if (right) o[2] = max(start[2] + dx, start[0] + minFrame)
            if (top) o[1] = min(start[1] + dy, start[3] - minFrame)
            if (bottom) o[3] = max(start[3] + dy, start[1] + minFrame)
            clampToViewport(o)
            return
        }
        val horizontal = left || right
        val vertical = top || bottom
        var w: Float
        var h: Float
        if (horizontal && vertical) {
            val wd = w0 + if (left) -dx else dx
            val hd = h0 + if (top) -dy else dy
            // Project the finger onto the diagonal: scale = (wd·w0 + hd·h0) / (w0² + h0²).
            val s = (wd * w0 + hd * h0) / (w0 * w0 + h0 * h0)
            w = w0 * s
        } else if (horizontal) {
            w = w0 + if (left) -dx else dx
        } else {
            w = (h0 + if (top) -dy else dy) * ratio
        }
        w = max(w, minFrame * max(1f, ratio))
        h = w / ratio
        if (h < minFrame) {
            h = minFrame
            w = h * ratio
        }
        // Fit the viewport, anchored.
        val maxW = maxExtentW(left, right, horizontal, vertical, top, bottom)
        if (w > maxW) {
            w = maxW
            h = w / ratio
        }
        val maxH = maxExtentH(top, bottom, horizontal, vertical)
        if (h > maxH) {
            h = maxH
            w = h * ratio
        }
        place(o, w, h, left, right, top, bottom, horizontal, vertical)
    }

    private fun maxExtentW(
        left: Boolean,
        right: Boolean,
        horizontal: Boolean,
        vertical: Boolean,
        top: Boolean,
        bottom: Boolean,
    ): Float {
        val cx = (start[0] + start[2]) / 2f
        return when {
            left -> start[2] - vp[0]
            right -> vp[2] - start[0]
            // Vertical edge drag with a lock grows symmetrically about the centre.
            else -> 2f * min(cx - vp[0], vp[2] - cx)
        }
    }

    private fun maxExtentH(
        top: Boolean,
        bottom: Boolean,
        horizontal: Boolean,
        vertical: Boolean,
    ): Float {
        val cy = (start[1] + start[3]) / 2f
        return when {
            top && horizontal -> start[3] - vp[1]
            bottom && horizontal -> vp[3] - start[1]
            top -> start[3] - vp[1]
            bottom -> vp[3] - start[1]
            else -> 2f * min(cy - vp[1], vp[3] - cy)
        }
    }

    private fun place(
        o: FloatArray,
        w: Float,
        h: Float,
        left: Boolean,
        right: Boolean,
        top: Boolean,
        bottom: Boolean,
        horizontal: Boolean,
        vertical: Boolean,
    ) {
        val cx = (start[0] + start[2]) / 2f
        val cy = (start[1] + start[3]) / 2f
        when {
            left -> {
                o[2] = start[2]
                o[0] = start[2] - w
            }
            right -> {
                o[0] = start[0]
                o[2] = start[0] + w
            }
            else -> {
                o[0] = cx - w / 2f
                o[2] = cx + w / 2f
            }
        }
        when {
            top -> {
                o[3] = start[3]
                o[1] = start[3] - h
            }
            bottom -> {
                o[1] = start[1]
                o[3] = start[1] + h
            }
            else -> {
                o[1] = cy - h / 2f
                o[3] = cy + h / 2f
            }
        }
    }

    private fun clampToViewport(o: FloatArray) {
        o[0] = max(o[0], vp[0])
        o[1] = max(o[1], vp[1])
        o[2] = min(o[2], vp[2])
        o[3] = min(o[3], vp[3])
    }

    private fun frameFits(f: FloatArray): Boolean {
        view.boxFromFrame(f[0], f[1], f[2], f[3], deg, box)
        return CropMath.fits(box, deg, bw, bh)
    }

    /** Largest step from [from] towards [to] that keeps the crop inside the photo, into [out]. */
    private fun limit(from: FloatArray, to: FloatArray, out: FloatArray) {
        if (frameFits(to)) {
            to.copyInto(out)
            return
        }
        var lo = 0f
        var hi = 1f
        val f0 = from[0]
        val f1 = from[1]
        val f2 = from[2]
        val f3 = from[3]
        repeat(18) {
            val m = (lo + hi) / 2f
            probeLerp(f0, f1, f2, f3, to, m)
            if (frameFits(scratch)) lo = m else hi = m
        }
        probeLerp(f0, f1, f2, f3, to, lo)
        scratch.copyInto(out)
    }

    private val scratch = FloatArray(4)

    private fun probeLerp(f0: Float, f1: Float, f2: Float, f3: Float, to: FloatArray, t: Float) {
        scratch[0] = f0 + (to[0] - f0) * t
        scratch[1] = f1 + (to[1] - f1) * t
        scratch[2] = f2 + (to[2] - f2) * t
        scratch[3] = f3 + (to[3] - f3) * t
    }

    companion object {
        /**
         * Edge flags for a touch at ([x],[y]) on frame l,t,r,b with touch radius [slop]; 0 = none.
         */
        fun hitTest(x: Float, y: Float, frame: FloatArray, slop: Float): Int {
            val l = frame[0]
            val t = frame[1]
            val r = frame[2]
            val b = frame[3]
            if (x < l - slop || x > r + slop || y < t - slop || y > b + slop) return 0
            // Keep the inner area for panning even on small frames: the band never exceeds a third.
            val bandX = min(slop, (r - l) / 3f)
            val bandY = min(slop, (b - t) / 3f)
            var e = 0
            if (abs(x - l) <= bandX || (x < l)) e = e or Edge.Left
            else if (abs(x - r) <= bandX || (x > r)) e = e or Edge.Right
            if (abs(y - t) <= bandY || (y < t)) e = e or Edge.Top
            else if (abs(y - b) <= bandY || (y > b)) e = e or Edge.Bottom
            return e
        }
    }
}
