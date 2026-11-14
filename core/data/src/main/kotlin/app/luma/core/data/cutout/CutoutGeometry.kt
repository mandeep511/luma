package app.luma.core.data.cutout

import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure geometry for the two viewer overlays. No Android types and no allocation in the hot path:
 * every call takes the alpha bytes or a caller-owned `FloatArray` and returns primitives or a small
 * immutable value.
 *
 * Coordinates are normalized to the *displayed* (EXIF-oriented) image, the same space the ML
 * runtime works in: `ImageSource.decode` applies orientation before preprocessing, and the viewer's
 * fit rect uses [app.luma.core.model.MediaItem]'s oriented size. So a box or point from the runtime
 * maps to the photo box with one affine step, independent of orientation. [orientedBox] exists for
 * sources that still report raw-pixel boxes.
 */
object CutoutGeometry {
    const val DEFAULT_THRESHOLD: Int = 128

    /** Alpha is a full-resolution mask; tracing at this side keeps one trace well under a frame. */
    const val TRACE_SIDE: Int = 192

    /**
     * Foreground share of the whole frame (0..1). Used to reject a mask that selected the entire
     * photo or a few stray pixels before anything is shown.
     */
    fun coverage(
        alpha: ByteArray,
        width: Int,
        height: Int,
        threshold: Int = DEFAULT_THRESHOLD,
    ): Float {
        if (width <= 0 || height <= 0 || alpha.size < width * height) return 0f
        var count = 0
        val n = width * height
        for (i in 0 until n) if ((alpha[i].toInt() and 0xff) >= threshold) count++
        return count.toFloat() / n
    }

