package app.luma.feature.viewer.image

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.traceSection
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.MediaItem
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Platform pixels for the viewer: the grid's memory-cached thumbnail, an ImageDecoder preview
 * (hardware bitmap, EXIF orientation applied by the decoder), and BitmapRegionDecoder tiles.
 *
 * Every decode runs on [io] and checks cancellation before and between the blocking native steps (a
 * native decode itself cannot be interrupted, so the checks keep abandoned work to one step).
 */
@Inject
@ContributesBinding(AppScope::class)
class PlatformViewerImageLoader(
    context: Context,
    private val pipeline: ThumbnailPipeline,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : ViewerImageLoader {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    override fun peekThumbnail(item: MediaItem): Bitmap? =
        // The grid keys thumbnails with rotation 0 (its decoder applies orientation). Asking for
        // 1px accepts whatever size the grid cached: any cached thumb beats an empty frame.
        pipeline.peek(ThumbnailKey(item.id, item.revision, 0), 1, 1)

    override suspend fun preview(item: MediaItem, maxSidePx: Int): Bitmap? {
        if (maxSidePx <= 0) return null
        return withContext(io) {
            val job = currentCoroutineContext()[Job]
            traceSection("Viewer.preview") {
                try {
                    val source = ImageDecoder.createSource(resolver, Uri.parse(item.uri))
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        // Abort before the expensive pixel decode if the page already left.
                        if (job?.isActive == false) throw CancellationException("preview")
                        val w = info.size.width
                        val h = info.size.height
                        val long = maxOf(w, h)
                        if (long > maxSidePx) {
                            // Uniform scale of the reported size, so it holds whichever frame
                            // (raw or oriented) the decoder reports in.
                            val s = maxSidePx.toFloat() / long
                            decoder.setTargetSize(
                                (w * s).roundToInt().coerceAtLeast(1),
                                (h * s).roundToInt().coerceAtLeast(1),
                            )
                        }
                        // Display-only: upload once, no Java heap, no CPU copy on draw.
                        decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
                        decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_DEFAULT
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // IOException, DecodeException, SecurityException (access revoked): the
                    // viewer keeps the thumbnail; failure is quiet by design.
                    null
                }
            }
        }
    }

    override suspend fun openRegions(item: MediaItem): RegionSource? {
        if (!isRegionDecodable(item.mimeType)) return null
        return withContext(io) {
            traceSection("Viewer.openRegions") {
                var pfd: ParcelFileDescriptor? = null
                try {
                    pfd =
                        resolver.openFileDescriptor(Uri.parse(item.uri), "r")
                            ?: return@traceSection null
                    currentCoroutineContext().ensureActive()
                    // The descriptor variant reads lazily from the file; the InputStream variant
                    // copies the whole file into memory first.
                    val decoder =
                        if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(pfd)
                        else
                            @Suppress("DEPRECATION")
                            BitmapRegionDecoder.newInstance(pfd.fileDescriptor, false)
                    PlatformRegionSource(decoder, pfd, item.orientationDegrees, io).also {
                        pfd = null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } finally {
                    runCatching { pfd?.close() }
                }
            }
        }
    }

    internal companion object {
        fun isRegionDecodable(mimeType: String): Boolean =
            when (mimeType.lowercase()) {
                "image/jpeg",
                "image/jpg",
                "image/png",
                "image/webp",
                "image/heif",
                "image/heic" -> true
                else -> false
            }
    }
}

/**
 * One BitmapRegionDecoder for one photo. Decodes are serialized by a fair [Mutex] (the decoder is
 * not safe for concurrent use, and FIFO keeps the caller's centre-out order). Regions are requested
 * in oriented coordinates and mapped back to the stored pixels; each tile is rotated once on [io]
 * so the caller draws it as is.
 */
private class PlatformRegionSource(
    private val decoder: BitmapRegionDecoder,
    private val pfd: ParcelFileDescriptor,
    orientationDegrees: Int,
    private val io: CoroutineDispatcher,
) : RegionSource {
    private val degrees = TileMath.normalizeDegrees(orientationDegrees)
    private val rawW = decoder.width
    private val rawH = decoder.height
    private val mutex = Mutex()
    @Volatile private var closed = false
    private var released = false

    // Guarded by mutex.
    private val raw = FloatArray(4)
    private val rect = Rect()
    private val options =
        BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }

    override val widthPx: Int = if (degrees == 90 || degrees == 270) rawH else rawW
    override val heightPx: Int = if (degrees == 90 || degrees == 270) rawW else rawH

    override suspend fun decode(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        sampleSize: Int,
    ): Bitmap? {
        if (closed) return null
        // Lock on the caller's dispatcher so queue order is launch order.
        mutex.lock()
        try {
            return withContext(io) {
                if (closed) return@withContext null
                currentCoroutineContext().ensureActive()
                TileMath.orientedToRaw(left, top, right, bottom, degrees, raw)
                rect.set(
                    (raw[0] * rawW).roundToInt().coerceIn(0, rawW),
                    (raw[1] * rawH).roundToInt().coerceIn(0, rawH),
                    (raw[2] * rawW).roundToInt().coerceIn(0, rawW),
                    (raw[3] * rawH).roundToInt().coerceIn(0, rawH),
                )
                if (rect.isEmpty) return@withContext null
                options.inSampleSize = sampleSize.coerceAtLeast(1)
                val tile =
                    traceSection("Viewer.decodeTile") {
                        try {
                            decoder.decodeRegion(rect, options)
                        } catch (_: Exception) {
                            null // recycled under us, corrupt region, OOM-guard exceptions
                        }
                    } ?: return@withContext null
                if (degrees == 0) tile else rotate(tile)
            }
        } finally {
            mutex.unlock()
            // close() may have failed its tryLock while this decode held the lock.
            if (closed) releaseIfIdle()
        }
    }

    private fun rotate(tile: Bitmap): Bitmap {
        val m = Matrix().apply { setRotate(degrees.toFloat()) }
        val out = Bitmap.createBitmap(tile, 0, 0, tile.width, tile.height, m, true)
        if (out !== tile) tile.recycle() // never drawn
        return out
    }

    /** Non-blocking: if a decode is running, it releases the decoder when it finishes. */
    override fun close() {
        if (closed) return
        closed = true
        releaseIfIdle()
    }

    private fun releaseIfIdle() {
        if (!mutex.tryLock()) return // the holder releases on its way out
        try {
            release()
        } finally {
            mutex.unlock()
        }
    }

    // Holder of mutex only.
    private fun release() {
        if (released) return
        released = true
        decoder.recycle()
        runCatching { pfd.close() }
    }
}
