package app.luma.feature.all.create

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.Process
import androidx.annotation.WorkerThread
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.MediaRepository
import app.luma.core.model.MediaId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** What was written, so the snackbar can say the truth and offer "View" on the real item. */
data class SavedCollage(
    val uri: Uri,
    val displayName: String,
    val widthPx: Int,
    val heightPx: Int,
)

/** How far the photo may move on each axis, as a fraction of the slot. */
data class PanLimit(val x: Float, val y: Float)

/** Pure pixel geometry shared by the preview and the exporter. */
object CollageExportMath {
    const val MAX_LONG_EDGE: Int = 4096

    fun outputSize(aspect: CollageAspect, longEdge: Int = MAX_LONG_EDGE): Pair<Int, Int> {
        val a = aspect
        val long = longEdge.coerceIn(256, MAX_LONG_EDGE)
        return if (a.w >= a.h) {
            long to (long.toFloat() * a.h / a.w).toInt().coerceAtLeast(1)
        } else {
            (long.toFloat() * a.w / a.h).toInt().coerceAtLeast(1) to long
        }
    }

    /**
     * The drawable square for one slot after the border inset. [gapPx] is the whole gap between two
     * neighbouring photos; each side gives up half of it, so the seam is centred on the layout
     * edge.
     */
    fun slotRect(
        slot: CollageSlot,
        widthPx: Int,
        heightPx: Int,
        gapPx: Float,
    ): RectF = slotRect(slot, widthPx, heightPx, gapPx, RectF())

    /**
     * [slotRect] writing into [out]. The style tiles redraw on every preview arrival and every
     * border-slider tick, so allocating a `RectF` per slot per draw (hundreds per open) is exactly
     * the hot-path allocation the performance rules forbid.
     */
    fun slotRect(
        slot: CollageSlot,
        widthPx: Int,
        heightPx: Int,
        gapPx: Float,
        out: RectF,
    ): RectF {
        // Inner seams are one gap wide (half from each neighbour); the outer margin is a whole
        // gap, so the collage does not look like it was cropped half a border on the edge.
        val half = gapPx / 2f
        val left = if (slot.left <= 0.0001f) gapPx else half
        val top = if (slot.top <= 0.0001f) gapPx else half
        val right = if (slot.right >= 0.9999f) gapPx else half
        val bottom = if (slot.bottom >= 0.9999f) gapPx else half
        out.set(
            slot.left * widthPx + left,
            slot.top * heightPx + top,
            slot.right * widthPx - right,
            slot.bottom * heightPx - bottom,
        )
        return out
    }

    /**
     * Which slot contains a point in canvas pixels, or -1. Uses the same rects the preview and the
     * exporter use, so a drop lands exactly where the visible seam says it will.
     */
    fun slotIndexAt(
        slots: List<CollageSlot>,
        widthPx: Int,
        heightPx: Int,
        gapPx: Float,
        x: Float,
        y: Float,
    ): Int = slots.indexOfFirst { slotRect(it, widthPx, heightPx, gapPx).contains(x, y) }

    /**
     * Rotating an image inside a rectangular slot cuts its corners unless it grows. This is the
     * smallest uniform scale that still covers the slot after [rotationDegrees]; 0/90/180/270 are
     * 1.0, and a square at 45° is √2. The preview and export both call this, so a rotated photo
     * cannot look different in the saved file.
     */
    fun minScaleForRotation(rotationDegrees: Float, widthPx: Float, heightPx: Float): Float {
        if (widthPx <= 0f || heightPx <= 0f) return 1f
        val radians = Math.toRadians(rotationDegrees.toDouble())
        val c = kotlin.math.abs(kotlin.math.cos(radians)).toFloat()
        val s = kotlin.math.abs(kotlin.math.sin(radians)).toFloat()
        val aspect = widthPx / heightPx
        val a = c + s / aspect
        val b = c + s * aspect
        return max(1f, max(a, b))
    }

    /**
     * How far the photo may pan on each axis, as a fraction of that slot dimension. The cover crop
     * itself is the first source of slack: a 3:4 photo in a square slot can already be dragged
     * vertically at scale 1, which is exactly what every collage editor allows and what this one
     * used to refuse (a zero limit made the photo feel undraggable until the user pinched first).
     *
     * The rotated bounds are used, so a twisted photo gets only the slack it really covers.
     */
    fun panLimits(
        srcW: Int,
        srcH: Int,
        dstW: Float,
        dstH: Float,
        effectiveScale: Float,
        rotationDegrees: Float,
    ): PanLimit {
        if (srcW <= 0 || srcH <= 0 || dstW <= 0f || dstH <= 0f) return PanLimit(0f, 0f)
        val base = max(dstW / srcW, dstH / srcH)
        val scale = max(effectiveScale.coerceAtLeast(1f), 1f)
        val drawnW = srcW * base * scale
        val drawnH = srcH * base * scale
        val radians = Math.toRadians(rotationDegrees.toDouble())
        val c = kotlin.math.abs(kotlin.math.cos(radians)).toFloat()
        val s = kotlin.math.abs(kotlin.math.sin(radians)).toFloat()
        val wide = drawnW * c + drawnH * s
        val tall = drawnW * s + drawnH * c
        return PanLimit(
            x = ((wide - dstW) / 2f / dstW).coerceIn(0f, 0.5f),
            y = ((tall - dstH) / 2f / dstH).coerceIn(0f, 0.5f),
        )
    }

