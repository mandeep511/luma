package app.luma.feature.people.data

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
import android.util.LruCache
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.traceSection
import app.luma.core.imageloading.ThumbnailSizes
import app.luma.core.model.NormBox
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Pixels for People: face crops for covers and avatars, and the whole photo for review.
 *
 * Contract (same as the thumbnail pipeline): [peekFace] is synchronous, allocation-free and
 * main-safe (memory cache only); the suspend functions decode off the main thread and stop when the
 * caller's coroutine is cancelled (between native steps).
 */
interface FaceImageLoader {
    fun peekFace(key: FaceCropKey): Bitmap?

    /** A square crop around [ref]'s face, at least [FaceCropKey.sizePx] on a side when possible. */
    suspend fun face(ref: FaceRef, key: FaceCropKey): Bitmap?

    /**
     * The whole displayed photo, scaled to fit [maxSidePx]. Not cached (one review photo at a
     * time).
     */
    suspend fun photo(uri: String, maxSidePx: Int): Bitmap?

    companion object {
        /**
         * The cache key for [ref] drawn at [sizePx] (quantized so neighbour sizes share entries).
         */
        fun keyFor(ref: FaceRef, sizePx: Int): FaceCropKey =
            FaceCropKey(ref.faceId, ref.revision, ThumbnailSizes.bucketFor(sizePx))
    }
}

