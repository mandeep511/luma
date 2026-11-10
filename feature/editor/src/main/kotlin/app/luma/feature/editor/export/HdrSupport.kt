package app.luma.feature.editor.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Gainmap
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.ceil

/**
 * Ultra HDR (JPEG + gain map) preservation, API 34+.
 *
 * Policy (spec: "Preview and export share mathematical transforms and metadata/HDR policy"):
 * - **Preserve** when the source has a gain map, the copy is JPEG and the user keeps HDR: the gain
 *   map goes through exactly the same geometry as the base image (same matrices, scaled to the gain
 *   map's resolution). Adjustments apply to the SDR base only; the gain map's ratios then scale the
 *   adjusted base, which keeps highlights bright and stays faithful for tonal edits. Markup and
 *   every redaction clear the gain to its minimum underneath, so marks aren't boosted and no detail
 *   survives in the gain map under a redaction.
 * - **Flatten** explicitly otherwise (Keep HDR off, PNG or WebP, or API < 34): the copy is the SDR
 *   base alone, and the sheet says so.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal class GainmapBuilder
private constructor(
    private val source: Gainmap,
    val contents: Bitmap,
    /** Gain map pixels per output pixel. */
    val scale: Float,
) {
    val canvas = Canvas(contents)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()

    /**
     * Draws [region]'s gain map with [regionToOutput] (region pixels -> output pixels), clipped to
     * the output rectangle [l], [t], [r], [b].
     */
    fun drawRegion(region: Bitmap, regionToOutput: Matrix, l: Float, t: Float, r: Float, b: Float) {
        val gm = region.gainmap ?: return
        val g = gm.gainmapContents
        matrix.reset()
        matrix.setScale(region.width.toFloat() / g.width, region.height.toFloat() / g.height)
        matrix.postConcat(regionToOutput)
        matrix.postScale(scale, scale)
        val save = canvas.save()
        canvas.clipRect(l * scale, t * scale, r * scale, b * scale)
        canvas.drawBitmap(g, matrix, paint)
        canvas.restoreToCount(save)
    }

    /** Attaches the assembled gain map, with the source's metadata, to [out]. */
    fun attachTo(out: Bitmap) {
        val gm = Gainmap(contents)
        val min = source.ratioMin
        val max = source.ratioMax
        val gamma = source.gamma
        val epsSdr = source.epsilonSdr
        val epsHdr = source.epsilonHdr
        gm.setRatioMin(min[0], min[1], min[2])
        gm.setRatioMax(max[0], max[1], max[2])
        gm.setGamma(gamma[0], gamma[1], gamma[2])
        gm.setEpsilonSdr(epsSdr[0], epsSdr[1], epsSdr[2])
        gm.setEpsilonHdr(epsHdr[0], epsHdr[1], epsHdr[2])
        gm.displayRatioForFullHdr = source.displayRatioForFullHdr
        gm.minDisplayRatioForHdrTransition = source.minDisplayRatioForHdrTransition
        out.gainmap = gm
    }

    companion object {
        /**
         * A builder for an [outW] × [outH] output when [sample] (a decoded region of the source)
         * carries a gain map; null otherwise.
         */
        fun forOutput(
            sample: Bitmap,
            outW: Int,
            outH: Int,
            outputPxPerSamplePx: Float,
        ): GainmapBuilder? {
            val gm = sample.gainmap ?: return null
            val g = gm.gainmapContents
            // Gain map pixels per decoded pixel, carried to the output resolution.
            val perSample = g.width.toFloat() / sample.width
            val gainPerOutput =
                (perSample / outputPxPerSamplePx.coerceAtLeast(1e-4f)).coerceIn(0.05f, 1f)
            val w = ceil(outW * gainPerOutput).toInt().coerceAtLeast(1)
            val h = ceil(outH * gainPerOutput).toInt().coerceAtLeast(1)
            val config =
                if (g.config == Bitmap.Config.ALPHA_8) Bitmap.Config.ALPHA_8
                else Bitmap.Config.ARGB_8888
            val contents = Bitmap.createBitmap(w, h, config)
            return GainmapBuilder(gm, contents, w.toFloat() / outW)
        }

        fun hasGainmap(bitmap: Bitmap): Boolean = bitmap.hasGainmap()
    }
}