    /** Tight bounding box of foreground pixels, or null when nothing passes [threshold]. */
    fun boundingBox(
        alpha: ByteArray,
        width: Int,
        height: Int,
        threshold: Int = DEFAULT_THRESHOLD,
    ): NormBox? {
        if (width <= 0 || height <= 0 || alpha.size < width * height) return null
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if ((alpha[row + x].toInt() and 0xff) >= threshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return NormBox(
            left = minX.toFloat() / width,
            top = minY.toFloat() / height,
            right = (maxX + 1).toFloat() / width,
            bottom = (maxY + 1).toFloat() / height,
        )
    }

    /** True when the normalized point lands on foreground. Out-of-frame points are false. */
    fun contains(
        alpha: ByteArray,
        width: Int,
        height: Int,
        point: NormPoint,
        threshold: Int = DEFAULT_THRESHOLD,
    ): Boolean {
        if (point.x !in 0f..1f || point.y !in 0f..1f) return false
        if (width <= 0 || height <= 0 || alpha.size < width * height) return false
        val x = (point.x * width).toInt().coerceIn(0, width - 1)
        val y = (point.y * height).toInt().coerceIn(0, height - 1)
        return (alpha[y * width + x].toInt() and 0xff) >= threshold
    }

    /**
     * The outer contour of the largest foreground region as a closed normalized polyline
     * `[x0,y0,x1,y1,...]`, with at most [MAX_POINTS] pairs. Empty when there is no foreground.
     *
     * Marching squares over a bounded downsample, then one Chaikin pass and Douglas–Peucker. The
     * result is a quiet outline: the draw side rounds the joins, so a 4dp stroke reads as a pencil
     * line rather than a pixel trace.
     */
    fun contour(
        alpha: ByteArray,
        width: Int,
        height: Int,
        threshold: Int = DEFAULT_THRESHOLD,
    ): FloatArray {
        if (width <= 1 || height <= 1 || alpha.size < width * height) return FloatArray(0)
        val step = max(1, max(width, height) / TRACE_SIDE)
        val gw = max(2, width / step)
        val gh = max(2, height / step)
        val mask = BooleanArray(gw * gh)
        for (y in 0 until gh) {
            val sy = min((height - 1).toFloat(), (y + 0.5f) * height / gh)
            for (x in 0 until gw) {
                val sx = min((width - 1).toFloat(), (x + 0.5f) * width / gw)
                mask[y * gw + x] =
                    (alpha[sy.toInt() * width + sx.toInt()].toInt() and 0xff) >= threshold
            }
        }
        val loop = longestLoop(marchingSquares(mask, gw, gh))
        if (loop.size < 3) return FloatArray(0)
        val smoothed = chaikin(loop, gw, gh)
        val simplified = simplify(smoothed, gw, gh)
        val out = FloatArray(simplified.size * 2)
        for (i in simplified.indices) {
            val p = simplified[i]
            out[i * 2] = (p[0] / gw).coerceIn(0f, 1f)
            out[i * 2 + 1] = (p[1] / gh).coerceIn(0f, 1f)
        }
        return out
    }

    /**
     * Maps a screen point to normalized photo coordinates through the fit rect and the viewer's
     * zoom/pan transform. Mirrors `ZoomMath`: the photo box is scaled about its centre, then
     * translated. Writes `[x, y]` into [out]; false when outside the photo.
     */
    fun imagePoint(
        screenX: Float,
        screenY: Float,
        fitLeft: Float,
        fitTop: Float,
        fitWidth: Float,
        fitHeight: Float,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        out: FloatArray,
    ): Boolean {
        if (fitWidth <= 0f || fitHeight <= 0f || scale <= 0f) return false
        val cx = fitLeft + fitWidth / 2f + offsetX
        val cy = fitTop + fitHeight / 2f + offsetY
        val nx = (screenX - cx) / (fitWidth * scale) + 0.5f
        val ny = (screenY - cy) / (fitHeight * scale) + 0.5f
        out[0] = nx
        out[1] = ny
        return nx in 0f..1f && ny in 0f..1f
    }

    /**
     * Screen rect of a normalized box, through the same fit/zoom transform as [imagePoint]. Writes
     * `[left, top, right, bottom]` into [out].
     */
    fun screenRect(
        box: NormBox,
        fitLeft: Float,
        fitTop: Float,
        fitWidth: Float,
        fitHeight: Float,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        out: FloatArray,
    ) {
        val cx = fitLeft + fitWidth / 2f + offsetX
        val cy = fitTop + fitHeight / 2f + offsetY
        val w = fitWidth * scale
        val h = fitHeight * scale
        out[0] = cx + (box.left - 0.5f) * w
        out[1] = cy + (box.top - 0.5f) * h
        out[2] = cx + (box.right - 0.5f) * w
        out[3] = cy + (box.bottom - 0.5f) * h
    }

    /**
     * Maps a box reported in raw (stored) pixels to displayed coordinates for [orientationDegrees]
     * (EXIF 1/3/6/8). Identity for 0. The runtime and the viewer both work in displayed space; this
     * is for evidence that can only report raw boxes (for example a future RAW path).
     */
    fun orientedBox(box: NormBox, orientationDegrees: Int): NormBox =
        when (normalizeDegrees(orientationDegrees)) {
            90 ->
                NormBox(
                    left = 1f - box.bottom,
                    top = box.left,
                    right = 1f - box.top,
                    bottom = box.right,
                )
            180 -> NormBox(1f - box.right, 1f - box.bottom, 1f - box.left, 1f - box.top)
            270 ->
                NormBox(
                    left = box.top,
                    top = 1f - box.right,
                    right = box.bottom,
                    bottom = 1f - box.left,
                )
            else -> box
        }

    /** Same rotation for one point. */
    fun orientedPoint(point: NormPoint, orientationDegrees: Int): NormPoint =
        when (normalizeDegrees(orientationDegrees)) {
            90 -> NormPoint(1f - point.y, point.x)
            180 -> NormPoint(1f - point.x, 1f - point.y)
            270 -> NormPoint(point.y, 1f - point.x)
            else -> point
        }

    fun normalizeDegrees(degrees: Int): Int {
        val d = ((degrees % 360) + 360) % 360
        return (d / 90) * 90
    }

    // ---------------------------------------------------------------- marching squares

    /**
     * One cell's boundary segments as edge-midpoint pairs. Edge points are in doubled grid
     * coordinates so they are exact integers: T=(2x+1,2y), R=(2x+2,2y+1), B=(2x+1,2y+2),
     * L=(2x,2y+1).
     */
    private fun marchingSquares(mask: BooleanArray, gw: Int, gh: Int): List<IntArray> {
        val segments = ArrayList<IntArray>(gw + gh)
        fun at(x: Int, y: Int): Boolean = x in 0 until gw && y in 0 until gh && mask[y * gw + x]
        for (y in 0 until gh) {
            for (x in 0 until gw) {
                val bits =
                    (if (at(x, y)) 1 else 0) or
                        (if (at(x + 1, y)) 2 else 0) or
                        (if (at(x + 1, y + 1)) 4 else 0) or
                        (if (at(x, y + 1)) 8 else 0)
                if (bits == 0 || bits == 15) continue
                val t = intArrayOf(2 * x + 1, 2 * y)
                val r = intArrayOf(2 * x + 2, 2 * y + 1)
                val b = intArrayOf(2 * x + 1, 2 * y + 2)
                val l = intArrayOf(2 * x, 2 * y + 1)
                fun add(a: IntArray, c: IntArray) {
                    segments += intArrayOf(a[0], a[1], c[0], c[1])
                }
                when (bits) {
                    1 -> add(l, t)
                    2 -> add(t, r)
                    3 -> add(l, r)
                    4 -> add(r, b)
                    5 -> {
                        add(l, t)
                        add(r, b)
                    }
                    6 -> add(t, b)
                    7 -> add(l, b)
                    8 -> add(t, l)
                    9 -> add(t, b)
                    10 -> {
                        add(t, r)
                        add(l, b)
                    }
                    11 -> add(r, b)
                    12 -> add(l, r)
                    13 -> add(t, r)
                    14 -> add(l, t)
                }
            }
        }
        return segments
    }

    /**
     * Chains segments into loops and returns the loop with the most points (the subject outline).
     */
    private fun longestLoop(segments: List<IntArray>): List<FloatArray> {
        if (segments.isEmpty()) return emptyList()
        val byPoint = HashMap<Long, MutableList<Int>>(segments.size * 2)
        for (i in segments.indices) {
            byPoint.getOrPut(key(segments[i][0], segments[i][1])) { ArrayList(2) } += i
            byPoint.getOrPut(key(segments[i][2], segments[i][3])) { ArrayList(2) } += i
        }
        val used = BooleanArray(segments.size)
        var best: List<FloatArray> = emptyList()
        for (i in segments.indices) {
            if (used[i]) continue
            val loop = ArrayList<FloatArray>()
            var segment = i
            var fromX = segments[i][0]
            var fromY = segments[i][1]
            while (!used[segment]) {
                used[segment] = true
                loop += floatArrayOf(fromX / 2f, fromY / 2f)
                val s = segments[segment]
                val nextX = if (s[0] == fromX && s[1] == fromY) s[2] else s[0]
                val nextY = if (s[0] == fromX && s[1] == fromY) s[3] else s[1]
                val candidates = byPoint[key(nextX, nextY)] ?: break
                var next = -1
                for (c in candidates) {
                    if (!used[c]) {
                        next = c
                        break
                    }
                }
                if (next < 0) break
                fromX = nextX
                fromY = nextY
                segment = next
            }
            if (loop.size > best.size) best = loop
        }
        return best
    }

    private fun key(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)

    /** One closed corner-cutting pass; keeps the outline from reading as a staircase. */
    private fun chaikin(points: List<FloatArray>, gw: Int, gh: Int): List<FloatArray> {
        if (points.size < 3) return points
        val out = ArrayList<FloatArray>(points.size * 2)
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            out += floatArrayOf(a[0] * 0.75f + b[0] * 0.25f, a[1] * 0.75f + b[1] * 0.25f)
            out += floatArrayOf(a[0] * 0.25f + b[0] * 0.75f, a[1] * 0.25f + b[1] * 0.75f)
        }
        return out
    }