/**
 * Platform implementation. Face crops come from [BitmapRegionDecoder] when the orientation is known
 * (only the face's neighbourhood is decoded, so a 12 MP photo costs a few hundred KB), otherwise
 * from a bounded ImageDecoder pass that applies EXIF orientation itself. At most [DECODE_PERMITS]
 * decodes run at once; finished crops live in a byte-bounded LRU and are uploaded to hardware
 * bitmaps so drawing never uploads a texture mid-scroll.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class PlatformFaceImageLoader(
    context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : FaceImageLoader {
    private val resolver: ContentResolver = context.applicationContext.contentResolver
    private val gate = Semaphore(DECODE_PERMITS)
    private val cache =
        object : LruCache<FaceCropKey, Bitmap>(CACHE_BYTES) {
            override fun sizeOf(key: FaceCropKey, value: Bitmap): Int = value.allocationByteCount
        }

    override fun peekFace(key: FaceCropKey): Bitmap? = cache.get(key)

    override suspend fun face(ref: FaceRef, key: FaceCropKey): Bitmap? {
        cache.get(key)?.let {
            return it
        }
        return gate.withPermit {
            withContext(io) {
                cache.get(key)
                    ?: traceSection("People.faceCrop") { decodeFace(ref, key.sizePx) }
                        ?.let(::toDisplay)
                        ?.also { cache.put(key, it) }
            }
        }
    }

    override suspend fun photo(uri: String, maxSidePx: Int): Bitmap? {
        if (maxSidePx <= 0) return null
        return withContext(io) {
            traceSection("People.reviewPhoto") {
                if (SyntheticPeople.isSynthetic(uri)) {
                    return@traceSection toDisplay(
                        SyntheticPeople.scene(SyntheticPeople.seedOf(uri), maxSidePx)
                    )
                }
                val job = currentCoroutineContext()[Job]
                try {
                    val source = ImageDecoder.createSource(resolver, Uri.parse(uri))
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        if (job?.isActive == false) throw CancellationException("review photo")
                        val long = max(info.size.width, info.size.height)
                        if (long > maxSidePx) {
                            val s = maxSidePx.toFloat() / long
                            decoder.setTargetSize(
                                (info.size.width * s).roundToInt().coerceAtLeast(1),
                                (info.size.height * s).roundToInt().coerceAtLeast(1),
                            )
                        }
                        decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    private suspend fun decodeFace(ref: FaceRef, sizePx: Int): Bitmap? {
        if (SyntheticPeople.isSynthetic(ref.uri)) {
            return SyntheticPeople.portrait(ref.mediaId * 31 + ref.faceId, sizePx)
        }
        if (ref.orientationDegrees != FaceRef.ORIENTATION_UNKNOWN) {
            regionCrop(ref, sizePx)?.let {
                return it
            }
        }
        currentCoroutineContext().ensureActive()
        return decoderCrop(ref, sizePx)
    }

    /** Decodes only the crop square from the stored pixels, then rotates it upright. */
    private suspend fun regionCrop(ref: FaceRef, sizePx: Int): Bitmap? {
        val pfd =
            try {
                resolver.openFileDescriptor(Uri.parse(ref.uri), "r")
            } catch (_: Exception) {
                null
            } ?: return null
        try {
            val decoder =
                try {
                    if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(pfd)
                    else
                        @Suppress("DEPRECATION")
                        BitmapRegionDecoder.newInstance(pfd.fileDescriptor, false)
                } catch (_: Exception) {
                    null
                } ?: return null
            try {
                currentCoroutineContext().ensureActive()
                val degrees = FaceFraming.normalizeDegrees(ref.orientationDegrees)
                val rawW = decoder.width
                val rawH = decoder.height
                val swap = FaceFraming.swapsAxes(degrees)
                val dispW = if (swap) rawH else rawW
                val dispH = if (swap) rawW else rawH
                val crop = FaceFraming.squareCrop(ref.box, dispW, dispH)
                val raw = FaceFraming.orientedToRaw(crop, degrees)
                val rect =
                    Rect(
                        (raw.left * rawW).roundToInt().coerceIn(0, rawW - 1),
                        (raw.top * rawH).roundToInt().coerceIn(0, rawH - 1),
                        (raw.right * rawW).roundToInt().coerceIn(1, rawW),
                        (raw.bottom * rawH).roundToInt().coerceIn(1, rawH),
                    )
                if (rect.width() <= 0 || rect.height() <= 0) return null
                val options =
                    BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                        inSampleSize = FaceFraming.sampleSize(rect.width(), sizePx)
                    }
                val region = decoder.decodeRegion(rect, options) ?: return null
                currentCoroutineContext().ensureActive()
                val upright =
                    if (degrees == 0) region
                    else {
                        val m = Matrix().apply { postRotate(degrees.toFloat()) }
                        Bitmap.createBitmap(region, 0, 0, region.width, region.height, m, true)
                            .also {
                                if (it !== region) region.recycle()
                            }
                    }
                return scaleDown(upright, sizePx)
            } finally {
                decoder.recycle()
            }
        } finally {
            runCatching { pfd.close() }
        }
    }

    /** Fallback: a bounded oriented decode, then the crop. */
    private suspend fun decoderCrop(ref: FaceRef, sizePx: Int): Bitmap? {
        val job = currentCoroutineContext()[Job]
        val full =
            try {
                val source = ImageDecoder.createSource(resolver, Uri.parse(ref.uri))
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    if (job?.isActive == false) throw CancellationException("face crop")
                    val long = max(info.size.width, info.size.height)
                    if (long > FALLBACK_MAX_SIDE) {
                        val s = FALLBACK_MAX_SIDE.toFloat() / long
                        decoder.setTargetSize(
                            (info.size.width * s).roundToInt().coerceAtLeast(1),
                            (info.size.height * s).roundToInt().coerceAtLeast(1),
                        )
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return null
        val crop: NormBox = FaceFraming.squareCrop(ref.box, full.width, full.height)
        val x = (crop.left * full.width).roundToInt().coerceIn(0, full.width - 1)
        val y = (crop.top * full.height).roundToInt().coerceIn(0, full.height - 1)
        val side =
            (crop.width * full.width)
                .roundToInt()
                .coerceIn(1, minOf(full.width - x, full.height - y))
        val cut = Bitmap.createBitmap(full, x, y, side, side)
        if (cut !== full) full.recycle()
        return scaleDown(cut, sizePx)
    }

    private fun scaleDown(src: Bitmap, sizePx: Int): Bitmap {
        if (src.width <= sizePx * 3 / 2) return src
        val out =
            Bitmap.createScaledBitmap(
                src,
                sizePx,
                (src.height * sizePx / src.width).coerceAtLeast(1),
                true,
            )
        if (out !== src) src.recycle()
        return out
    }

    /** Uploads once on the decode thread; keeps the software bitmap if the upload fails. */
    private fun toDisplay(src: Bitmap): Bitmap {
        if (src.config == Bitmap.Config.HARDWARE) return src
        val hw = runCatching { src.copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: return src
        src.recycle()
        return hw
    }

    private companion object {
        const val DECODE_PERMITS = 2
        /** About 60 covers at 340px (ARGB_8888, ~460 KB each). */
        const val CACHE_BYTES = 28 * 1024 * 1024
        const val FALLBACK_MAX_SIDE = 1600
    }
}