    /**
     * One step of the pan a screen reader cannot drag: [dx]/[dy] are fractions of the slot, clamped
     * to the same limits the gesture uses. Returns whether anything moved, so an action that can't
     * move says so instead of silently succeeding.
     */
    fun panFrame(
        frame: CollageFrame,
        dx: Float,
        dy: Float,
        srcW: Int,
        srcH: Int,
        dstW: Float,
        dstH: Float,
    ): Boolean {
        if (dstW <= 0f || dstH <= 0f) return false
        val limit = frameLimit(frame, srcW, srcH, dstW, dstH)
        val x = (frame.offsetX + dx).coerceIn(-limit.x, limit.x)
        val y = (frame.offsetY + dy).coerceIn(-limit.y, limit.y)
        if (x == frame.offsetX && y == frame.offsetY) return false
        frame.offsetX = x
        frame.offsetY = y
        return true
    }

    /**
     * One step of zoom. The pan is re-clamped after the scale changes: zooming out shrinks the
     * slack, and an offset that was legal a moment ago would otherwise show the background through
     * the slot.
     */
    fun zoomFrame(
        frame: CollageFrame,
        factor: Float,
        srcW: Int,
        srcH: Int,
        dstW: Float,
        dstH: Float,
    ): Boolean {
        if (factor <= 0f || dstW <= 0f || dstH <= 0f) return false
        val next = (frame.scale * factor).coerceIn(1f, 4f)
        if (next == frame.scale) return false
        frame.scale = next
        val limit = frameLimit(frame, srcW, srcH, dstW, dstH)
        frame.offsetX = frame.offsetX.coerceIn(-limit.x, limit.x)
        frame.offsetY = frame.offsetY.coerceIn(-limit.y, limit.y)
        return true
    }

    private fun frameLimit(
        frame: CollageFrame,
        srcW: Int,
        srcH: Int,
        dstW: Float,
        dstH: Float,
    ): PanLimit {
        val cover = minScaleForRotation(frame.rotation, dstW, dstH)
        return panLimits(
            srcW = srcW,
            srcH = srcH,
            dstW = dstW,
            dstH = dstH,
            effectiveScale = max(frame.scale, cover),
            rotationDegrees = frame.rotation,
        )
    }

    /**
     * The one transform. It centers the source, applies cover × zoom, rotates around the photo's
     * own centre, then translates by the clamped pan in slot coordinates. Preview draws the exact
     * same matrix into its slot; export draws it into the output pixels.
     */
    fun frameMatrix(
        out: Matrix,
        dst: RectF,
        srcW: Int,
        srcH: Int,
        scale: Float,
        panX: Float,
        panY: Float,
        rotationDegrees: Float,
    ) {
        if (srcW <= 0 || srcH <= 0) {
            out.reset()
            return
        }
        val base = max(dst.width() / srcW, dst.height() / srcH)
        val minScale = minScaleForRotation(rotationDegrees, dst.width(), dst.height())
        val effective = max(scale.coerceIn(1f, 4f), minScale)
        val limit = panLimits(srcW, srcH, dst.width(), dst.height(), effective, rotationDegrees)
        val px = panX.coerceIn(-limit.x, limit.x) * dst.width()
        val py = panY.coerceIn(-limit.y, limit.y) * dst.height()
        out.setTranslate(-srcW / 2f, -srcH / 2f)
        out.postScale(base * effective, base * effective)
        out.postRotate(rotationDegrees)
        out.postTranslate(dst.centerX() + px, dst.centerY() + py)
    }
}

