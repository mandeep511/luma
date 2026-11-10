package app.luma.feature.editor.markup

import app.luma.feature.editor.recipe.Affine
import app.luma.feature.editor.recipe.IntSize2
import app.luma.feature.editor.recipe.MarkupNode
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Reads the source at an oriented pixel position: unpremultiplied ARGB, bilinear, edge clamped. */
fun interface PixelSampler {
    fun sample(x: Float, y: Float): Int
}

/**
 * [PixelSampler] over an ARGB array (as from `Bitmap.getPixels`) that covers part of the source.
 * [orientedToPixel] maps oriented source pixels to array pixel coordinates (pixel centres at +0.5).
 */
class IntArraySampler(
    private val pixels: IntArray,
    private val width: Int,
    private val height: Int,
    private val orientedToPixel: Affine,
) : PixelSampler {
    override fun sample(x: Float, y: Float): Int {
        val px = orientedToPixel.mapX(x, y) - 0.5f
        val py = orientedToPixel.mapY(x, y) - 0.5f
        val x0 = floor(px).toInt()
        val y0 = floor(py).toInt()
        val fx = px - x0
        val fy = py - y0
        val ax = x0.coerceIn(0, width - 1)
        val bx = (x0 + 1).coerceIn(0, width - 1)
        val ay = y0.coerceIn(0, height - 1)
        val by = (y0 + 1).coerceIn(0, height - 1)
        val c00 = pixels[ay * width + ax]
        val c10 = pixels[ay * width + bx]
        val c01 = pixels[by * width + ax]
        val c11 = pixels[by * width + bx]
        return lerpArgb(lerpArgb(c00, c10, fx), lerpArgb(c01, c11, fx), fy)
    }
}

/**
 * Pixel redactions, resolution independent. Both the preview (from the screen-sized bitmap) and the
 * export (from a region decode of the original) compute a small *patch* for each
 * [app.luma.feature.editor.recipe.RedactStyle.Pixelate] / `Blur` node with these functions and draw
 * it over the node's rectangle, so the two agree up to sampling noise:
 * - **Pixelate**: one colour per block. Blocks are at least [PIXEL_BLOCK_OF_LONG_EDGE] of the long
 *   edge (so a thin line of text never keeps a readable row of blocks) and at most an eighth of the
 *   short side. The patch is exactly blocksX × blocksY pixels, drawn without filtering.
 * - **Blur**: the rectangle resampled so the blur radius is [BLUR_PATCH_RADIUS] patch pixels, then
 *   three box passes (close to a Gaussian), drawn with bilinear filtering.
 *
 * Only pixels inside the rectangle are read, so nothing outside it bleeds in, and no source detail
 * finer than a block or the blur radius survives. Pure Kotlin; allocates the result arrays.
 */
object RedactionMath {
    const val PIXEL_BLOCK_OF_LONG_EDGE = 0.0125f
    const val PIXEL_BLOCKS_ON_SHORT_SIDE = 8f
    const val BLUR_OF_LONG_EDGE = 0.01f
    const val BLUR_OF_SHORT_SIDE = 0.08f
    const val BLUR_PATCH_RADIUS = 3
    private const val SUB = 4

    private fun longEdge(srcW: Int, srcH: Int) = max(srcW, srcH).toFloat()

    fun sidesPx(node: MarkupNode.Redact, srcW: Int, srcH: Int): Pair<Float, Float> {
        val l = longEdge(srcW, srcH)
        return node.w * l to node.h * l
    }

    /**
     * Local rectangle pixels (origin at the rectangle's top-left, axes along its sides) ->
     * oriented.
     */
    fun localToOriented(node: MarkupNode.Redact, srcW: Int, srcH: Int, out: Affine): Affine {
        val (w, h) = sidesPx(node, srcW, srcH)
        return out.reset()
            .postTranslate(-w / 2f, -h / 2f)
            .postRotate(node.rotation)
            .postTranslate(node.cx * srcW, node.cy * srcH)
    }

    /** Oriented-pixel bounding box of the rotated rectangle, into [out] as l, t, r, b. */
    fun bounds(node: MarkupNode.Redact, srcW: Int, srcH: Int, out: FloatArray): FloatArray {
        val (w, h) = sidesPx(node, srcW, srcH)
        val m = localToOriented(node, srcW, srcH, Affine())
        var l = Float.MAX_VALUE
        var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE
        var b = -Float.MAX_VALUE
        for (i in 0..3) {
            val u = if (i % 2 == 0) 0f else w
            val v = if (i < 2) 0f else h
            val x = m.mapX(u, v)
            val y = m.mapY(u, v)
            l = min(l, x)
            t = min(t, y)
            r = max(r, x)
            b = max(b, y)
        }
        out[0] = l
        out[1] = t
        out[2] = r
        out[3] = b
        return out
    }

    fun blockPx(node: MarkupNode.Redact, srcW: Int, srcH: Int): Float {
        val (w, h) = sidesPx(node, srcW, srcH)
        return max(
                longEdge(srcW, srcH) * PIXEL_BLOCK_OF_LONG_EDGE,
                min(w, h) / PIXEL_BLOCKS_ON_SHORT_SIDE,
            )
            .coerceAtLeast(1e-3f)
    }

    fun pixelateGrid(node: MarkupNode.Redact, srcW: Int, srcH: Int): IntSize2 {
        val (w, h) = sidesPx(node, srcW, srcH)
        val b = blockPx(node, srcW, srcH)
        return IntSize2(max(1, (w / b).roundToInt()), max(1, (h / b).roundToInt()))
    }

