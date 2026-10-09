package app.luma.core.imageloading

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.net.Uri
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.util.Size
import app.luma.core.common.cancellableBlocking
import app.luma.core.common.traceSection
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** A decode failure the cell can explain (and retry), as opposed to a bug. */
class ThumbnailDecodeException(
    val reason: ThumbnailResult.Failed.Reason,
    cause: Throwable? = null,
) : Exception(reason.name, cause)

/**
 * A finished thumbnail: [display] goes to the memory cache and the screen; [scratch] (a pooled
 * software copy of the same pixels, or null) can be encoded for the disk cache and must then be
 * handed back with [ThumbnailDecoder.release].
 */
class DecodedThumbnail(val display: Bitmap, val scratch: Bitmap?)

/** Turns a source URI or a cached file into a centre-cropped square thumbnail of a given size. */
interface ThumbnailDecoder {
    suspend fun decode(uri: String, sizePx: Int): DecodedThumbnail

    /** Decodes a disk-cache file written by [encode]; null if it is unreadable. */
    fun decodeFile(file: File, sizePx: Int): DecodedThumbnail?

    /** Encodes [bitmap] for the disk cache straight into [out] (no intermediate byte copy). */
    fun encode(bitmap: Bitmap, out: java.io.OutputStream)

    fun release(scratch: Bitmap)
}

/**
 * Platform decoder.
 *
 * - **Source:** `ContentResolver.loadThumbnail`, which uses MediaStore's own thumbnail cache, works
 *   for photos and videos alike (poster frame), honours EXIF orientation and is cancellable through
 *   its `CancellationSignal`. It is asked for twice the cell size so the short side of a landscape
 *   or portrait image still covers the square, then centre-cropped into the cell size exactly: the
 *   cached bitmap holds no pixels that are never shown.
 * - **Pooled scratch:** crops and disk decodes land in recycled software bitmaps (`inBitmap`), so
 *   steady-state scrolling allocates no pixel memory on the Java/native heap for intermediates.
 * - **Hardware display copies:** the scratch is uploaded once, on this decode thread, into a
 *   `HARDWARE` bitmap for display. Drawing it never triggers a texture upload on the RenderThread
 *   mid-fling (the classic first-draw jank of software bitmaps), and its pixels live in graphics
 *   memory rather than the app heap. Falls back to software if the upload fails.
 * - **Synthetic fixtures** (`luma-synthetic://`) are painted procedurally.
 */
class PlatformThumbnailDecoder(context: Context, private val pool: BitmapPool) : ThumbnailDecoder {
    private val resolver: ContentResolver = context.contentResolver
    private val cropPaint =
        object : ThreadLocal<Paint>() {
            override fun initialValue() = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        }

    override suspend fun decode(uri: String, sizePx: Int): DecodedThumbnail {
        if (uri.startsWith(SYNTHETIC_PREFIX)) {
            val scratch = pool.acquire(sizePx)
            traceSection("Thumb.synthetic") { SyntheticThumbnails.paint(uri, scratch) }
            return finish(scratch)
        }
        val signal = CancellationSignal()
        val raw =
            try {
                cancellableBlocking(onCancel = signal::cancel) {
                    traceSection("Thumb.loadThumbnail") {
                        resolver.loadThumbnail(
                            Uri.parse(uri),
                            Size(sizePx * 2, sizePx * 2),
                            signal,
                        )
                    }
                }
            } catch (e: OperationCanceledException) {
                throw CancellationException("thumbnail cancelled").apply { initCause(e) }
            } catch (e: FileNotFoundException) {
                throw ThumbnailDecodeException(ThumbnailResult.Failed.Reason.NotFound, e)
            } catch (e: SecurityException) {
                throw ThumbnailDecodeException(ThumbnailResult.Failed.Reason.AccessRevoked, e)
            } catch (e: IllegalArgumentException) {
                throw ThumbnailDecodeException(ThumbnailResult.Failed.Reason.SourceUnavailable, e)
            } catch (e: IOException) {
                // ImageDecoder.DecodeException is an IOException: corrupt or unsupported bytes.
                throw ThumbnailDecodeException(ThumbnailResult.Failed.Reason.Corrupt, e)
            }
        // The public loadThumbnail decodes with the software allocator; stay defensive anyway.
        val source =
            if (raw.config == Bitmap.Config.HARDWARE) {
                raw.copy(Bitmap.Config.ARGB_8888, false).also { raw.recycle() }
            } else raw
        val scratch = pool.acquire(sizePx)
        traceSection("Thumb.crop") { cropInto(source, scratch) }
        source.recycle()
        return finish(scratch)
    }

