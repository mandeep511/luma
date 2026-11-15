package app.luma.core.ml.pipeline

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.models.Geometry
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Decode and preprocessing for the `:ml` process (section 3.1-3.2). Runs only inside Decode-lane
 * quanta. The cheapest decode is the one the grid already did: the disk thumbnail is used whenever
 * it is at least the needed size; otherwise ImageDecoder decodes straight to the target size (DCT
 * downscale), software allocator, EXIF orientation applied.
 *
 * The thumbnail's size is read from its header ([BitmapFactory.Options.inJustDecodeBounds]) before
 * deciding, because the old code decoded the thumbnail first and then threw it away whenever it was
 * too small. Face detection (1280) and face embedding (1600) are always too small, so that wasted a
 * full thumbnail decode on every face-bearing photo, twice.
 */
class ImageSource(private val resolver: ContentResolver) {
    /** Bitmap whose longer side is about [maxSide] (never upscaled). Caller recycles it. */
    fun decode(ref: AssetRef, maxSide: Int): Bitmap {
        val need = minOf(maxSide, max(ref.width, ref.height))
        ref.thumbnailPath?.let { path ->
            val f = File(path)
            if (f.isFile && ThumbnailFit.decide(longestSideOf(f), need) != ThumbnailUse.Skip) {
                val thumb = decodeSource(ImageDecoder.createSource(f), maxSide)
                if (max(thumb.width, thumb.height) >= need) return thumb
                thumb.recycle()
            }
        }
        return decodeSource(ImageDecoder.createSource(resolver, Uri.parse(ref.uri)), maxSide)
    }

    /** Longest side from the image header only (no pixels decoded); [-1] if unreadable. */
    private fun longestSideOf(f: File): Int {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        return try {
            BitmapFactory.decodeFile(f.absolutePath, opts)
            max(opts.outWidth, opts.outHeight)
        } catch (t: Throwable) {
            -1
        }
    }

    private fun decodeSource(src: ImageDecoder.Source, maxSide: Int): Bitmap =
        ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val longer = max(w, h)
            if (longer > maxSide) {
                val s = maxSide.toFloat() / longer
                decoder.setTargetSize(
                    (w * s).roundToInt().coerceAtLeast(1),
                    (h * s).roundToInt().coerceAtLeast(1),
                )
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
        }

    /**
     * Encoded bytes for the LiteRT-LM image input (it scales/patchifies internally): the grid
     * thumbnail file as-is when present, else a [maxSide] JPEG re-encode.
     */
    fun encodedForEmbedding(ref: AssetRef, maxSide: Int = 512): ByteArray {
        ref.thumbnailPath?.let { path ->
            val f = File(path)
            if (f.isFile && f.length() < 2L * 1024 * 1024) return f.readBytes()
        }
        val bmp = decode(ref, maxSide)
        try {
            val out = ByteArrayOutputStream(64 * 1024)
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            return out.toByteArray()
        } finally {
            bmp.recycle()
        }
    }
}

/**
 * Whether a disk thumbnail can satisfy a decode request, decided from its header size alone.
 *
 * [ImageSource.decode] used to decode the thumbnail and then check. That check costs a full decode
 * of a cached file on every request, and the face paths (1280, 1600) reject it every time, so the
 * wasted work is guaranteed rather than occasional. This is a pure decision so it can be tested
 * without Android.
 */
internal enum class ThumbnailUse {
    /** The thumbnail is at least the needed side: decode it and use it. */
    Decode,

    /** Known too small: skip it and decode the original. */
    Skip,

    /** Size unknown (missing header, unreadable file): decode and check, as before. */
    Try,
}

internal object ThumbnailFit {
    fun decide(thumbLongSide: Int, neededSide: Int): ThumbnailUse =
        when {
            thumbLongSide <= 0 -> ThumbnailUse.Try
            thumbLongSide >= neededSide -> ThumbnailUse.Decode
            else -> ThumbnailUse.Skip
        }
}

/** Fixed-size float buffers reused across quanta (no per-asset churn in the `:ml` heap). */
object FloatPool {
    private val free = HashMap<Int, ArrayDeque<FloatArray>>()

    @Synchronized
    fun take(size: Int): FloatArray = free[size]?.removeFirstOrNull() ?: FloatArray(size)

    @Synchronized
    fun give(a: FloatArray) {
        val q = free.getOrPut(a.size) { ArrayDeque() }
        if (q.size < 4) q.addLast(a)
    }

    @Synchronized fun clear() = free.clear()
}

/** Letterbox mapping from model input pixels back to normalized image coordinates. */
class Letterbox(val scale: Float, val padX: Float, val padY: Float, val srcW: Int, val srcH: Int) {
    fun normX(x: Float): Float = ((x - padX) / scale / srcW).coerceIn(0f, 1f)

    fun normY(y: Float): Float = ((y - padY) / scale / srcH).coerceIn(0f, 1f)

    /** Model-input pixel to source pixel before the final normalization. */
    fun pixelX(x: Float): Float = (x - padX) / scale

    fun pixelY(y: Float): Float = (y - padY) / scale
}

/**
 * How the decoded bitmap is fitted to the detector's square input.
 *
 * [Stretch] is the shipped path and the fallback. [Letterbox] preserves aspect (grey pad) and is an
 * experiment: the report in `docs/research/face-experiments-2026-11-13.md` shows a promising
 * three-pair delta on public faces, which is not enough to adopt. Both use the same normalized
 * output contract; only the inverse from detector pixels differs.
 */