    fun blurRadiusPx(node: MarkupNode.Redact, srcW: Int, srcH: Int): Float {
        val (w, h) = sidesPx(node, srcW, srcH)
        return max(longEdge(srcW, srcH) * BLUR_OF_LONG_EDGE, min(w, h) * BLUR_OF_SHORT_SIDE)
            .coerceAtLeast(1e-3f)
    }

    fun blurPatchSize(node: MarkupNode.Redact, srcW: Int, srcH: Int): IntSize2 {
        val (w, h) = sidesPx(node, srcW, srcH)
        val scale = BLUR_PATCH_RADIUS / blurRadiusPx(node, srcW, srcH)
        return IntSize2(max(2, ceil(w * scale).toInt()), max(2, ceil(h * scale).toInt()))
    }

    /**
     * Source pixels per oriented pixel the sampler should provide (at most 1): enough for a few
     * samples per block or blur radius, so a region decode can use a coarse sample size.
     */
    fun samplingDensity(node: MarkupNode.Redact, srcW: Int, srcH: Int, pixelate: Boolean): Float {
        val d =
            if (pixelate) 2f * SUB / blockPx(node, srcW, srcH)
            else 2f * BLUR_PATCH_RADIUS / blurRadiusPx(node, srcW, srcH)
        return d.coerceIn(1e-4f, 1f)
    }

    /** Block colours, row-major, [pixelateGrid] wide. */
    fun pixelate(node: MarkupNode.Redact, srcW: Int, srcH: Int, sampler: PixelSampler): IntArray {
        val grid = pixelateGrid(node, srcW, srcH)
        val (w, h) = sidesPx(node, srcW, srcH)
        val m = localToOriented(node, srcW, srcH, Affine())
        val cw = w / grid.width
        val ch = h / grid.height
        val out = IntArray(grid.width * grid.height)
        for (j in 0 until grid.height) {
            for (i in 0 until grid.width) {
                var r = 0
                var g = 0
                var b = 0
                for (sj in 0 until SUB) {
                    val v = (j + (sj + 0.5f) / SUB) * ch
                    for (si in 0 until SUB) {
                        val u = (i + (si + 0.5f) / SUB) * cw
                        val c = sampler.sample(m.mapX(u, v), m.mapY(u, v))
                        r += (c shr 16) and 0xFF
                        g += (c shr 8) and 0xFF
                        b += c and 0xFF
                    }
                }
                val n = SUB * SUB
                out[j * grid.width + i] =
                    (0xFF shl 24) or
                        ((r + n / 2) / n shl 16) or
                        ((g + n / 2) / n shl 8) or
                        ((b + n / 2) / n)
            }
        }
        return out
    }

    /** Blurred patch, row-major, [blurPatchSize] wide. */
    fun blur(node: MarkupNode.Redact, srcW: Int, srcH: Int, sampler: PixelSampler): IntArray {
        val size = blurPatchSize(node, srcW, srcH)
        val pw = size.width
        val ph = size.height
        val (w, h) = sidesPx(node, srcW, srcH)
        val m = localToOriented(node, srcW, srcH, Affine())
        val px = IntArray(pw * ph)
        for (j in 0 until ph) {
            val v = (j + 0.5f) * h / ph
            for (i in 0 until pw) {
                val u = (i + 0.5f) * w / pw
                px[j * pw + i] = sampler.sample(m.mapX(u, v), m.mapY(u, v)) or (0xFF shl 24)
            }
        }
        val tmp = IntArray(px.size)
        repeat(3) {
            boxBlur(px, tmp, pw, ph, BLUR_PATCH_RADIUS, horizontal = true)
            boxBlur(tmp, px, pw, ph, BLUR_PATCH_RADIUS, horizontal = false)
        }
        return px
    }

    /** One separable box pass with clamped edges, [src] -> [dst]. */
    private fun boxBlur(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val n = 2 * r + 1
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        for (line in 0 until lines) {
            fun at(k: Int): Int {
                val kk = k.coerceIn(0, len - 1)
                return if (horizontal) src[line * w + kk] else src[kk * w + line]
            }
            var sr = 0
            var sg = 0
            var sb = 0
            for (k in -r..r) {
                val c = at(k)
                sr += (c shr 16) and 0xFF
                sg += (c shr 8) and 0xFF
                sb += c and 0xFF
            }
            for (k in 0 until len) {
                val idx = if (horizontal) line * w + k else k * w + line
                dst[idx] =
                    (0xFF shl 24) or
                        ((sr + n / 2) / n shl 16) or
                        ((sg + n / 2) / n shl 8) or
                        ((sb + n / 2) / n)
                val add = at(k + r + 1)
                val sub = at(k - r)
                sr += ((add shr 16) and 0xFF) - ((sub shr 16) and 0xFF)
                sg += ((add shr 8) and 0xFF) - ((sub shr 8) and 0xFF)
                sb += (add and 0xFF) - (sub and 0xFF)
            }
        }
    }
}

internal fun lerpArgb(a: Int, b: Int, t: Float): Int {
    if (t <= 0f) return a
    if (t >= 1f) return b
    fun ch(shift: Int): Int {
        val x = (a shr shift) and 0xFF
        val y = (b shr shift) and 0xFF
        return (x + (y - x) * t + 0.5f).toInt().coerceIn(0, 255)
    }
    return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}
