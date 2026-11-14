package app.luma.core.imageloading

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.net.Uri
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.util.Size
import androidx.exifinterface.media.ExifInterface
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
 *
 * The bitmap keeps the source's aspect ratio (see [ThumbnailFrame]): the grid centre-crops it into
 * its square cell, and the viewer draws the whole frame as the placeholder for the same photo.
 */
class DecodedThumbnail(val display: Bitmap, val scratch: Bitmap?)

/** Turns a source URI or a cached file into a whole-frame thumbnail of a given short side. */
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
 * - **Photos:** decoded from the source with `ImageDecoder` (EXIF orientation applied, no
 *   front-camera mirror), sampled toward twice the cell size. This is deliberate: some providers'
 *   `loadThumbnail` output is mirrored for certain camera files (confirmed on media 1422: EXIF
 *   orientation 1, yet the provider thumbnail was left/right flipped while the full-image decoder
 *   was not). The whole-frame sizing and disk format stay the same.
 * - **Videos:** `ContentResolver.loadThumbnail` for the poster frame; it is the provider's only
 *   efficient video path and its orientation/mirror behaviour is the platform's poster contract.
 * - **Pooled scratch:** resizes and disk decodes land in recycled software bitmaps (`inBitmap`), so
 *   steady-state scrolling allocates no pixel memory on the Java/native heap for intermediates.
 * - **Hardware display copies:** the scratch is uploaded once, on this decode thread, into a
 *   `HARDWARE` bitmap for display. Drawing it never triggers a texture upload on the RenderThread
 *   mid-fling (the classic first-draw jank of software bitmaps), and its pixels live in graphics
 *   memory rather than the app heap. Falls back to software if the upload fails.
 * - **Synthetic fixtures** (`luma-synthetic://`) are painted procedurally.
 */
class PlatformThumbnailDecoder(context: Context, private val pool: BitmapPool) : ThumbnailDecoder {
    private val resolver: ContentResolver = context.contentResolver
    private val framePaint =
        object : ThreadLocal<Paint>() {
            override fun initialValue() = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        }

    override suspend fun decode(uri: String, sizePx: Int): DecodedThumbnail {
        if (uri.startsWith(SYNTHETIC_PREFIX)) {
            val scratch = pool.acquire(sizePx, sizePx)
            traceSection("Thumb.synthetic") { SyntheticThumbnails.paint(uri, scratch) }
            return finish(scratch)
        }
        val parsed = Uri.parse(uri)
        // `loadThumbnail` is the poster path for videos; photos must not depend on a provider
        // thumbnail that can be mirrored. Unknown MIME types try the image decoder and fall back.
        val mime = runCatching { resolver.getType(parsed) }.getOrNull()
        val video = mime?.startsWith("video/") == true
        if (!video) {
            try {
                return decodeImage(parsed, sizePx)
            } catch (e: ThumbnailDecodeException) {
                // An unknown type may still be a video with no MIME row: fall back only then.
                // A file URI is never a provider video poster.
                if (mime != null || parsed.scheme == "file") throw e
            }
        }
        return decodeProvider(parsed, sizePx)
    }

    /** Photos: BitmapFactory sampled decode plus the EXIF transform, never the provider poster. */
    private fun decodeImage(parsed: Uri, sizePx: Int): DecodedThumbnail {
        val decoded =
            try {
                val bounds =
                    BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                resolver.openInputStream(parsed)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    throw ThumbnailDecodeException(ThumbnailResult.Failed.Reason.Corrupt)
                }
                val longest = maxOf(bounds.outWidth, bounds.outHeight)
                val wanted = (sizePx * 2).coerceAtLeast(1)
                var sample = 1
                while (longest / (sample * 2) >= wanted) sample *= 2
                val options =
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                resolver.openInputStream(parsed)?.use {
                    BitmapFactory.decodeStream(it, null, options)
                } ?: throw ThumbnailDecodeException(ThumbnailResult.Failed.Reason.NotFound)
            } catch (e: FileNotFoundException) {
                throw ThumbnailDecodeException(ThumbnailResult.Failed.Reason.NotFound, e)
            } catch (e: SecurityException) {
                throw ThumbnailDecodeException(ThumbnailResult.Failed.Reason.AccessRevoked, e)
            } catch (e: IllegalArgumentException) {
                throw ThumbnailDecodeException(ThumbnailResult.Failed.Reason.SourceUnavailable, e)
            } catch (e: IOException) {
                throw ThumbnailDecodeException(ThumbnailResult.Failed.Reason.Corrupt, e)
            }
        val orientation =
            try {
                resolver.openInputStream(parsed)?.use {
                    ExifInterface(it)
                        .getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL,
                        )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (_: IOException) {
                ExifInterface.ORIENTATION_NORMAL
            } catch (_: SecurityException) {
                ExifInterface.ORIENTATION_NORMAL
            }
        val source = applyExif(decoded, orientation)
        val size = ThumbnailFrame.sizeFor(source.width, source.height, sizePx)
        val scratch = pool.acquire(size.width, size.height)
        traceSection("Thumb.fit") { fitInto(source, scratch) }
        source.recycle()
        return finish(scratch)
    }