    /** Douglas–Peucker on the open chain, then a budget cut if a noisy mask produced too much. */
    private fun simplify(points: List<FloatArray>, gw: Int, gh: Int): List<FloatArray> {
        if (points.size <= 4) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.size - 1] = true
        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, points.size - 1))
        val tolerance = max(0.75f, max(gw, gh) / 240f)
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            if (b <= a + 1) continue
            var far = -1
            var farD = 0f
            for (i in a + 1 until b) {
                val d = distanceToSegment(points[i], points[a], points[b])
                if (d > farD) {
                    farD = d
                    far = i
                }
            }
            if (farD > tolerance && far > 0) {
                keep[far] = true
                stack.addLast(intArrayOf(a, far))
                stack.addLast(intArrayOf(far, b))
            }
        }
        val out = ArrayList<FloatArray>(points.size / 2)
        for (i in points.indices) if (keep[i]) out += points[i]
        if (out.size <= MAX_POINTS) return out
        val stride = (out.size + MAX_POINTS - 1) / MAX_POINTS
        val sampled = ArrayList<FloatArray>(MAX_POINTS)
        var i = 0
        while (i < out.size - 1 && sampled.size < MAX_POINTS - 1) {
            sampled += out[i]
            i += stride
        }
        sampled += out.last()
        return sampled
    }

    private fun distanceToSegment(p: FloatArray, a: FloatArray, b: FloatArray): Float {
        val dx = b[0] - a[0]
        val dy = b[1] - a[1]
        val len = dx * dx + dy * dy
        if (len <= 1e-6f) return abs(p[0] - a[0]) + abs(p[1] - a[1])
        val t = (((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / len).coerceIn(0f, 1f)
        val x = a[0] + t * dx
        val y = a[1] + t * dy
        return max(abs(p[0] - x), abs(p[1] - y))
    }

    /** Bounded contour budget: enough for hair and straps, small enough for one Path. */
    const val MAX_POINTS: Int = 360
}
