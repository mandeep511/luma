package app.luma.feature.editor.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Build
import app.luma.feature.editor.adjust.AdjustFrameMapping
import app.luma.feature.editor.adjust.AdjustMath
import app.luma.feature.editor.markup.MarkupRenderer
import app.luma.feature.editor.markup.RedactionMath
import app.luma.feature.editor.markup.RedactionPatch
import app.luma.feature.editor.markup.RedactionPatches
import app.luma.feature.editor.recipe.Adjustments
import app.luma.feature.editor.recipe.Affine
import app.luma.feature.editor.recipe.CropMath
import app.luma.feature.editor.recipe.EditRecipe
import app.luma.feature.editor.recipe.IntSize2
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.pixelRedactions
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** A rendered export: the output bitmap, with a gain map attached when HDR was preserved. */
internal class RenderedImage(val bitmap: Bitmap, val hdr: Boolean)

/**
 * Full-resolution renderer for Export copy. Same pipeline and the same math as the preview:
 * 1. geometry: oriented source -> output through [CropMath.orientedToOutput] (the preview's
 *    transform at a different scale);
 * 2. pixel redactions: [RedactionPatches] drawn into the source image;
 * 3. adjustments: [AdjustMath.processRows], the definition the AGSL shader mirrors (one output
 *    pixel = one sharpening step; the vignette uses the output frame, which is the crop);
 * 4. markup: [MarkupRenderer] on top.
 *
 * Memory stays bounded: the output is produced in strips of [ExportMath.TILE] rows, each strip from
 * [ExportMath.TILE]-wide tiles whose source region is decoded on demand at the coarsest sample size
 * that still meets the output resolution. Peak: the output bitmap, one strip, one region and the
 * row buffers. Runs on the caller's (background) dispatcher; checks for cancellation per tile.
 */