/** One decoder for preview and export, so a framing decision sees the same pixels in both. */
internal object CollageImageDecoder {
    /**
     * Decodes [uri] to roughly [targetEdge] on its long side, applying the catalog's orientation.
     * Bounds are read first, so a huge original is never allocated whole. Caller owns the bitmap.
     */
    @WorkerThread
    fun decode(context: Context, uri: String, targetEdge: Int, orientation: Int): Bitmap? {
        // A source can vanish or refuse to open at any moment: the file was deleted, the card was
        // unmounted, the grant was revoked, or the row points at a scheme this build cannot read.
        // None of those may escape as an exception; a null here is an honest "this slot can't be
        // filled" and keeps the rest of the collage alive.
        //
        // The debug/benchmark fixture library is different: the thumbnail pipeline already paints
        // it procedurally, so painting it here too makes a seeded collage real instead of nine
        // numbered empty slots — and lets a performance run touch no owner photos.
        if (uri.startsWith(SYNTHETIC_PREFIX)) return syntheticPreview(uri, targetEdge)
        val parsed =
            runCatching { Uri.parse(uri) }
                .getOrNull()
                ?.takeIf { it.scheme == "content" || it.scheme == "file" } ?: return null
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // Bounds-only decoding returns **null** by contract, so the result must not be used as the
        // success signal: only opening the stream can fail here. Treating that null as "unreadable"
        // is exactly what made every collage render as empty placeholders.
        val opened = runCatching { resolver.openInputStream(parsed) }.getOrNull() ?: return null
        runCatching { opened.use { BitmapFactory.decodeStream(it, null, bounds) } }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val cap = targetEdge.coerceIn(64, CollageExportMath.MAX_LONG_EDGE)
        // Choose the smallest power of two that brings the decoded long edge *under* the target,
        // not merely close to it. This is the memory bound: a 48 MP source at a 4096 cap decodes at
        // 4000 px, never at the full 8000.
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > cap) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded =
            runCatching {
                resolver.openInputStream(parsed)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            }
                .getOrNull() ?: return null
        if (decoded.width <= 0 || decoded.height <= 0) {
            decoded.recycle()
            return null
        }
        if (orientation % 360 == 0) return decoded
        val matrix = Matrix().apply { postRotate(orientation.toFloat()) }
        return try {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        } catch (_: OutOfMemoryError) {
            null
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    /** `SyntheticMediaSource.URI_SCHEME` without adding a core:media dependency to this feature. */
    private const val SYNTHETIC_PREFIX = "luma-synthetic://"

    /**
     * A deterministic gradient for the fixture library: the same family the thumbnail pipeline
     * paints, at the slot's target edge. No files, no MediaStore, no permission — the fixture rows
     * carry only a key, and the pixels are produced from it.
     */
    private fun syntheticPreview(uri: String, targetEdge: Int): Bitmap? {
        val key = uri.substringAfterLast('/').toLongOrNull() ?: return null
        val portrait = key % 5L == 0L
        val long = targetEdge.coerceIn(64, CollageExportMath.MAX_LONG_EDGE)
        val short = (long * 3 / 4).coerceAtLeast(1)
        val width = if (portrait) short else long
        val height = if (portrait) long else short
        val bitmap =
            runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }.getOrNull()
                ?: return null
        val hue = (key * 47L % 360L).toFloat()
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    LinearGradient(
                        0f,
                        0f,
                        width.toFloat(),
                        height.toFloat(),
                        android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.32f, 0.92f)),
                        android.graphics.Color.HSVToColor(
                            floatArrayOf((hue + 36f) % 360f, 0.45f, 0.62f)
                        ),
                        android.graphics.Shader.TileMode.CLAMP,
                    )
            }
        Canvas(bitmap).drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        return bitmap
    }
}

interface CollageExport {
    /**
     * Renders and publishes a collage. [onProgress] is called with a coarse 0..1 value on the
     * calling coroutine; it is safe to update state from it.
     */
    suspend fun save(
        ids: List<MediaId>,
        session: CollageSession,
        onProgress: (Float) -> Unit,
    ): Outcome<SavedCollage>
}

/**
 * Bounded, sequential exporter. One output bitmap and at most one decoded source at a time; each
 * source is sampled to the slot it will occupy, so a 9-photo collage of 48 MP originals does not
 * allocate nine full-size bitmaps. Writes to an `IS_PENDING` MediaStore row and publishes only
 * after the bytes re-open and validate; a failure deletes the pending row.
 */
