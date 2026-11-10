package app.luma.feature.editor.export

import app.luma.core.model.ExportFormat
import app.luma.feature.editor.recipe.CropMath
import app.luma.feature.editor.recipe.Geometry
import app.luma.feature.editor.recipe.IntSize2
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** An encoder the platform has on every supported API level. */
enum class ResolvedFormat(
    val mimeType: String,
    val extension: String,
    val lossy: Boolean,
    val carriesHdr: Boolean,
) {
    Jpeg("image/jpeg", "jpg", lossy = true, carriesHdr = true),
    Png("image/png", "png", lossy = false, carriesHdr = false),
    Webp("image/webp", "webp", lossy = true, carriesHdr = false),
}

/**
 * Export sizing and format rules, pure so they are unit tested and shared by the size readout and
 * the exporter (the readout shows exactly what export will write).
 */
object ExportMath {
    /** Output tiles are this many output pixels square (bounds the region decode). */
    const val TILE = 1024

    /** Fixed working memory besides the output bitmap: strip, region decode, encoder buffers. */
    const val OVERHEAD_BYTES = 48L * 1024 * 1024

    /** The crop at full resolution, in oriented source pixels. */
    fun requested(g: Geometry, srcW: Int, srcH: Int): IntSize2 = CropMath.outputSize(g, srcW, srcH)

    /** Scales [size] down (never up) so its long edge is at most [maxLongEdge]. */
    fun capLongEdge(size: IntSize2, maxLongEdge: Int?): IntSize2 {
        if (maxLongEdge == null || maxLongEdge <= 0) return size
        val long = max(size.width, size.height)
        if (long <= maxLongEdge) return size
        val s = maxLongEdge.toDouble() / long
        return IntSize2(
            (size.width * s).roundToInt().coerceAtLeast(1),
            (size.height * s).roundToInt().coerceAtLeast(1),
        )
    }

    /**
     * Scales [size] down so the output bitmap (4 bytes per pixel, plus a quarter for an HDR gain
     * map) and [OVERHEAD_BYTES] fit in [budgetBytes]. The caller says so in the UI ("Reduced to fit
     * this device's memory").
     */
    fun capForMemory(size: IntSize2, budgetBytes: Long, hdr: Boolean): IntSize2 {
        val perPixel = if (hdr) 5.0 else 4.0
        val available = (budgetBytes - OVERHEAD_BYTES).coerceAtLeast(16L * 1024 * 1024)
        val needed = size.pixels * perPixel
        if (needed <= available) return size
        val s = sqrt(available / needed)
        return IntSize2(
            (size.width * s).toInt().coerceAtLeast(1),
            (size.height * s).toInt().coerceAtLeast(1),
        )
    }

    /** Requested -> long-edge cap -> memory cap. */
    fun outputSize(
        g: Geometry,
        srcW: Int,
        srcH: Int,
        maxLongEdge: Int?,
        budgetBytes: Long,
        hdr: Boolean,
    ): IntSize2 = capForMemory(capLongEdge(requested(g, srcW, srcH), maxLongEdge), budgetBytes, hdr)

    /**
     * The encoder for a request. Original keeps the source format when the platform can write it
     * (JPEG, PNG, WebP), otherwise JPEG; HEIF has no platform encoder for bitmaps, so it falls back
     * to JPEG (the sheet says so).
     */
    fun resolveFormat(requested: ExportFormat, sourceMime: String): ResolvedFormat =
        when (requested) {
            ExportFormat.Jpeg,
            ExportFormat.Heif -> ResolvedFormat.Jpeg
            ExportFormat.Png -> ResolvedFormat.Png
            ExportFormat.Original ->
                when (sourceMime.lowercase()) {
                    "image/png" -> ResolvedFormat.Png
                    "image/webp" -> ResolvedFormat.Webp
                    else -> ResolvedFormat.Jpeg
                }
        }

    /** "IMG_1234-edited.jpg"; MediaStore de-duplicates an existing name with a suffix. */
    fun displayName(sourceName: String, format: ResolvedFormat): String {
        val base = sourceName.substringBeforeLast('.').ifBlank { "Gallery" }.take(120)
        return "$base-edited.${format.extension}"
    }

    /** The uniform scale from oriented source pixels to output pixels for an [out]-sized export. */
    fun scale(g: Geometry, srcW: Int, srcH: Int, out: IntSize2): Float {
        val bw = CropMath.baseWidth(srcW, srcH, g.quarterTurns).toFloat()
        return out.width / (g.crop.w * bw)
    }
}