@android.annotation.SuppressLint("NewApi") // GainmapBuilder is only created on API 34+.
internal object ExportRenderer {
    suspend fun render(
        source: TileSource,
        recipe: EditRecipe,
        outSize: IntSize2,
        keepHdr: Boolean,
        onProgress: (Float) -> Unit,
    ): RenderedImage = coroutineScope {
        val g = recipe.geometry
        val srcW = source.orientedWidth
        val srcH = source.orientedHeight
        val outW = outSize.width
        val outH = outSize.height
        val s = ExportMath.scale(g, srcW, srcH, outSize)
        val o2out = CropMath.orientedToOutput(g, srcW, srcH, s, Affine())
        val out2o = Affine()
        check(o2out.invertInto(out2o)) { "Singular export transform" }
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        var strip: Bitmap? = null
        val patches = ArrayList<RedactionPatch>()
        try {
            val tile = ExportMath.TILE
            val stripRows = min(tile, outH) + 2
            val stripBmp = Bitmap.createBitmap(outW, stripRows, Bitmap.Config.ARGB_8888)
            strip = stripBmp
            val stripCanvas = Canvas(stripBmp)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val patchPaint = Paint()
            val m = Affine()
            val scratch = Affine()
            val values = FloatArray(9)
            val matrix = Matrix()
            val regionMatrix = Matrix()
            // Decode at least as many source pixels per oriented pixel as the output needs.
            val density = min(1f, s)
            val regions = source.regions()
            val redactionBounds = FloatArray(4)
            for (node in recipe.markup.pixelRedactions()) {
                ensureActive()
                RedactionMath.bounds(node, srcW, srcH, redactionBounds)
                // Nodes can lie outside the photo after framing. Those have no source pixels to
                // replace; a missing sampler for an intersecting node is an export failure.
                if (
                    redactionBounds[2] <= 0f ||
                        redactionBounds[3] <= 0f ||
                        redactionBounds[0] >= srcW ||
                        redactionBounds[1] >= srcH
                )
                    continue
                if (!overlapsOnRedactionAxes(node, srcW, srcH)) continue
                val patch =
                    RedactionPatches.build(node, srcW, srcH, regions)
                        ?: throw IOException("Couldn't apply the requested redaction")
                // Keep ownership immediately so finally releases earlier patches if a later
                // source decode fails or this export is cancelled.
                patches.add(patch)
            }
            val hdrPossible =
                keepHdr && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            var gain: GainmapBuilder? = null
            var gainChecked = !hdrPossible
            val params = FloatArray(Adjustments.Count).also { recipe.adjustments.copyInto(it) }
            val neutral = AdjustMath.isNeutral(params)
            val map = AdjustFrameMapping.identity(outW, outH)
            val inBuf = IntArray(outW * stripRows)
            val outBuf = IntArray(outW * min(tile, outH))
            val workers = max(1, min(Runtime.getRuntime().availableProcessors(), 8))

            var y0 = 0
            while (y0 < outH) {
                val y1 = min(outH, y0 + tile)
                // One halo row each side for sharpening; strip row 0 is output row ty0.
                val ty0 = max(0, y0 - 1)
                val ty1 = min(outH, y1 + 1)
                stripBmp.eraseColor(Color.TRANSPARENT)
                var x0 = 0
                while (x0 < outW) {
                    ensureActive()
                    val x1 = min(outW, x0 + tile)
                    val bx =
                        bounds(
                            out2o,
                            (x0 - 1).toFloat(),
                            ty0.toFloat(),
                            (x1 + 1).toFloat(),
                            ty1.toFloat(),
                        )
                    val region = source.region(bx[0], bx[1], bx[2], bx[3], density)
                    if (region != null) {
                        try {
                            m.set(region.toOriented).postConcat(o2out)
                            m.toValues(values)
                            regionMatrix.setValues(values)
                            matrix.set(regionMatrix)
                            matrix.postTranslate(0f, -ty0.toFloat())
                            val save = stripCanvas.save()
                            stripCanvas.clipRect(x0, 0, x1, ty1 - ty0)
                            stripCanvas.drawBitmap(region.bitmap, matrix, paint)
                            stripCanvas.restoreToCount(save)
                            if (!gainChecked) {
                                gainChecked = true
                                gain =
                                    if (
                                        Build.VERSION.SDK_INT >=
                                            Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                                    ) {
                                        GainmapBuilder.forOutput(
                                            region.bitmap,
                                            outW,
                                            outH,
                                            linearScale(region.toOriented) * s,
                                        )
                                    } else {
                                        null
                                    }
                            }
                            gain?.drawRegion(
                                region.bitmap,
                                regionMatrix,
                                x0.toFloat(),
                                y0.toFloat(),
                                x1.toFloat(),
                                y1.toFloat(),
                            )
                        } finally {
                            if (region.owned) region.bitmap.recycle()
                        }
                    }
                    x0 = x1
                }
                // Pixel redactions replace source pixels before the adjustments.
                if (patches.isNotEmpty()) {
                    m.set(o2out).postTranslate(0f, -ty0.toFloat())
                    for (p in patches) RedactionPatches.draw(
                        stripCanvas,
                        p,
                        m,
                        scratch,
                        values,
                        matrix,
                        patchPaint,
                    )
                }
                val rows = y1 - y0
                if (neutral) {
                    stripBmp.getPixels(outBuf, 0, outW, 0, y0 - ty0, outW, rows)
                } else {
                    stripBmp.getPixels(inBuf, 0, outW, 0, 0, outW, ty1 - ty0)
                    val chunk = (rows + workers - 1) / workers
                    coroutineScope {
                        var ya = y0
                        while (ya < y1) {
                            val from = ya
                            val to = min(y1, ya + chunk)
                            launch {
                                AdjustMath.processRows(
                                    inBuf,
                                    ty0,
                                    ty1 - ty0,
                                    outW,
                                    outH,
                                    from,
                                    to,
                                    outBuf,
                                    (from - y0) * outW,
                                    params,
                                    map,
                                )
                            }
                            ya = to
                        }
                    }
                }
                out.setPixels(outBuf, 0, outW, 0, y0, outW, rows)
                onProgress(y1.toFloat() / outH)
                y0 = y1
            }
            stripBmp.recycle()
            strip = null

            if (recipe.markup.isNotEmpty()) {
                val renderer = MarkupRenderer(srcW, srcH)
                o2out.toValues(values)
                matrix.setValues(values)
                val outCanvas = Canvas(out)
                val save = outCanvas.save()
                outCanvas.concat(matrix)
                renderer.draw(outCanvas, recipe.markup, MarkupRenderer.Mode.Photo)
                outCanvas.restoreToCount(save)
                gain?.let { gb ->
                    matrix.postScale(gb.scale, gb.scale)
                    val gs = gb.canvas.save()
                    gb.canvas.concat(matrix)
                    renderer.draw(gb.canvas, recipe.markup, MarkupRenderer.Mode.GainMask)
                    gb.canvas.restoreToCount(gs)
                }
            }
            gain?.attachTo(out)
            RenderedImage(out, hdr = gain != null)
        } catch (t: Throwable) {
            out.recycle()
            throw t
        } finally {
            strip?.recycle()
            for (p in patches) p.bitmap.recycle()
        }
    }

    /** Complete the rectangle intersection check on the rotated node's two axes. */
    private fun overlapsOnRedactionAxes(node: MarkupNode.Redact, srcW: Int, srcH: Int): Boolean {
        val axes = Affine().postRotate(node.rotation)
        val (w, h) = RedactionMath.sidesPx(node, srcW, srcH)
        val dx = srcW * (0.5f - node.cx)
        val dy = srcH * (0.5f - node.cy)
        return abs(dx * axes.a + dy * axes.b) <
            w / 2f + (srcW * abs(axes.a) + srcH * abs(axes.b)) / 2f &&
            abs(dx * axes.c + dy * axes.d) < h / 2f + (srcW * abs(axes.c) + srcH * abs(axes.d)) / 2f
    }

    /** Oriented bounding box of the output rectangle, as l, t, r, b. */
    private fun bounds(out2o: Affine, l: Float, t: Float, r: Float, b: Float): FloatArray {
        var x0 = Float.MAX_VALUE
        var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE
        var y1 = -Float.MAX_VALUE
        for (i in 0..3) {
            val x = if (i % 2 == 0) l else r
            val y = if (i < 2) t else b
            val ox = out2o.mapX(x, y)
            val oy = out2o.mapY(x, y)
            x0 = min(x0, ox)
            y0 = min(y0, oy)
            x1 = max(x1, ox)
            y1 = max(y1, oy)
        }
        return floatArrayOf(x0, y0, x1, y1)
    }

    /** Length scale of an affine (oriented px per region px). */
    private fun linearScale(a: Affine): Float = sqrt(abs(a.a * a.d - a.b * a.c))
}
