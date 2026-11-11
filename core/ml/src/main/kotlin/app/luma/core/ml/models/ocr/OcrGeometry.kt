package app.luma.core.ml.models.ocr

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** Four text-region corners in probability-map (or image) pixels, ordered TL, TR, BR, BL. */
class OcrQuad(points: FloatArray, val score: Float) {
    val points: FloatArray

    init {
        require(points.size == 8) { "quad needs four points" }
        require(points.all { it.isFinite() }) { "non-finite quad" }
        this.points = points.copyOf()
    }

    fun x(i: Int): Float = points[2 * i]

    fun y(i: Int): Float = points[2 * i + 1]
}

/** Minimum-area rotated rectangle, angle in radians, [width]/[height] along the rotated axes. */
class MinRect(
    val cx: Float,
    val cy: Float,
    val width: Float,
    val height: Float,
    val angle: Float,
) {
    val area: Float
        get() = width * height

    /** Corners in TL, TR, BR, BL order for a rectangle whose axes follow [angle]. */
    fun corners(): FloatArray {
        val ca = cos(angle)
        val sa = sin(angle)
        val hw = width / 2f
        val hh = height / 2f
        // Local corners: top-left (-hw,-hh), top-right (hw,-hh), bottom-right (hw,hh),
        // bottom-left (-hw,hh). Rotate back into world space.
        fun px(lx: Float, ly: Float) = cx + lx * ca - ly * sa
        fun py(lx: Float, ly: Float) = cy + lx * sa + ly * ca
        return floatArrayOf(
            px(-hw, -hh),
            py(-hw, -hh),
            px(hw, -hh),
            py(hw, -hh),
            px(hw, hh),
            py(hw, hh),
            px(-hw, hh),
            py(-hw, hh),
        )
    }
}

/** The width chosen for one recognition crop. */
class RecWidth(val width: Int, val compressed: Boolean)

/** Pure quad/box math shared by DB post-processing, cropping and the transport. */
object OcrGeometry {
    /**
     * Smallest exported recognizer width that covers [naturalWidth] (the line's aspect at height
     * 48, rounded up). When every head is narrower the smallest is returned with
     * [RecWidth.compressed] set: honest loss of fidelity rather than dropping the line.
     */
    fun chooseRecWidth(naturalWidth: Int, exported: List<Int>): RecWidth {
        require(exported.isNotEmpty()) { "no recognizer widths" }
        val sorted = exported.sorted()
        val natural = naturalWidth.coerceAtLeast(1)
        val fit = sorted.firstOrNull { it >= natural }
        return if (fit != null) RecWidth(fit, false) else RecWidth(sorted.last(), true)
    }

    /** Natural recognizer width for a crop of [width] x [height] at the fixed rec height. */
    fun naturalRecWidth(width: Int, height: Int, recHeight: Int): Int =
        if (height <= 0) 1 else ceil(recHeight.toDouble() * width / height).toInt().coerceAtLeast(1)

    /**
     * PaddleX min-area-rect ordering: sort the four corners by x, then assign TL/TR/BR/BL from the
     * vertical order of the left and right pairs.
     */
    fun orderQuad(points: FloatArray): FloatArray {
        require(points.size == 8) { "quad needs four points" }
        val hull = convexHull(points, points.size / 2)
        val rect = minAreaRect(if (hull.size >= 6) hull else points)
        val corners = rect.corners()
        val sorted = Array(4) { it }.sortedBy { corners[2 * it] }
        val (a, d) =
            if (corners[2 * sorted[1] + 1] > corners[2 * sorted[0] + 1]) {
                sorted[0] to sorted[1]
            } else {
                sorted[1] to sorted[0]
            }
        val (b, c) =
            if (corners[2 * sorted[3] + 1] > corners[2 * sorted[2] + 1]) {
                sorted[2] to sorted[3]
            } else {
                sorted[3] to sorted[2]
            }
        return floatArrayOf(
            corners[2 * a],
            corners[2 * a + 1],
            corners[2 * b],
            corners[2 * b + 1],
            corners[2 * c],
            corners[2 * c + 1],
            corners[2 * d],
            corners[2 * d + 1],
        )
    }

    /** Integer crop size from the longest opposite edges; null when degenerate. */
    fun cropSize(quad: FloatArray): CropSize? {
        require(quad.size == 8) { "quad needs four points" }
        fun distance(i: Int, j: Int): Float =
            hypot(quad[2 * i] - quad[2 * j], quad[2 * i + 1] - quad[2 * j + 1])
        val width = max(distance(0, 1), distance(2, 3)).toInt()
        val height = max(distance(0, 3), distance(1, 2)).toInt()
        if (width < 1 || height < 1) return null
        return CropSize(width, height, height.toFloat() / width >= TALL_ROTATION_RATIO)
    }

    class CropSize(val width: Int, val height: Int, val rotateCcw: Boolean)

    /**
     * PaddleX reading order: top-left y then x, with a within-row correction that swaps neighbours
     * less than [rowTolerance] pixels apart vertically when their x order disagrees.
     */
    fun sortReadingOrder(quads: List<OcrQuad>, rowTolerance: Float = 10f): List<OcrQuad> {
        val values =
            quads
                .sortedWith(compareBy({ it.y(0) }, { it.x(0) }))
                .toMutableList()
        for (i in 0 until values.size - 1) {
            var j = i
            while (j >= 0) {
                val current = values[j]
                val next = values[j + 1]
                if (
                    kotlin.math.abs(next.y(0) - current.y(0)) < rowTolerance &&
                        next.x(0) < current.x(0)
                ) {
                    values[j] = next
                    values[j + 1] = current
                    j--
                } else {
                    break
                }
            }
        }
        return values
    }

