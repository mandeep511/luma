package app.luma.feature.editor.export

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import app.luma.feature.editor.markup.IntArraySampler
import app.luma.feature.editor.markup.PixelSampler
import app.luma.feature.editor.markup.RegionSampler
import app.luma.feature.editor.recipe.Affine
import java.io.Closeable
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A decoded piece of the source: [bitmap] and the transform from its pixels to oriented source
 * pixels. [owned] regions are recycled by the caller after use.
 */
internal class SourceRegion(val bitmap: Bitmap, val toOriented: Affine, val owned: Boolean)

/**
 * Source pixels for export, decoded on demand by oriented-space rectangle so peak memory stays
 * bounded whatever the source size. Blocking: call on an IO or Default thread. Not thread safe.
 */
internal interface TileSource : Closeable {
    /** Oriented (EXIF applied) size of the source. */
    val orientedWidth: Int
    val orientedHeight: Int

    /**
     * Decodes oriented pixels [l]..[r] × [t]..[b] at no less than [density] pixels per oriented
     * pixel (≤ 1; the decoder picks the coarsest power-of-two sample that satisfies it). Null when
     * the rectangle misses the image.
     */
    fun region(l: Float, t: Float, r: Float, b: Float, density: Float): SourceRegion?

    /** Pixel access for redaction patches, through [region]. */
    fun regions(): RegionSampler = RegionSampler { l, t, r, b, density ->
        val reg = region(l, t, r, b, density) ?: return@RegionSampler null
        val bmp = reg.bitmap
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val toPixel = Affine()
        if (!reg.toOriented.invertInto(toPixel)) return@RegionSampler null
        if (reg.owned) bmp.recycle()
        val sampler: PixelSampler = IntArraySampler(px, bmp.width, bmp.height, toPixel)
        sampler
    }

    companion object {
        /**
         * Opens [uri]: a region decoder when the format supports it (JPEG, PNG, WebP, HEIF), else a
         * single bounded full decode. [maxFullDecodePixels] caps the fallback.
         */
        fun open(resolver: ContentResolver, uri: Uri, maxFullDecodePixels: Long): TileSource {
            val orientation = Orientation.read(resolver, uri)
            val pfd = resolver.openFileDescriptor(uri, "r") ?: throw IOException("Can't open $uri")
            val decoder =
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                        BitmapRegionDecoder.newInstance(pfd)
                    else
                        @Suppress("DEPRECATION")
                        BitmapRegionDecoder.newInstance(pfd.fileDescriptor, false)
                } catch (e: IOException) {
                    null
                }
            if (decoder != null) return RegionDecoderTileSource(decoder, pfd, orientation)
            pfd.close()
            return FullDecodeTileSource.decode(resolver, uri, maxFullDecodePixels)
        }
    }
}

internal class RegionDecoderTileSource(
    private val decoder: BitmapRegionDecoder,
    private val pfd: ParcelFileDescriptor,
    private val orientation: Int,
) : TileSource {
    private val rawW = decoder.width
    private val rawH = decoder.height
    private val rawToOriented = Orientation.rawToOriented(orientation, rawW, rawH, Affine())
    private val orientedToRaw = Affine().also { rawToOriented.invertInto(it) }
    private val rect = Rect()

    override val orientedWidth: Int = if (Orientation.swapsAxes(orientation)) rawH else rawW
    override val orientedHeight: Int = if (Orientation.swapsAxes(orientation)) rawW else rawH

    override fun region(l: Float, t: Float, r: Float, b: Float, density: Float): SourceRegion? {
        var x0 = Float.MAX_VALUE
        var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE
        var y1 = -Float.MAX_VALUE
        for (i in 0..3) {
            val ox = if (i % 2 == 0) l else r
            val oy = if (i < 2) t else b
            val rx = orientedToRaw.mapX(ox, oy)
            val ry = orientedToRaw.mapY(ox, oy)
            x0 = min(x0, rx)
            y0 = min(y0, ry)
            x1 = max(x1, rx)
            y1 = max(y1, ry)
        }
        // Two pixels of margin for bilinear filtering at the tile edges.
        rect.set(
            (floor(x0).toInt() - 2).coerceIn(0, rawW),
            (floor(y0).toInt() - 2).coerceIn(0, rawH),
            (ceil(x1).toInt() + 2).coerceIn(0, rawW),
            (ceil(y1).toInt() + 2).coerceIn(0, rawH),
        )
        if (rect.width() <= 0 || rect.height() <= 0) return null
        val opts =
            BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(density)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        val bmp = decoder.decodeRegion(rect, opts) ?: return null
        val toOriented =
            Affine()
                .postScale(rect.width().toFloat() / bmp.width, rect.height().toFloat() / bmp.height)
                .postTranslate(rect.left.toFloat(), rect.top.toFloat())
                .postConcat(rawToOriented)
        return SourceRegion(bmp, toOriented, owned = true)
    }

    override fun close() {
        decoder.recycle()
        pfd.close()
    }

    companion object {
        /** Largest power of two whose decoded resolution still meets [density]. */
        fun sampleSizeFor(density: Float): Int {
            var s = 1
            while (s * 2 * density <= 1f && s < 64) s *= 2
            return s
        }
    }
}

/** Fallback for formats without region decoding: one oriented decode, bounded in pixels. */
internal class FullDecodeTileSource
private constructor(
    private val bitmap: Bitmap,
    override val orientedWidth: Int,
    override val orientedHeight: Int,
) : TileSource {
    private val toOriented =
        Affine()
            .postScale(
                orientedWidth.toFloat() / bitmap.width,
                orientedHeight.toFloat() / bitmap.height,
            )

    override fun region(l: Float, t: Float, r: Float, b: Float, density: Float): SourceRegion? =
        if (r <= 0f || b <= 0f || l >= orientedWidth || t >= orientedHeight) null
        else SourceRegion(bitmap, toOriented, owned = false)

    override fun close() {
        bitmap.recycle()
    }

    companion object {
        fun decode(resolver: ContentResolver, uri: Uri, maxPixels: Long): FullDecodeTileSource {
            var fullW = 0
            var fullH = 0
            val bmp =
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) {
                    decoder,
                    info,
                    _ ->
                    fullW = info.size.width
                    fullH = info.size.height
                    var sample = 1
                    while (
                        fullW.toLong() / sample * (fullH.toLong() / sample) > maxPixels
                    ) sample *= 2
                    if (sample > 1) decoder.setTargetSampleSize(sample)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            // ImageDecoder applies EXIF orientation; keep the decoded aspect and scale up to the
            // full
            // oriented size.
            val swap = (bmp.width > bmp.height) != (fullW > fullH) && fullW != fullH
            val ow = if (swap) fullH else fullW
            val oh = if (swap) fullW else fullH
            return FullDecodeTileSource(bmp, ow, oh)
        }
    }
}
