package app.luma.core.ml.models.ocr

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pixel-level OCR preprocessing and cropping (pure, no Android types, host-testable).
 *
 * The arithmetic follows the pinned PP-OCRv6 model card: DET is square 640, BGR NCHW with the
 * official means/stds on 0..1 (`[.406,.456,.485]` / `[.225,.224,.229]` in BGR order), padded with
 * pixel zeros before normalization. REC keeps the aspect ratio at height 48, uses BGR
 * `(v - 127.5) / 127.5` and pads the right edge with *normalized* zeros.
 *
 * Not claimed: byte-exact parity with the reference fixed-point resize (the card notes that even
 * OpenCV differs by a byte). Bilinear sampling here is standard and honest.
 */
object OcrPreprocess {
    /** BGR means/stds for DET, applied to 0..1 pixel values. */
    val DET_BGR_MEAN = floatArrayOf(0.406f, 0.456f, 0.485f)
    val DET_BGR_STD = floatArrayOf(0.225f, 0.224f, 0.229f)

    /** Where the letterboxed image landed inside the square model input. */
    class Mapping(
        val scale: Float,
        val padX: Float,
        val padY: Float,
        val srcW: Int,
        val srcH: Int,
    ) {
        fun normX(mapX: Float): Float = ((mapX - padX) / scale / srcW).coerceIn(0f, 1f)

        fun normY(mapY: Float): Float = ((mapY - padY) / scale / srcH).coerceIn(0f, 1f)
    }

    /**
     * Aspect-preserving letterbox into `side` x `side`, RGB pixels -> BGR NCHW float with the
     * official DET normalization. [out] must hold `3 * side * side` values.
     */
    fun detInput(pixels: IntArray, srcW: Int, srcH: Int, side: Int, out: FloatArray): Mapping {
        require(srcW > 0 && srcH > 0) { "empty image" }
        require(pixels.size >= srcW * srcH) { "pixel buffer too small" }
        require(out.size >= 3 * side * side) { "det input buffer too small" }
        val plane = side * side
        val scale = side.toFloat() / max(srcW, srcH)
        val drawW = (srcW * scale).roundToInt().coerceIn(1, side)
        val drawH = (srcH * scale).roundToInt().coerceIn(1, side)
        val padX = (side - drawW) / 2f
        val padY = (side - drawH) / 2f
        java.util.Arrays.fill(out, 0, plane, (0f - DET_BGR_MEAN[0]) / DET_BGR_STD[0])
        java.util.Arrays.fill(out, plane, 2 * plane, (0f - DET_BGR_MEAN[1]) / DET_BGR_STD[1])
        java.util.Arrays.fill(out, 2 * plane, 3 * plane, (0f - DET_BGR_MEAN[2]) / DET_BGR_STD[2])
        val stepX = srcW.toFloat() / drawW
        val stepY = srcH.toFloat() / drawH
        for (y in 0 until drawH) {
            val v = (y + 0.5f) * stepY - 0.5f
            val mapRow = (padY + y).toInt() * side
            for (x in 0 until drawW) {
                val u = (x + 0.5f) * stepX - 0.5f
                val argb = sample(pixels, srcW, srcH, u, v)
                val index = mapRow + (padX + x).toInt()
                val r = ((argb shr 16) and 0xff) / 255f
                val g = ((argb shr 8) and 0xff) / 255f
                val b = (argb and 0xff) / 255f
                out[index] = (b - DET_BGR_MEAN[0]) / DET_BGR_STD[0]
                out[plane + index] = (g - DET_BGR_MEAN[1]) / DET_BGR_STD[1]
                out[2 * plane + index] = (r - DET_BGR_MEAN[2]) / DET_BGR_STD[2]
            }
        }
        return Mapping(scale, padX, padY, srcW, srcH)
    }

    /**
     * Recognition input: the [content]-wide crop is stretched to [outH] and written from the left;
     * the rest of [outW] is padded with normalized zeros. [content] is the caller's width choice
     * (`min(natural, chosen head)`), so the aspect ratio is preserved unless the line is wider than
     * every exported head. [out] must hold `3 * outW * outH`.
     */
    fun recInput(
        pixels: IntArray,
        srcW: Int,
        srcH: Int,
        content: Int,
        outW: Int,
        outH: Int,
        out: FloatArray,
    ) {
        require(srcW > 0 && srcH > 0) { "empty crop" }
        require(content in 1..outW) { "content width out of range" }
        require(pixels.size >= srcW * srcH) { "pixel buffer too small" }
        require(out.size >= 3 * outW * outH) { "rec input buffer too small" }
        val plane = outW * outH
        java.util.Arrays.fill(out, 0, 3 * plane, 0f)
        val stepX = srcW.toFloat() / content
        val stepY = srcH.toFloat() / outH
        for (y in 0 until outH) {
            val v = (y + 0.5f) * stepY - 0.5f
            val row = y * outW
            for (x in 0 until content) {
                val u = (x + 0.5f) * stepX - 0.5f
                val argb = sample(pixels, srcW, srcH, u, v)
                val r = ((argb shr 16) and 0xff) / 127.5f - 1f
                val g = ((argb shr 8) and 0xff) / 127.5f - 1f
                val b = (argb and 0xff) / 127.5f - 1f
                out[row + x] = b
                out[plane + row + x] = g
                out[2 * plane + row + x] = r
            }
        }
    }