    /** Ray-cast point-in-polygon for a convex or concave quad. */
    fun polygonContains(quad: FloatArray, x: Float, y: Float): Boolean {
        var inside = false
        var j = 3
        for (i in 0 until 4) {
            val xi = quad[2 * i]
            val yi = quad[2 * i + 1]
            val xj = quad[2 * j]
            val yj = quad[2 * j + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Shoelace area of the quad (absolute). */
    fun polygonArea(quad: FloatArray): Float {
        var twice = 0f
        var j = 3
        for (i in 0 until 4) {
            twice += quad[2 * j] * quad[2 * i + 1] - quad[2 * i] * quad[2 * j + 1]
            j = i
        }
        return kotlin.math.abs(twice) / 2f
    }

    /** Andrew monotone chain hull of `count` x,y pairs in [points]. Returns x,y pairs. */
    fun convexHull(points: FloatArray, count: Int): FloatArray {
        if (count < 3) return FloatArray(0)
        val order = Array(count) { it }
        order.sortWith(compareBy({ points[2 * it] }, { points[2 * it + 1] }))
        fun cross(o: Int, a: Int, b: Int): Float {
            val ox = points[2 * o]
            val oy = points[2 * o + 1]
            val ax = points[2 * a] - ox
            val ay = points[2 * a + 1] - oy
            val bx = points[2 * b] - ox
            val by = points[2 * b + 1] - oy
            return ax * by - ay * bx
        }
        val hull = IntArray(count * 2 + 2)
        var k = 0
        for (index in order) {
            while (k >= 2 && cross(hull[k - 2], hull[k - 1], index) <= 0f) k--
            hull[k++] = index
        }
        val lower = k + 1
        for (j in count - 2 downTo 0) {
            val index = order[j]
            while (k >= lower && cross(hull[k - 2], hull[k - 1], index) <= 0f) k--
            hull[k++] = index
        }
        val vertices = k - 1 // the last push repeats the first vertex
        val out = FloatArray(vertices * 2)
        for (i in 0 until vertices) {
            out[2 * i] = points[2 * hull[i]]
            out[2 * i + 1] = points[2 * hull[i] + 1]
        }
        return out
    }

    /**
     * Minimum-area enclosing rectangle of a convex hull. The optimum has a side collinear with a
     * hull edge, so small hulls test every edge; large hulls use a 0.5° sweep (bounded work on a
     * full-page text blob) which is within a quarter degree — under 3 px at 640.
     */
    fun minAreaRect(hull: FloatArray): MinRect {
        val n = hull.size / 2
        if (n == 0) return MinRect(0f, 0f, 0f, 0f, 0f)
        if (n < 3) return axisAlignedRect(hull)
        val angles =
            if (n <= MAX_EXACT_EDGES) {
                FloatArray(n) { i ->
                    val j = (i + 1) % n
                    atan2(hull[2 * j + 1] - hull[2 * i + 1], hull[2 * j] - hull[2 * i])
                }
            } else {
                FloatArray(360) { (it * PI / 360.0).toFloat() }
            }
        var best = MinRect(0f, 0f, 0f, 0f, 0f)
        var bestArea = Float.MAX_VALUE
        for (angle in angles) {
            val candidate = boundsAt(hull, n, angle)
            val area = candidate.width * candidate.height
            if (area < bestArea) {
                bestArea = area
                best = candidate
            }
        }
        return best
    }

    private fun axisAlignedRect(hull: FloatArray): MinRect {
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until hull.size / 2) {
            val x = hull[2 * i]
            val y = hull[2 * i + 1]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        return MinRect(
            (minX + maxX) / 2f,
            (minY + maxY) / 2f,
            maxX - minX,
            maxY - minY,
            0f,
        )
    }

    private fun boundsAt(hull: FloatArray, count: Int, angle: Float): MinRect {
        val ca = cos(angle)
        val sa = sin(angle)
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until count) {
            val x = hull[2 * i]
            val y = hull[2 * i + 1]
            val rx = x * ca + y * sa
            val ry = -x * sa + y * ca
            if (rx < minX) minX = rx
            if (rx > maxX) maxX = rx
            if (ry < minY) minY = ry
            if (ry > maxY) maxY = ry
        }
        val cxr = (minX + maxX) / 2f
        val cyr = (minY + maxY) / 2f
        return MinRect(
            cx = cxr * ca - cyr * sa,
            cy = cxr * sa + cyr * ca,
            width = maxX - minX,
            height = maxY - minY,
            angle = angle,
        )
    }

    /** PaddleX rotates tall crops (height/width >= 1.5) counter-clockwise before recognition. */
    const val TALL_ROTATION_RATIO: Float = 1.5f

    /** Hull points above which the angle sweep replaces exhaustive edge testing. */
    private const val MAX_EXACT_EDGES = 64

    /** Crop boxes with less than this many map pixels on the short side are dropped. */
    const val MIN_CROP_SIDE: Int = 3
}
