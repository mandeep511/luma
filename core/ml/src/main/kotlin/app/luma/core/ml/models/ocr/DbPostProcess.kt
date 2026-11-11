package app.luma.core.ml.models.ocr

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * PP-OCRv6 DB thresholds (model card and `inference.yml` on the pinned revision). Detection input
 * is a square 640 probability map; these are the values the conversion was validated with, so they
 * are not tunables of convenience.
 */
data class DbParams(
    val threshold: Float = 0.2f,
    val boxThreshold: Float = 0.45f,
    val unclipRatio: Float = 1.4f,
    val maxCandidates: Int = 3000,
    val minSize: Int = 3,
)

/**
 * DB post-processing without OpenCV: 8-connected components over the thresholded probability map,
 * minimum-area rectangle per component, mean-probability box score, analytic rectangle expansion
 * (`distance = area * ratio / perimeter`, the same arithmetic PaddleOCR uses) and a final
 * minimum-short-side filter. Everything is in probability-map pixels.
 *
 * Approximations, stated honestly: contour ordering follows `findContours` semantics but not its
 * exact vertex sequence, and the box score rasterises the polygon at pixel centres instead of
 * `fillPoly`'s integer raster. Both only move a box score by a pixel and are covered by the
 * geometry tests, not by a claim of bit-exact parity with the reference implementation.
 */
object DbPostProcess {
    fun detect(
        probabilities: FloatArray,
        width: Int,
        height: Int,
        params: DbParams = DbParams(),
    ): List<OcrQuad> {
        require(width > 0 && height > 0) { "empty probability map" }
        val pixels = width * height
        require(probabilities.size >= pixels) { "probability map too small" }
        val mask = BooleanArray(pixels)
        for (i in 0 until pixels) {
            val p = probabilities[i]
            if (p.isFinite() && p > params.threshold) mask[i] = true
        }
        val seen = BooleanArray(pixels)
        val stack = IntArray(pixels)
        val component = IntArray(pixels)
        val out = ArrayList<OcrQuad>()
        for (start in 0 until pixels) {
            if (!mask[start] || seen[start]) continue
            var top = 0
            var count = 0
            stack[top++] = start
            seen[start] = true
            while (top > 0) {
                val p = stack[--top]
                component[count++] = p
                val x = p % width
                val y = p / width
                val x0 = if (x > 0) x - 1 else x
                val x1 = if (x < width - 1) x + 1 else x
                val y0 = if (y > 0) y - 1 else y
                val y1 = if (y < height - 1) y + 1 else y
                for (yy in y0..y1) {
                    val row = yy * width
                    for (xx in x0..x1) {
                        val q = row + xx
                        if (mask[q] && !seen[q]) {
                            seen[q] = true
                            stack[top++] = q
                        }
                    }
                }
            }
            val quad = quadOf(component, count, probabilities, width, height, params) ?: continue
            out += quad
            if (out.size >= params.maxCandidates) break
        }
        return out
    }

    private fun quadOf(
        pixels: IntArray,
        count: Int,
        probabilities: FloatArray,
        width: Int,
        height: Int,
        params: DbParams,
    ): OcrQuad? {
        if (count < params.minSize * params.minSize) return null
        // Bound hull work on a full-page blob: a uniform sample keeps corners within a pixel.
        val stride = if (count > MAX_HULL_INPUT) count / MAX_HULL_INPUT + 1 else 1
        val sampled = (count + stride - 1) / stride
        if (sampled < 3) return null
        val points = FloatArray(sampled * 2)
        var k = 0
        var i = 0
        while (i < count) {
            val p = pixels[i]
            points[k++] = (p % width).toFloat()
            points[k++] = (p / width).toFloat()
            i += stride
        }
        val hull = OcrGeometry.convexHull(points, sampled)
        if (hull.size < 6) return null
        val rect = OcrGeometry.minAreaRect(hull)
        if (min(rect.width, rect.height) < params.minSize) return null
        val corners = rect.corners()
        val score = boxScore(probabilities, width, height, corners)
        if (score < params.boxThreshold) return null
        val perimeter = 2f * (rect.width + rect.height)
        if (perimeter <= 0f) return null
        val distance = rect.area * params.unclipRatio / perimeter
        val grown =
            MinRect(
                rect.cx,
                rect.cy,
                rect.width + 2f * distance,
                rect.height + 2f * distance,
                rect.angle,
            )
        if (min(grown.width, grown.height) < params.minSize + 2) return null
        return OcrQuad(OcrGeometry.orderQuad(grown.corners()), score)
    }

    /**
     * Mean probability inside the quad, evaluated at pixel centres over the quad's bounding box
     * (`box_score_fast`).
     */
    fun boxScore(
        probabilities: FloatArray,
        width: Int,
        height: Int,
        corners: FloatArray,
    ): Float {
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until 4) {
            val x = corners[2 * i]
            val y = corners[2 * i + 1]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        val x0 = max(0, floor(minX).toInt())
        val x1 = min(width, ceil(maxX).toInt() + 1)
        val y0 = max(0, floor(minY).toInt())
        val y1 = min(height, ceil(maxY).toInt() + 1)
        var sum = 0.0
        var inside = 0
        for (y in y0 until y1) {
            val row = y * width
            for (x in x0 until x1) {
                if (OcrGeometry.polygonContains(corners, x + 0.5f, y + 0.5f)) {
                    sum += probabilities[row + x]
                    inside++
                }
            }
        }
        return if (inside == 0) 0f else (sum / inside).toFloat()
    }

    /** Uniform sample cap for the hull of one component. */
    private const val MAX_HULL_INPUT = 4096
}
