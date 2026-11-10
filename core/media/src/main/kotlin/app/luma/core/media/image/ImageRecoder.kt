package app.luma.core.media.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.traceSection
import app.luma.core.model.NormBox
import dev.zacsweers.metro.Inject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** A re-encoded image: bytes plus final dimensions. No EXIF, GPS or XMP survives a re-encode. */
class EncodedImage(val bytes: ByteArray, val widthPx: Int, val heightPx: Int)

enum class EncodeFormat {
    Jpeg,
    Png,
}

/**
 * Bounded decode-crop-encode for private copies (reference photos, garment cutouts). Decodes with
 * `ImageDecoder` at a target size so peak memory is bounded by [maxLongEdgePx] of the *crop*,
 * applies EXIF orientation (so [NormBox]es are in displayed coordinates), and re-encodes with
 * `Bitmap.compress`, which writes no metadata. IO + decode run on [io]; never on Main.
 */
@Inject
class ImageRecoder(
    private val context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) {
    suspend fun recode(
        uri: String,
        crop: NormBox?,
        maxLongEdgePx: Int,
        format: EncodeFormat = EncodeFormat.Jpeg,
        quality: Int = 90,
    ): EncodedImage? =
        withContext(io) {
            traceSection("Image.recode") {
                val source =
                    try {
                        if (uri.startsWith("file:") || uri.startsWith("/")) {
                            ImageDecoder.createSource(File(Uri.parse(uri).path ?: uri))
                        } else {
                            ImageDecoder.createSource(context.contentResolver, Uri.parse(uri))
                        }
                    } catch (_: IllegalArgumentException) {
                        return@traceSection null
                    }
                val bitmap =
                    try {
                        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            decoder.isMutableRequired = false
                            val w = info.size.width
                            val h = info.size.height
                            val box = (crop ?: NormBox.Full).clamped()
                            val cropW = max(1f, box.width * w)
                            val cropH = max(1f, box.height * h)
                            val scale = minOf(1f, maxLongEdgePx / max(cropW, cropH))
                            val tw = max(1, (w * scale).roundToInt())
                            val th = max(1, (h * scale).roundToInt())
                            decoder.setTargetSize(tw, th)
                            if (crop != null) {
                                decoder.crop =
                                    Rect(
                                        (box.left * tw).roundToInt().coerceIn(0, tw - 1),
                                        (box.top * th).roundToInt().coerceIn(0, th - 1),
                                        (box.right * tw).roundToInt().coerceIn(1, tw),
                                        (box.bottom * th).roundToInt().coerceIn(1, th),
                                    )
                            }
                        }
                    } catch (_: IOException) {
                        return@traceSection null
                    } catch (_: SecurityException) {
                        return@traceSection null
                    } catch (_: OutOfMemoryError) {
                        return@traceSection null
                    }
                try {
                    val out = ByteArrayOutputStream(bitmap.byteCount / 8)
                    val ok =
                        when (format) {
                            EncodeFormat.Jpeg ->
                                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                            EncodeFormat.Png -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                    if (!ok) null else EncodedImage(out.toByteArray(), bitmap.width, bitmap.height)
                } finally {
                    bitmap.recycle()
                }
            }
        }

    /** Display size of an image without decoding pixels; null when unreadable. */
    suspend fun size(uri: String): Pair<Int, Int>? =
        withContext(io) {
            try {
                val opts =
                    android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(Uri.parse(uri))?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, opts)
                }
                if (opts.outWidth > 0) opts.outWidth to opts.outHeight else null
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }

    private fun NormBox.clamped(): NormBox {
        val l = left.coerceIn(0f, 1f)
        val t = top.coerceIn(0f, 1f)
        val r = right.coerceIn(l, 1f)
        val b = bottom.coerceIn(t, 1f)
        return if (r - l < 1e-4f || b - t < 1e-4f) NormBox.Full else NormBox(l, t, r, b)
    }
}