    /** Applies the EXIF orientation exactly once; the provider poster path is what mirrored. */
    private fun applyExif(source: Bitmap, orientation: Int): Bitmap {
        val matrix =
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Matrix().apply { setScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_180 -> Matrix().apply { setRotate(180f) }
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> Matrix().apply { setScale(1f, -1f) }
                ExifInterface.ORIENTATION_TRANSPOSE ->
                    Matrix().apply {
                        setRotate(90f)
                        postScale(-1f, 1f)
                    }
                ExifInterface.ORIENTATION_ROTATE_90 -> Matrix().apply { setRotate(90f) }
                ExifInterface.ORIENTATION_TRANSVERSE ->
                    Matrix().apply {
                        setRotate(-90f)
                        postScale(-1f, 1f)
                    }
                ExifInterface.ORIENTATION_ROTATE_270 -> Matrix().apply { setRotate(-90f) }
                else -> return source
            }
        val oriented = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (oriented !== source) source.recycle()
        return oriented
    }

    /** Videos (and unknown-type fallback): the provider's poster. */
    private suspend fun decodeProvider(parsed: Uri, sizePx: Int): DecodedThumbnail {
        val signal = CancellationSignal()
        val raw =
            try {
                cancellableBlocking(onCancel = signal::cancel) {
                    traceSection("Thumb.loadThumbnail") {
                        resolver.loadThumbnail(
                            parsed,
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
        val size = ThumbnailFrame.sizeFor(source.width, source.height, sizePx)
        val scratch = pool.acquire(size.width, size.height)
        traceSection("Thumb.fit") { fitInto(source, scratch) }
        source.recycle()
        return finish(scratch)
    }

    override fun decodeFile(file: File, sizePx: Int): DecodedThumbnail? =
        traceSection("Thumb.decodeDisk") {
            // The stored frame's aspect is the source's, so the target size is read from the file
            // header first: decoding straight into an exact-size pooled bitmap keeps the cache
            // allocation-free, and a mismatched file is a miss rather than a distorted frame.
            val bounds =
                BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@traceSection null
            val size = ThumbnailFrame.sizeFor(bounds.outWidth, bounds.outHeight, sizePx)
            val scratch = pool.acquire(size.width, size.height)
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
            if (decoded == null || decoded.width != size.width || decoded.height != size.height) {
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
        val hardware = runCatching {
            traceSection("Thumb.upload") { scratch.copy(Bitmap.Config.HARDWARE, false) }
        }.getOrNull()
        return if (hardware != null) DecodedThumbnail(hardware, scratch)
        else DecodedThumbnail(scratch, null) // keep the software bitmap; it leaves the pool
    }

    /** Scales the whole source into the destination (aspect is preserved by its size). */
    private fun fitInto(src: Bitmap, dst: Bitmap) {
        Canvas(dst).drawBitmap(src, null, Rect(0, 0, dst.width, dst.height), framePaint.get())
    }

    private companion object {
        const val SYNTHETIC_PREFIX = "luma-synthetic://"
        const val JPEG_QUALITY = 88
    }
}

/**
 * Reusable ARGB_8888 software bitmaps by exact size, bounded in bytes. Only decode intermediates
 * come from here; display bitmaps never do (they may still be on screen).
 */
class BitmapPool(private val maxBytes: Long) {
    private val free = HashMap<Long, ArrayDeque<Bitmap>>()
    private var bytes = 0L

    fun acquire(width: Int, height: Int): Bitmap {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val key = key(w, h)
        synchronized(this) {
            val b = free[key]?.removeLastOrNull()
            if (b != null) {
                bytes -= b.allocationByteCount
                b.eraseColor(0)
                return b
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    fun acquire(sizePx: Int): Bitmap = acquire(sizePx, sizePx)

    fun release(bitmap: Bitmap) {
        if (!bitmap.isMutable || bitmap.config != Bitmap.Config.ARGB_8888) return
        val key = key(bitmap.width, bitmap.height)
        synchronized(this) {
            if (bytes + bitmap.allocationByteCount > maxBytes) return
            (free[key] ?: ArrayDeque<Bitmap>().also { free[key] = it }).addLast(bitmap)
            bytes += bitmap.allocationByteCount
        }
    }

    fun clear() =
        synchronized(this) {
            free.clear()
            bytes = 0
        }

    private fun key(width: Int, height: Int): Long =
        (width.toLong() shl 32) or (height.toLong() and 0xFFFF_FFFFL)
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