    override fun decodeFile(file: File, sizePx: Int): DecodedThumbnail? =
        traceSection("Thumb.decodeDisk") {
            val scratch = pool.acquire(sizePx)
            val options =
                BitmapFactory.Options().apply {
                    inMutable = true
                    inBitmap = scratch
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            val decoded =
                try {
                    BitmapFactory.decodeFile(file.path, options)
                } catch (_: IllegalArgumentException) {
                    null // inBitmap mismatch: treat as a miss and re-create the entry
                }
            if (decoded == null || decoded.width != sizePx || decoded.height != sizePx) {
                pool.release(scratch)
                null
            } else {
                finish(decoded)
            }
        }

    override fun encode(bitmap: Bitmap, out: java.io.OutputStream) {
        traceSection("Thumb.encodeDisk") {
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        }
    }

    override fun release(scratch: Bitmap) = pool.release(scratch)

    private fun finish(scratch: Bitmap): DecodedThumbnail {
        val hardware = traceSection("Thumb.upload") { scratch.copy(Bitmap.Config.HARDWARE, false) }
        return if (hardware != null) DecodedThumbnail(hardware, scratch)
        else DecodedThumbnail(scratch, null) // keep the software bitmap; it leaves the pool
    }

    private fun cropInto(src: Bitmap, dst: Bitmap) {
        val side = minOf(src.width, src.height)
        val left = (src.width - side) / 2
        val top = (src.height - side) / 2
        Canvas(dst)
            .drawBitmap(
                src,
                Rect(left, top, left + side, top + side),
                Rect(0, 0, dst.width, dst.height),
                cropPaint.get(),
            )
    }

    private companion object {
        const val SYNTHETIC_PREFIX = "luma-synthetic://"
        const val JPEG_QUALITY = 88
    }
}

/**
 * Reusable square ARGB_8888 software bitmaps by size, bounded in bytes. Only decode intermediates
 * come from here; display bitmaps never do (they may still be on screen).
 */
class BitmapPool(private val maxBytes: Long) {
    private val free = android.util.SparseArray<ArrayDeque<Bitmap>>()
    private var bytes = 0L

    fun acquire(sizePx: Int): Bitmap {
        synchronized(this) {
            val b = free[sizePx]?.removeLastOrNull()
            if (b != null) {
                bytes -= b.allocationByteCount
                b.eraseColor(0)
                return b
            }
        }
        return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    }

    fun release(bitmap: Bitmap) {
        if (!bitmap.isMutable || bitmap.config != Bitmap.Config.ARGB_8888) return
        synchronized(this) {
            if (bytes + bitmap.allocationByteCount > maxBytes) return
            (free[bitmap.width] ?: ArrayDeque<Bitmap>().also { free.put(bitmap.width, it) })
                .addLast(bitmap)
            bytes += bitmap.allocationByteCount
        }
    }

    fun clear() =
        synchronized(this) {
            free.clear()
            bytes = 0
        }
}

/**
 * Procedural thumbnails for the synthetic library: warm evening palettes (a horizon, a soft sun) so
 * a seeded grid reads like a photo library at a glance, deterministic per item.
 */
internal object SyntheticThumbnails {
    private val skies =
        intArrayOf(
            0xFFF6C89F.toInt(),
            0xFFF2A97E.toInt(),
            0xFFE9B9A0.toInt(),
            0xFFF4D6B0.toInt(),
            0xFFCFD8DC.toInt(),
            0xFFB9CBD6.toInt(),
            0xFFF0C4A8.toInt(),
            0xFFE7CBA9.toInt(),
        )
    private val grounds =
        intArrayOf(
            0xFF7A5A43.toInt(),
            0xFF5E6B73.toInt(),
            0xFF8C6D52.toInt(),
            0xFF4F5D52.toInt(),
            0xFFA67B5B.toInt(),
            0xFF6B5446.toInt(),
            0xFF3F4F5C.toInt(),
            0xFF8A7A63.toInt(),
        )
    private val paints =
        object : ThreadLocal<Paint>() {
            override fun initialValue() = Paint(Paint.ANTI_ALIAS_FLAG)
        }

    fun paint(uri: String, into: Bitmap) {
        val n = uri.substringAfterLast('/').toLongOrNull() ?: uri.hashCode().toLong()
        var h = n * -0x61c8864680b583ebL
        h = h xor (h ushr 31)
        val w = into.width.toFloat()
        val sky = skies[((h ushr 3) and 7).toInt()]
        val ground = grounds[((h ushr 7) and 7).toInt()]
        val horizon = w * (0.45f + ((h ushr 11) and 31) / 100f)
        val canvas = Canvas(into)
        val paint = paints.get()!!
        run {
            paint.shader =
                LinearGradient(0f, 0f, 0f, horizon, sky, lighten(sky), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, horizon, paint)
            val sunX = w * (0.2f + ((h ushr 17) and 63) / 100f)
            val sunY = horizon * (0.35f + ((h ushr 23) and 31) / 100f)
            paint.shader =
                RadialGradient(
                    sunX,
                    sunY,
                    w * 0.22f,
                    0xCCFFF3E0.toInt(),
                    0x00FFF3E0,
                    Shader.TileMode.CLAMP,
                )
            canvas.drawCircle(sunX, sunY, w * 0.22f, paint)
            paint.shader =
                LinearGradient(0f, horizon, 0f, w, ground, darken(ground), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, horizon, w, w, paint)
            paint.shader = null
        }
    }

    private fun lighten(c: Int): Int = blend(c, 0xFFFFFFFF.toInt(), 0.35f)

    private fun darken(c: Int): Int = blend(c, 0xFF000000.toInt(), 0.35f)

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) =
            (((a ushr shift) and 0xFF) * (1 - t) + ((b ushr shift) and 0xFF) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
