package app.luma.feature.viewer.cutout

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.luma.core.model.MediaItem
import app.luma.feature.viewer.image.ViewerImageLoader
import java.io.File
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Turns a landed mask into pixels, off the main thread. The photo keeps its original colours; only
 * alpha changes. A hardware preview is copied once to software, because pixel access on a hardware
 * bitmap is not allowed.
 *
 * The mask is the model's square output, stretched to the photo's aspect exactly as the runtime
 * stretched the input; bilinear scaling keeps the edge soft instead of stair-stepped.
 */
object CutoutRender {
    /** Long side of a saved/shared cutout. 2048 is print-clean and bounded in memory. */
    const val MAX_SIDE = 2048

    suspend fun render(cutout: Cutout, item: MediaItem, images: ViewerImageLoader): Bitmap? =
        withContext(Dispatchers.Default) {
            val preview = images.preview(item, MAX_SIDE) ?: return@withContext null
            val source =
                if (preview.config == Bitmap.Config.HARDWARE)
                    preview.copy(Bitmap.Config.ARGB_8888, false) ?: return@withContext null
                else preview
            val w = source.width
            val h = source.height
            if (w <= 0 || h <= 0) return@withContext null
            val pixels = IntArray(w * h)
            source.getPixels(pixels, 0, w, 0, 0, w, h)

            val maskPixels = IntArray(cutout.alpha.size)
            for (i in cutout.alpha.indices) {
                val a = cutout.alpha[i].toInt() and 0xff
                maskPixels[i] = (a shl 24) or 0x00FFFFFF
            }
            val alphaSource =
                Bitmap.createBitmap(
                    maskPixels,
                    cutout.maskWidth,
                    cutout.maskHeight,
                    Bitmap.Config.ARGB_8888,
                )
            val scaled =
                if (cutout.maskWidth == w && cutout.maskHeight == h) alphaSource
                else Bitmap.createScaledBitmap(alphaSource, w, h, true)
            val alphaPixels = IntArray(w * h)
            scaled.getPixels(alphaPixels, 0, w, 0, 0, w, h)
            if (scaled !== alphaSource) scaled.recycle()
            alphaSource.recycle()

            for (i in pixels.indices) {
                val a = (alphaPixels[i] ushr 24) and 0xff
                pixels[i] = (pixels[i] and 0x00FFFFFF) or (a shl 24)
            }
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }

    /**
     * The photo itself, opaque, for the "Copy photo" fallback when the catalog has no content URI
     * to hand the clipboard. Always a private copy: the loader's preview is cached and must never
     * be recycled by the caller. Bounded to [MAX_SIDE] like every other file-side action.
     */
    suspend fun photo(item: MediaItem, images: ViewerImageLoader): Bitmap? =
        withContext(Dispatchers.Default) {
            val preview = images.preview(item, MAX_SIDE) ?: return@withContext null
            preview.copy(Bitmap.Config.ARGB_8888, false)
        }

    /** Bounded encode to PNG bytes; returns null instead of throwing to the caller. */
    fun encodePng(bitmap: Bitmap): ByteArray? = runCatching {
        java.io.ByteArrayOutputStream(1 shl 20).use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) null else out.toByteArray()
        }
    }
        .getOrNull()

    /** A name that says what it is, keeps the photo's stem and never collides. */
    fun fileName(item: MediaItem, revision: Long, now: Long = System.currentTimeMillis()): String {
        val stem = item.displayName.substringBeforeLast('.').take(48).ifBlank { "Photo" }
        return "Cutout_${stem}_${revision}_$now.png"
    }

    /** Decode helper for a cutout file (tests and "View" affordances), never on the main thread. */
    fun decode(file: File): Bitmap? = runCatching {
        BitmapFactory.decodeFile(file.absolutePath)
    }
        .getOrNull()

    /**
     * Long side cap for the overlay's own bitmap preview (not used for save). Kept separate so a
     * future in-place preview never re-decodes the whole file.
     */
    fun overlaySide(viewportLongPx: Int): Int = max(512, viewportLongPx)
}

/** Where a cutout is staged before Share or Copy: app cache, exposed read-only by FileProvider. */
object CutoutStaging {
    private const val DIR = "cutouts"

    fun dir(context: Context): File = File(context.cacheDir, DIR).apply { mkdirs() }

    fun file(context: Context, item: MediaItem, revision: Long): File =
        File(dir(context), CutoutRender.fileName(item, revision))

    fun write(file: File, png: ByteArray): Boolean = runCatching {
        file.parentFile?.mkdirs()
        file.writeBytes(png)
        true
    }
        .getOrDefault(false)

    /** Drop previous staged files; called by the viewer when the cutout is dismissed. */
    fun prune(context: Context, keep: File? = null) {
        val dir = dir(context)
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.forEachIndexed { index, f ->
            if (f != keep && index >= MAX_KEPT) runCatching { f.delete() }
        }
    }

    private const val MAX_KEPT = 3
}
