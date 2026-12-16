package app.luma.feature.editor.adjust

import android.graphics.Bitmap
import android.graphics.Matrix
import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.Adjustments
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The single definition of the per-pixel adjustment. [AdjustShader] mirrors it line for line (same
 * constants, same order); change both together.
 *
 * Params are indexed by [AdjustParam.ordinal], each -1..1 with 0 neutral.
 *
 * ## Fixed order (do not reorder; recipes depend on it)
 * 1. Decode sRGB -> linear (centre sample, plus 4 neighbours when sharpness != 0).
 * 2. Sharpness: unsharp mask from the 4 neighbours one output pixel away, in linear light. `c +=
 *    amt * (c - avg4)`, amt = s * [SHARPEN_GAIN] for s > 0, s for s < 0 (softens to avg4).
 * 3. Exposure: `c *= 2^(s * [EXPOSURE_STOPS])`, linear.
 * 4. White balance, linear multipliers: R *= 1 + w*[WARMTH_GAIN], B *= 1 - w*[WARMTH_GAIN], G *=
 *    1 - t*[TINT_GAIN] (positive tint = magenta).
 * 5. Clamp 0..1 and encode linear -> sRGB. Everything below is perceptual (encoded) space.
 * 6. Contrast, per channel S-curve around mid grey 0.5: `x + c * (smooth(x) - x)` with smooth(x) =
 *    x*x*(3-2x). Fixes 0, 0.5 and 1; monotonic for c in -1..1.
 * 7. Highlights / shadows / whites / blacks, luma-weighted (Rec.709 luma L of the encoded values):
 *    `rgb += [TONE_GAIN] * (sh * sMask(L) + hi * hMask(L))
 *     + [WHITES_GAIN] * wh * wMask(L) + [BLACKS_GAIN] * bl * bMask(L)` with
 *    sMask = smoothstep(0, 0.12, L) * (1 - smoothstep(0.12, 0.6, L)) (black stays black),
 *    hMask = smoothstep(0.4, 1, L), wMask = smoothstep(0.6, 1, L) (the top only, narrower than
 *    highlights) and bMask = 1 - smoothstep(0, 0.22, L) (the toe only, so it can lift or crush a
 *    true black). Highlights/Shadows move a broad band; Whites/Blacks move an endpoint.
 * 8. Saturation and vibrance around L: `rgb = L + (rgb - L) * k`, k = (1 + sat) * (1 + vib * (1 -
 *    S) * skin), S = max - min (existing saturation), skin = 1 - [SKIN_PROTECT] * clamp((r-g)*4) *
 *    clamp((g-b)*4) (warm skin-like hues move less).
 * 9. Vignette, radial from the crop frame centre in frame-normalized coordinates: d = (p - centre)
 *    / halfSize, r = length(d), f = smoothstep([VIG_INNER], [VIG_OUTER], r); v > 0 darkens toward
 *    black by v*[VIG_DARK]*f, v < 0 lightens toward white by -v*[VIG_LIGHT]*f. p is the pixel
 *    centre mapped by [AdjustFrameMapping] (bitmap/source px -> output/canvas px).
 * 10. Clamp and quantize (round to nearest of 255 steps).
 *
 * Alpha passes through; colour is processed unpremultiplied (CPU ints are unpremultiplied; the
 * shader unpremultiplies its sample).
 */
object AdjustMath {
    const val EXPOSURE_STOPS = 2f
    const val SHARPEN_GAIN = 1.5f
    const val WARMTH_GAIN = 0.25f
    const val TINT_GAIN = 0.2f
    const val TONE_GAIN = 0.25f
    const val WHITES_GAIN = 0.3f
    const val BLACKS_GAIN = 0.3f
    const val SKIN_PROTECT = 0.5f
    const val VIG_INNER = 0.35f
    const val VIG_OUTER = 1.35f
    const val VIG_DARK = 0.8f
    const val VIG_LIGHT = 0.6f
    const val LUMA_R = 0.2126f
    const val LUMA_G = 0.7152f
    const val LUMA_B = 0.0722f

    private const val ENCODE_SIZE = 4096

    /** 8-bit sRGB -> linear, exact formula per entry. */
    private val decodeLut = FloatArray(256) { srgbToLinear(it / 255f) }

