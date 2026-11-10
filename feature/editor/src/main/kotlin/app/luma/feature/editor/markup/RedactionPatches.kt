package app.luma.feature.editor.markup

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import app.luma.feature.editor.recipe.Affine
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RedactStyle
import kotlin.math.ceil
import kotlin.math.floor

/**
 * A computed pixel redaction: [bitmap] covers the node's rectangle; [patchToOriented] maps its
 * pixels to oriented source pixels. Draw with [RedactionPatches.draw].
 */
class RedactionPatch(
    val node: MarkupNode.Redact,
    val bitmap: Bitmap,
    val patchToOriented: Affine,
) {
    val filtered: Boolean
        get() = node.style == RedactStyle.Blur
}

/**
 * Provides source pixels for an oriented-space rectangle: [l], [t], [r], [b] in oriented pixels, at
 * a density of at least [density] pixels per oriented pixel (callers may return more).
 */
fun interface RegionSampler {
    fun sampler(l: Float, t: Float, r: Float, b: Float, density: Float): PixelSampler?
}

object RedactionPatches {
    /** Computes the patch for a pixel redaction; null when the sampler has nothing there. */
    fun build(
        node: MarkupNode.Redact,
        srcW: Int,
        srcH: Int,
        regions: RegionSampler,
    ): RedactionPatch? {
        if (!node.isPixel) return null
        val pixelate = node.style == RedactStyle.Pixelate
        val box = RedactionMath.bounds(node, srcW, srcH, FloatArray(4))
        val sampler =
            regions.sampler(
                box[0].coerceAtLeast(0f),
                box[1].coerceAtLeast(0f),
                box[2].coerceAtMost(srcW.toFloat()),
                box[3].coerceAtMost(srcH.toFloat()),
                RedactionMath.samplingDensity(node, srcW, srcH, pixelate),
            ) ?: return null
        val size =
            if (pixelate) RedactionMath.pixelateGrid(node, srcW, srcH)
            else RedactionMath.blurPatchSize(node, srcW, srcH)
        val colors =
            if (pixelate) RedactionMath.pixelate(node, srcW, srcH, sampler)
            else RedactionMath.blur(node, srcW, srcH, sampler)
        val bmp = Bitmap.createBitmap(colors, size.width, size.height, Bitmap.Config.ARGB_8888)
        val (w, h) = RedactionMath.sidesPx(node, srcW, srcH)
        val toOriented = Affine().postScale(w / size.width, h / size.height)
        toOriented.postConcat(RedactionMath.localToOriented(node, srcW, srcH, Affine()))
        return RedactionPatch(node, bmp, toOriented)
    }

    /**
     * Draws [patch] onto [canvas] whose current matrix is identity in target pixels;
     * [orientedToTarget] maps oriented source pixels to target pixels. [scratch] and [values] are
     * reused (no allocation when the caller keeps them).
     */
    fun draw(
        canvas: Canvas,
        patch: RedactionPatch,
        orientedToTarget: Affine,
        scratch: Affine,
        values: FloatArray,
        matrix: Matrix,
        paint: Paint,
    ) {
        scratch.set(patch.patchToOriented).postConcat(orientedToTarget)
        scratch.toValues(values)
        matrix.setValues(values)
        paint.isFilterBitmap = patch.filtered
        paint.isAntiAlias = true
        canvas.drawBitmap(patch.bitmap, matrix, paint)
    }

    /**
     * A [RegionSampler] over an oriented preview bitmap whose pixels are [scale] times the oriented
     * source pixels. Reads only the requested region (one `getPixels`).
     */
    fun previewRegions(preview: Bitmap, scale: Float): RegionSampler =
        RegionSampler { l, t, r, b, _ ->
            val x0 = floor(l * scale).toInt().coerceIn(0, preview.width - 1)
            val y0 = floor(t * scale).toInt().coerceIn(0, preview.height - 1)
            val x1 = ceil(r * scale).toInt().coerceIn(x0 + 1, preview.width)
            val y1 = ceil(b * scale).toInt().coerceIn(y0 + 1, preview.height)
            val w = x1 - x0
            val h = y1 - y0
            val px = IntArray(w * h)
            preview.getPixels(px, 0, w, x0, y0, w, h)
            IntArraySampler(
                px,
                w,
                h,
                Affine().postScale(scale).postTranslate(-x0.toFloat(), -y0.toFloat()),
            )
        }

    /**
     * The preview base with every pixel redaction applied: a copy of [preview] (oriented, [srcW] ×
     * [srcH] source) with the patches drawn in. Each patch samples the *original* preview, as
     * export samples the original file. Blocking CPU work: call off the main thread.
     */
    fun composePreview(
        preview: Bitmap,
        redactions: List<MarkupNode.Redact>,
        srcW: Int,
        srcH: Int,
    ): Bitmap {
        if (redactions.isEmpty()) return preview
        val scale = preview.width.toFloat() / srcW
        val regions = previewRegions(preview, scale)
        val out = preview.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val toTarget = Affine().postScale(scale)
        val scratch = Affine()
        val values = FloatArray(9)
        val matrix = Matrix()
        val paint = Paint()
        for (node in redactions) {
            val patch = build(node, srcW, srcH, regions) ?: continue
            draw(canvas, patch, toTarget, scratch, values, matrix, paint)
            patch.bitmap.recycle()
        }
        return out
    }
}