enum class FaceDetectorGeometry {
    Stretch,
    Letterbox,
}

object Tensors {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Draws [src] into a [size]^2 grey canvas, preserving aspect. */
    private fun letterboxPixels(src: Bitmap, size: Int): Pair<IntArray, Letterbox> {
        val s = size.toFloat() / max(src.width, src.height)
        val w = (src.width * s).roundToInt()
        val h = (src.height * s).roundToInt()
        val px = (size - w) / 2f
        val py = (size - h) / 2f
        val canvasBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(canvasBmp).apply {
            drawColor(0xFF727272.toInt())
            drawBitmap(
                src,
                Matrix().apply {
                    setScale(s, s)
                    postTranslate(px, py)
                },
                paint,
            )
        }
        val pixels = IntArray(size * size)
        canvasBmp.getPixels(pixels, 0, size, 0, 0, size, size)
        canvasBmp.recycle()
        return pixels to Letterbox(s, px, py, src.width, src.height)
    }

    /** Aspect-preserving letterbox into a [size]^2 canvas (grey pad), RGB 0..1 NHWC. */
    fun letterboxRgb01(src: Bitmap, size: Int, out: FloatArray): Letterbox {
        val (pixels, mapping) = letterboxPixels(src, size)
        for (i in pixels.indices) {
            val p = pixels[i]
            out[i * 3] = ((p shr 16) and 0xff) / 255f
            out[i * 3 + 1] = ((p shr 8) and 0xff) / 255f
            out[i * 3 + 2] = (p and 0xff) / 255f
        }
        return mapping
    }

    /**
     * Aspect-preserving letterbox into a [size]^2 canvas (grey pad), BGR 0..255 NCHW: the YuNet
     * detector's convention. The returned mapping is the exact inverse for its output coordinates.
     */
    fun letterboxBgr255(src: Bitmap, size: Int, out: FloatArray): Letterbox {
        val (pixels, mapping) = letterboxPixels(src, size)
        val plane = size * size
        for (i in pixels.indices) {
            val p = pixels[i]
            out[i] = (p and 0xff).toFloat()
            out[plane + i] = ((p shr 8) and 0xff).toFloat()
            out[2 * plane + i] = ((p shr 16) and 0xff).toFloat()
        }
        return mapping
    }

    /**
     * Stretched resize to [size]^2, NCHW, `(v/255 - mean) / std` per channel ([bgr] swaps order,
     * [raw255] skips normalization: YuNet wants BGR 0..255).
     */
    fun nchw(
        src: Bitmap,
        size: Int,
        out: FloatArray,
        mean: FloatArray,
        std: FloatArray,
        bgr: Boolean = false,
        raw255: Boolean = false,
    ) {
        val scaled =
            if (src.width == size && src.height == size) src
            else Bitmap.createScaledBitmap(src, size, size, true)
        val pixels = IntArray(size * size)
        scaled.getPixels(pixels, 0, size, 0, 0, size, size)
        if (scaled !== src) scaled.recycle()
        fillNchw(pixels, size * size, out, mean, std, bgr, raw255)
    }

    internal fun fillNchw(
        pixels: IntArray,
        plane: Int,
        out: FloatArray,
        mean: FloatArray,
        std: FloatArray,
        bgr: Boolean,
        raw255: Boolean,
    ) {
        for (i in 0 until plane) {
            val p = pixels[i]
            val r = ((p shr 16) and 0xff).toFloat()
            val g = ((p shr 8) and 0xff).toFloat()
            val b = (p and 0xff).toFloat()
            val c0 = if (bgr) b else r
            val c2 = if (bgr) r else b
            if (raw255) {
                out[i] = c0
                out[plane + i] = g
                out[2 * plane + i] = c2
            } else {
                out[i] = (c0 / 255f - mean[0]) / std[0]
                out[plane + i] = (g / 255f - mean[1]) / std[1]
                out[2 * plane + i] = (c2 / 255f - mean[2]) / std[2]
            }
        }
    }

    /** ArcFace alignment: similarity warp of 5 landmarks (source pixels) onto the 112 template. */
    fun alignedFace(src: Bitmap, landmarks: FloatArray, out: FloatArray) {
        val t = Geometry.similarity(landmarks, Geometry.ARCFACE_TEMPLATE)
        val m = Matrix()
        m.setValues(floatArrayOf(t[0], -t[1], t[2], t[1], t[0], t[3], 0f, 0f, 1f))
        val crop = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
        Canvas(crop).drawBitmap(src, m, paint)
        // InsightFace's ONNX reference path calls blobFromImages(..., swapRB=True) with
        // mean=std=127.5, so both shipped ArcFace graphs (buffalo_s and buffalo_l `w600k_r50`)
        // expect RGB in [-1, 1]. Feeding BGR is a silent contract break: measured on device, only
        // 34% of same-person pairs cleared the old threshold while 5.7% of different-person pairs
        // did (weak separation -> split identities). Verify any future embedder against its card,
        // then assert parity numerically before shipping.
        nchw(crop, 112, out, HALF, HALF, bgr = false)
        crop.recycle()
    }

    val IMAGENET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    val IMAGENET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    val HALF = floatArrayOf(0.5f, 0.5f, 0.5f)
    val ZERO = floatArrayOf(0f, 0f, 0f)
    val ONE = floatArrayOf(1f, 1f, 1f)
}