    /** An ARGB pixel block produced by [warpQuad] / [rotateCcw]. */
    class Pixels(val width: Int, val height: Int, val argb: IntArray) {
        init {
            require(argb.size == width * height) { "pixel block size mismatch" }
        }
    }

    /**
     * Perspective warp of [quad] (TL, TR, BR, BL, in source pixels) into a [dstW] x [dstH] block,
     * bilinear sampled with replicated borders (the reference uses cubic; bilinear is the honest
     * cheap path and is noted as such).
     */
    fun warpQuad(
        pixels: IntArray,
        srcW: Int,
        srcH: Int,
        quad: FloatArray,
        dstW: Int,
        dstH: Int,
    ): Pixels {
        require(quad.size == 8) { "quad needs four points" }
        require(dstW > 0 && dstH > 0) { "empty crop" }
        require(pixels.size >= srcW * srcH) { "pixel buffer too small" }
        val transform =
            homography(
                floatArrayOf(
                    0f,
                    0f,
                    dstW.toFloat(),
                    0f,
                    dstW.toFloat(),
                    dstH.toFloat(),
                    0f,
                    dstH.toFloat(),
                ),
                quad,
            )
        val out = IntArray(dstW * dstH)
        for (y in 0 until dstH) {
            val yv = y.toDouble()
            val row = y * dstW
            for (x in 0 until dstW) {
                val xv = x.toDouble()
                val denominator = transform[6] * xv + transform[7] * yv + 1.0
                val u: Double
                val v: Double
                if (abs(denominator) < 1e-12) {
                    u = xv
                    v = yv
                } else {
                    u = (transform[0] * xv + transform[1] * yv + transform[2]) / denominator
                    v = (transform[3] * xv + transform[4] * yv + transform[5]) / denominator
                }
                out[row + x] = sample(pixels, srcW, srcH, u.toFloat(), v.toFloat())
            }
        }
        return Pixels(dstW, dstH, out)
    }

    /** 90° counter-clockwise rotation (PaddleX rotates tall crops before recognition). */
    fun rotateCcw(pixels: Pixels): Pixels {
        val outW = pixels.height
        val outH = pixels.width
        val out = IntArray(outW * outH)
        for (y in 0 until outH) {
            for (x in 0 until outW) {
                // out(x, y) = in(column = width - 1 - y, row = x)
                out[y * outW + x] = pixels.argb[x * pixels.width + (pixels.width - 1 - y)]
            }
        }
        return Pixels(outW, outH, out)
    }

    /** Bilinear ARGB sample; coordinates are continuous with integer values at pixel centres. */
    fun sample(pixels: IntArray, width: Int, height: Int, x: Float, y: Float): Int {
        val cx = x.coerceIn(0f, (width - 1).toFloat())
        val cy = y.coerceIn(0f, (height - 1).toFloat())
        val x0 = floor(cx).toInt()
        val y0 = floor(cy).toInt()
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        val tx = cx - x0
        val ty = cy - y0
        val p00 = pixels[y0 * width + x0]
        val p10 = pixels[y0 * width + x1]
        val p01 = pixels[y1 * width + x0]
        val p11 = pixels[y1 * width + x1]
        var result = 0xff shl 24
        for (shift in intArrayOf(16, 8, 0)) {
            val c00 = ((p00 shr shift) and 0xff).toFloat()
            val c10 = ((p10 shr shift) and 0xff).toFloat()
            val c01 = ((p01 shr shift) and 0xff).toFloat()
            val c11 = ((p11 shr shift) and 0xff).toFloat()
            val top = c00 + (c10 - c00) * tx
            val bottom = c01 + (c11 - c01) * tx
            val value = (top + (bottom - top) * ty).roundToInt().coerceIn(0, 255)
            result = result or (value shl shift)
        }
        return result
    }

    /**
     * 3x3 projective transform mapping the four `from` points onto the four `to` points, solved by
     * Gaussian elimination with partial pivoting. Degenerate input yields the identity mapping.
     */
    internal fun homography(from: FloatArray, to: FloatArray): DoubleArray {
        val rows = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val u = from[2 * i].toDouble()
            val v = from[2 * i + 1].toDouble()
            val x = to[2 * i].toDouble()
            val y = to[2 * i + 1].toDouble()
            rows[2 * i] = doubleArrayOf(u, v, 1.0, 0.0, 0.0, 0.0, -u * x, -v * x, x)
            rows[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, u, v, 1.0, -u * y, -v * y, y)
        }
        for (column in 0 until 8) {
            var pivot = column
            for (row in column + 1 until 8) {
                if (abs(rows[row][column]) > abs(rows[pivot][column])) pivot = row
            }
            if (abs(rows[pivot][column]) < 1e-12) {
                return doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0)
            }
            val swap = rows[column]
            rows[column] = rows[pivot]
            rows[pivot] = swap
            val divisor = rows[column][column]
            for (c in column..8) rows[column][c] /= divisor
            for (row in 0 until 8) {
                if (row == column) continue
                val factor = rows[row][column]
                if (factor == 0.0) continue
                for (c in column..8) rows[row][c] -= factor * rows[column][c]
            }
        }
        return DoubleArray(8) { rows[it][8] }
    }
}