    /** Linear 0..1 -> sRGB 0..1, sampled at ENCODE_SIZE+1 points and lerped (error << 1 LSB). */
    private val encodeLut = FloatArray(ENCODE_SIZE + 1) { linearToSrgb(it / ENCODE_SIZE.toFloat()) }

    fun srgbToLinear(x: Float): Float =
        if (x <= 0.04045f) x / 12.92f else ((x + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()

    fun linearToSrgb(x: Float): Float =
        if (x <= 0.0031308f) x * 12.92f else (1.055 * x.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()

    fun isNeutral(params: FloatArray): Boolean {
        for (i in 0 until Adjustments.Count) if (params[i] != 0f) return false
        return true
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun encode(lin: Float): Float {
        val x = if (lin <= 0f) 0f else if (lin >= 1f) 1f else lin
        val f = x * ENCODE_SIZE
        val i = f.toInt().coerceAtMost(ENCODE_SIZE - 1)
        val t = f - i
        return encodeLut[i] + (encodeLut[i + 1] - encodeLut[i]) * t
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun contrast(x: Float, c: Float): Float = x + c * (x * x * (3f - 2f * x) - x)

    // At most 2 * 0.08 * 4 * 1.5 slope change, so even opposing points stay monotone.
    internal const val CURVE_GAIN = 0.08f
    internal const val HUE_GAIN = 0.5f // 30 degrees in sixty-degree sectors
    internal const val LIGHTNESS_GAIN = 0.25f

    internal fun curveDelta(x: Float, low: Float, mid: Float, high: Float): Float {
        val t = x.coerceIn(0f, 1f) * 4f
        return CURVE_GAIN *
            when {
                t < 1f -> low * smoothstep(0f, 1f, t)
                t < 2f -> low + (mid - low) * smoothstep(1f, 2f, t)
                t < 3f -> mid + (high - mid) * smoothstep(2f, 3f, t)
                else -> high * (1f - smoothstep(3f, 4f, t))
            }
    }

    internal fun mixerActive(params: FloatArray): Boolean {
        for (i in AdjustParam.RedHue.ordinal..AdjustParam.MagentaLightness.ordinal) {
            if (params[i] != 0f) return true
        }
        return false
    }

    private fun hueChannel(hue: Float): Float {
        val t = if (hue >= 6f) hue - 6f else hue
        return (kotlin.math.abs(t - 3f) - 1f).coerceIn(0f, 1f)
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun quantize(x: Float): Int {
        val v = (x * 255f + 0.5f).toInt()
        return if (v < 0) 0 else if (v > 255) 255 else v
    }

    /**
     * Processes rows [y0, y1) of an image [width] x [imageHeight] whose rows
     * [inFirstRow, inFirstRow + inRows) are held in [input] (ARGB ints, unpremultiplied). Writes
     * [out] from index [outOffset], row-major. Neighbour rows are clamped to the image and to the
     * rows present in [input]. Allocates nothing.
     */
    fun processRows(
        input: IntArray,
        inFirstRow: Int,
        inRows: Int,
        width: Int,
        imageHeight: Int,
        y0: Int,
        y1: Int,
        out: IntArray,
        outOffset: Int,
        params: FloatArray,
        map: AdjustFrameMapping,
    ) {
        val sharp = params[AdjustParam.Sharpness.ordinal]
        val sharpAmt = if (sharp > 0f) sharp * SHARPEN_GAIN else sharp
        val expMul = 2f.pow(params[AdjustParam.Exposure.ordinal] * EXPOSURE_STOPS)
        val warm = params[AdjustParam.Warmth.ordinal]
        val tint = params[AdjustParam.Tint.ordinal]
        val rMul = expMul * (1f + warm * WARMTH_GAIN)
        val gMul = expMul * (1f - tint * TINT_GAIN)
        val bMul = expMul * (1f - warm * WARMTH_GAIN)
        val con = params[AdjustParam.Contrast.ordinal]
        val hi = params[AdjustParam.Highlights.ordinal]
        val sh = params[AdjustParam.Shadows.ordinal]
        val wh = params[AdjustParam.Whites.ordinal]
        val bl = params[AdjustParam.Blacks.ordinal]
        val sat1 = 1f + params[AdjustParam.Saturation.ordinal]
        val vib = params[AdjustParam.Vibrance.ordinal]
        val low = params[AdjustParam.CurveLow.ordinal]
        val mid = params[AdjustParam.CurveMid.ordinal]
        val high = params[AdjustParam.CurveHigh.ordinal]
        val curve = low != 0f || mid != 0f || high != 0f
        val mixer = mixerActive(params)
        val firstBand = AdjustParam.RedHue.ordinal
        val vig = params[AdjustParam.Vignette.ordinal]
        val vigTarget = if (vig > 0f) 0f else 1f
        val vigAmt = if (vig > 0f) vig * VIG_DARK else -vig * VIG_LIGHT
        val fcx = (map.frameLeft + map.frameRight) * 0.5f
        val fcy = (map.frameTop + map.frameBottom) * 0.5f
        val fhw = max((map.frameRight - map.frameLeft) * 0.5f, 1e-3f)
        val fhh = max((map.frameBottom - map.frameTop) * 0.5f, 1e-3f)
        val inLast = inFirstRow + inRows - 1
        val lut = decodeLut
        var o = outOffset
        for (y in y0 until y1) {
            val row = (y - inFirstRow) * width
            val up = (max(max(y - 1, 0), inFirstRow) - inFirstRow) * width
            val dn = (min(min(y + 1, imageHeight - 1), inLast) - inFirstRow) * width
            for (x in 0 until width) {
                val px = input[row + x]
                var r = lut[(px shr 16) and 0xFF]
                var g = lut[(px shr 8) and 0xFF]
                var b = lut[px and 0xFF]
                // 2. sharpness (linear)
                if (sharpAmt != 0f) {
                    val l = input[row + max(x - 1, 0)]
                    val rt = input[row + min(x + 1, width - 1)]
                    val u = input[up + x]
                    val d = input[dn + x]
                    val ar =
                        (lut[(l shr 16) and 0xFF] +
                            lut[(rt shr 16) and 0xFF] +
                            lut[(u shr 16) and 0xFF] +
                            lut[(d shr 16) and 0xFF]) * 0.25f
                    val ag =
                        (lut[(l shr 8) and 0xFF] +
                            lut[(rt shr 8) and 0xFF] +
                            lut[(u shr 8) and 0xFF] +
                            lut[(d shr 8) and 0xFF]) * 0.25f
                    val ab =
                        (lut[l and 0xFF] + lut[rt and 0xFF] + lut[u and 0xFF] + lut[d and 0xFF]) *
                            0.25f
                    r += sharpAmt * (r - ar)
                    g += sharpAmt * (g - ag)
                    b += sharpAmt * (b - ab)
                }
                // 3-4. exposure and white balance (linear); 5. encode
                r = encode(r * rMul)
                g = encode(g * gMul)
                b = encode(b * bMul)
                // 6. contrast
                if (con != 0f) {
                    r = contrast(r, con)
                    g = contrast(g, con)
                    b = contrast(b, con)
                }
                // 7. highlights / shadows / whites / blacks
                if (hi != 0f || sh != 0f || wh != 0f || bl != 0f) {
                    val lum = LUMA_R * r + LUMA_G * g + LUMA_B * b
                    val sMask = smoothstep(0f, 0.12f, lum) * (1f - smoothstep(0.12f, 0.6f, lum))
                    val hMask = smoothstep(0.4f, 1f, lum)
                    val wMask = smoothstep(0.6f, 1f, lum)
                    val bMask = 1f - smoothstep(0f, 0.22f, lum)
                    val delta =
                        TONE_GAIN * (sh * sMask + hi * hMask) +
                            WHITES_GAIN * wh * wMask +
                            BLACKS_GAIN * bl * bMask
                    r += delta
                    g += delta
                    b += delta
                }
                // 8. saturation and vibrance
                if (sat1 != 1f || vib != 0f) {
                    val lum = LUMA_R * r + LUMA_G * g + LUMA_B * b
                    val s = (max(r, max(g, b)) - min(r, min(g, b))).coerceIn(0f, 1f)
                    val skin =
                        1f -
                            SKIN_PROTECT *
                                ((r - g) * 4f).coerceIn(0f, 1f) *
                                ((g - b) * 4f).coerceIn(0f, 1f)
                    val k = sat1 * (1f + vib * (1f - s) * skin)
                    r = lum + (r - lum) * k
                    g = lum + (g - lum) * k
                    b = lum + (b - lum) * k
                }
                // 8a. Piecewise smooth luma offsets, anchored at black and white.
                if (curve) {
                    val delta = curveDelta(LUMA_R * r + LUMA_G * g + LUMA_B * b, low, mid, high)
                    r += delta
                    g += delta
                    b += delta
                }
                // 8b. Interpolate neighbouring HSL bands using the original hue, once.
                if (mixer) {
                    val cr = r.coerceIn(0f, 1f)
                    val cg = g.coerceIn(0f, 1f)
                    val cb = b.coerceIn(0f, 1f)
                    val top = max(cr, max(cg, cb))
                    val bottom = min(cr, min(cg, cb))
                    val span = top - bottom
                    if (span > 0.0001f) {
                        val raw =
                            when (top) {
                                cr -> (cg - cb) / span
                                cg -> 2f + (cb - cr) / span
                                else -> 4f + (cr - cg) / span
                            }
                        val hue = if (raw < 0f) raw + 6f else raw
                        val sector = hue.toInt().coerceAtMost(5)
                        val a = firstBand + sector * 3
                        val z = if (sector == 5) firstBand else a + 3
                        val t = smoothstep(0f, 1f, hue - sector)
                        val dh = params[a] + (params[z] - params[a]) * t
                        val ds = params[a + 1] + (params[z + 1] - params[a + 1]) * t
                        val dl = params[a + 2] + (params[z + 2] - params[a + 2]) * t
                        if (dh != 0f || ds != 0f || dl != 0f) {
                            val shifted = hue + dh * HUE_GAIN
                            val h = if (shifted < 0f) shifted + 6f else shifted
                            val l = (top + bottom) * 0.5f
                            val s = (span * (1f + ds) / (2f * min(l, 1f - l))).coerceAtMost(1f)
                            val light = (l + dl * span * LIGHTNESS_GAIN).coerceIn(0f, 1f)
                            val chroma = 2f * min(light, 1f - light) * s
                            val base = light - chroma * 0.5f
                            r = base + chroma * hueChannel(h)
                            g = base + chroma * hueChannel(h + 4f)
                            b = base + chroma * hueChannel(h + 2f)
                        }
                    }
                }
                // 9. vignette
                if (vigAmt != 0f) {
                    val sx = x + 0.5f
                    val sy = y + 0.5f
                    val dx = (map.m00 * sx + map.m01 * sy + map.m02 - fcx) / fhw
                    val dy = (map.m10 * sx + map.m11 * sy + map.m12 - fcy) / fhh
                    val f = smoothstep(VIG_INNER, VIG_OUTER, sqrt(dx * dx + dy * dy)) * vigAmt
                    r += (vigTarget - r) * f
                    g += (vigTarget - g) * f
                    b += (vigTarget - b) * f
                }
                // 10. quantize
                out[o++] =
                    (px and 0xFF000000.toInt()) or
                        (quantize(r) shl 16) or
                        (quantize(g) shl 8) or
                        quantize(b)
            }
        }
    }

    /** Whole-image convenience (tests, small images). Allocates the result. */
    fun adjustPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        params: FloatArray,
        map: AdjustFrameMapping = AdjustFrameMapping.identity(width, height),
    ): IntArray {
        val out = IntArray(width * height)
        processRows(pixels, 0, height, width, height, 0, height, out, 0, params, map)
        return out
    }
}

/**
 * Affine mapping from bitmap (source) pixel coordinates to output/canvas pixels, plus the crop
 * frame in those output pixels. Shared by preview (canvas px) and export (output px) so the
 * vignette has one definition. Mutable so callers reuse one instance.
 */
class AdjustFrameMapping(
    var m00: Float = 1f,
    var m01: Float = 0f,
    var m02: Float = 0f,
    var m10: Float = 0f,
    var m11: Float = 1f,
    var m12: Float = 0f,
    var frameLeft: Float = 0f,
    var frameTop: Float = 0f,
    var frameRight: Float = 1f,
    var frameBottom: Float = 1f,
) {
    fun setFrame(left: Float, top: Float, right: Float, bottom: Float): AdjustFrameMapping {
        frameLeft = left
        frameTop = top
        frameRight = right
        frameBottom = bottom
        return this
    }

    /** From a 3x3 row-major [Matrix.getValues] array (affine part). */
    fun setAffine(values: FloatArray): AdjustFrameMapping {
        m00 = values[Matrix.MSCALE_X]
        m01 = values[Matrix.MSKEW_X]
        m02 = values[Matrix.MTRANS_X]
        m10 = values[Matrix.MSKEW_Y]
        m11 = values[Matrix.MSCALE_Y]
        m12 = values[Matrix.MTRANS_Y]
        return this
    }

    /** Pre-scales the source side: the source is now [k] times smaller than before. */
    fun preScale(k: Float): AdjustFrameMapping {
        m00 *= k
        m01 *= k
        m10 *= k
        m11 *= k
        return this
    }

    companion object {
        /** Output = source pixels, frame = whole image (export of an already cropped image). */
        fun identity(width: Int, height: Int): AdjustFrameMapping =
            AdjustFrameMapping(frameRight = width.toFloat(), frameBottom = height.toFloat())
    }
}

/**
 * Reusable row buffers for [renderAdjusted]: one input/output pair per chunk, grown on demand. One
 * instance per renderer; not thread safe across concurrent [renderAdjusted] calls.
 */
class AdjustRowBuffers {
    internal var inputs: Array<IntArray> = emptyArray()
    internal var outputs: Array<IntArray> = emptyArray()

    internal fun ensure(chunks: Int, inSize: Int, outSize: Int) {
        if (inputs.size < chunks) {
            inputs = Array(chunks) { i -> inputs.getOrNull(i) ?: IntArray(0) }
            outputs = Array(chunks) { i -> outputs.getOrNull(i) ?: IntArray(0) }
        }
        for (i in 0 until chunks) {
            if (inputs[i].size < inSize) inputs[i] = IntArray(inSize)
            if (outputs[i].size < outSize) outputs[i] = IntArray(outSize)
        }
    }
}

/**
 * CPU renderer: [src] -> [dst] (same size, ARGB_8888, mutable [dst]). Rows are processed in
 * parallel chunks on [Dispatchers.Default], reusing [buffers]. Used by the API 29-32 preview
 * fallback and by full-resolution export. [map] maps src px to output/canvas px for the vignette.
 * Neutral params copy pixels unchanged.
 */
suspend fun renderAdjusted(
    src: Bitmap,
    dst: Bitmap,
    params: FloatArray,
    map: AdjustFrameMapping = AdjustFrameMapping.identity(src.width, src.height),
    buffers: AdjustRowBuffers = AdjustRowBuffers(),
    chunkRows: Int = 64,
) {
    require(src.width == dst.width && src.height == dst.height) { "src and dst sizes differ" }
    val w = src.width
    val h = src.height
    if (w == 0 || h == 0) return
    val chunks = (h + chunkRows - 1) / chunkRows
    val workers = min(chunks, max(1, Runtime.getRuntime().availableProcessors()))
    buffers.ensure(workers, (chunkRows + 2) * w, chunkRows * w)
    val neutral = AdjustMath.isNeutral(params)
    withContext(Dispatchers.Default) {
        coroutineScope {
            for (worker in 0 until workers) {
                val input = buffers.inputs[worker]
                val output = buffers.outputs[worker]
                launch {
                    var c = worker
                    while (c < chunks) {
                        val y0 = c * chunkRows
                        val y1 = min(h, y0 + chunkRows)
                        val first = max(0, y0 - 1)
                        val last = min(h - 1, y1)
                        val rows = last - first + 1
                        src.getPixels(input, 0, w, 0, first, w, rows)
                        if (neutral) {
                            System.arraycopy(input, (y0 - first) * w, output, 0, (y1 - y0) * w)
                        } else {
                            AdjustMath.processRows(
                                input,
                                first,
                                rows,
                                w,
                                h,
                                y0,
                                y1,
                                output,
                                0,
                                params,
                                map,
                            )
                        }
                        synchronized(dst) { dst.setPixels(output, 0, w, 0, y0, w, y1 - y0) }
                        c += workers
                    }
                }
            }
        }
    }
}