@Inject
@ContributesBinding(AppScope::class)
class AndroidCollageExport(
    private val context: Context,
    private val media: MediaRepository,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : CollageExport {
    override suspend fun save(
        ids: List<MediaId>,
        session: CollageSession,
        onProgress: (Float) -> Unit,
    ): Outcome<SavedCollage> =
        withContext(io) {
            // The export is allocation- and CPU-heavy: a 4096 px output bitmap plus a JPEG encode.
            // Run it at background priority so it can never outrank the render thread — the collage
            // has to keep drawing its progress while this finishes. Restored in `finally` so the
            // shared IO pool is not left slow for the rest of the app.
            val previousPriority = Process.getThreadPriority(Process.myTid())
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            try {
                export(ids, session, onProgress)
            } finally {
                Process.setThreadPriority(previousPriority)
            }
        }

    private suspend fun export(
        ids: List<MediaId>,
        session: CollageSession,
        onProgress: (Float) -> Unit,
    ): Outcome<SavedCollage> {
            val items = media.items(ids)
            if (items.size < CollageLayout.MIN_PHOTOS) {
                return Outcome.Failure(LumaError.NotFound)
            }
            val (width, height) = CollageExportMath.outputSize(session.options.aspect)
            val options = session.options
            val slots = CollageLayout.slots(options.template, items.size)
            if (slots.size != items.size) {
                return Outcome.Failure(
                    LumaError.Io("This layout doesn't fit the selected photos.")
                )
            }
            val output =
                try {
                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                } catch (_: OutOfMemoryError) {
                    return Outcome.Failure(
                        LumaError.Io("Not enough memory to render this collage.")
                    )
                }
            val writer = app.luma.core.data.export.MediaStoreImageSink(context)
            var pending: Uri? = null
            var published = false
            return try {
                val canvas = Canvas(output)
                // Every background is opaque, so there is no transparency to preserve. Saying so
                // before the first draw lets Skia skip the alpha channel through the JPEG encoder
                // (no premultiply pass, less encoder working memory) with no visible difference.
                if ((options.background.argb ushr 24) == 0xFF) output.setHasAlpha(false)
                canvas.drawColor(options.background.argb)
                val gap = options.borderFraction * min(width, height)
                val radius = options.radiusFraction * min(width, height)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                val frameMatrix = Matrix()
                items.forEachIndexed { index, item ->
                    val slot = slots[index]
                    val dst =
                        CollageExportMath.slotRect(
                            slot = slot,
                            widthPx = width,
                            heightPx = height,
                            gapPx = gap,
                        )
                    val frame = session.frameFor(item.id)
                    val rotation = frame?.rotation ?: 0f
                    val cover =
                        CollageExportMath.minScaleForRotation(rotation, dst.width(), dst.height())
                    val effective = max(frame?.scale ?: 1f, cover).coerceAtMost(4f)
                    val sampleEdge =
                        max(dst.width(), dst.height()).times(effective).toInt().coerceAtLeast(64)
                    val bitmap =
                        CollageImageDecoder.decode(
                            context = context,
                            uri = item.uri,
                            targetEdge = sampleEdge,
                            orientation = item.orientationDegrees,
                        ) ?: throw IOException("One of these photos can't be read.")
                    try {
                        CollageExportMath.frameMatrix(
                            out = frameMatrix,
                            dst = dst,
                            srcW = bitmap.width,
                            srcH = bitmap.height,
                            scale = frame?.scale ?: 1f,
                            panX = frame?.offsetX ?: 0f,
                            panY = frame?.offsetY ?: 0f,
                            rotationDegrees = rotation,
                        )
                        canvas.save()
                        if (radius > 0.5f) {
                            val clip =
                                Path().apply {
                                    addRoundRect(dst, radius, radius, Path.Direction.CW)
                                }
                            canvas.clipPath(clip)
                        } else {
                            canvas.clipRect(dst)
                        }
                        canvas.drawBitmap(bitmap, frameMatrix, paint)
                        canvas.restore()
                    } finally {
                        bitmap.recycle()
                    }
                    onProgress((index + 1).toFloat() / items.size)
                }
                val name = defaultName()
                val uri =
                    writer.insertPending(
                        displayName = name,
                        widthPx = width,
                        heightPx = height,
                        dateTakenMillis = System.currentTimeMillis(),
                    )
                pending = uri
                writer.writeJpeg(uri, output, quality = 95)
                if (!writer.validate(uri, width, height)) {
                    throw IOException("The saved collage didn't read back at its full size.")
                }
                val bytes = writer.publish(uri)
                published = true
                Outcome.Success(
                    SavedCollage(
                        uri = uri,
                        displayName = name,
                        widthPx = width,
                        heightPx = height,
                    )
                )
            } catch (e: OutOfMemoryError) {
                Outcome.Failure(LumaError.Io("Not enough memory to render this collage."))
            } catch (e: SecurityException) {
                Outcome.Failure(LumaError.AccessRevoked)
            } catch (e: IOException) {
                Outcome.Failure(LumaError.Io(e.message))
            } finally {
                output.recycle()
                val uri = pending
                if (uri != null && !published) {
                    withContext(NonCancellable) { writer.delete(uri) }
                }
            }
        }

    private fun defaultName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "Collage-$stamp.jpg"
    }
}
