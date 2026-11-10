package app.luma.core.generation_remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import app.luma.core.data.generation.ImageHeaders
import app.luma.core.data.generation.UploadImage
import app.luma.core.model.InputRole
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** An image ready for the wire: re-encoded, metadata-free. */
class SanitizedImage(
    val bytes: ByteArray,
    val mimeType: String,
    val widthPx: Int,
    val heightPx: Int,
) {
    override fun toString(): String =
        "SanitizedImage($mimeType ${widthPx}x$heightPx, ${bytes.size} B)"
}

/**
 * Last step before the wire (section 3.4): every upload is decoded, resized to `maxEdge` and
 * re-encoded (we never forward original bytes), then passed through [MetadataStripper] so no EXIF,
 * GPS, XMP, IPTC, text chunks, timestamps or ICC profiles leave the device.
 */
interface ImageSanitizer {
    /** Null when [image] is not a decodable image within the size guard. */
    fun sanitize(image: UploadImage, maxEdge: Int): SanitizedImage?

    /** For the synthetic multi-reference probe: whether each ARGB colour is clearly present. */
    fun containsColors(bytes: ByteArray, colors: IntArray): BooleanArray
}

/**
 * Android implementation. Garment cutouts stay PNG (alpha kept); the reference becomes JPEG q90.
 * Runs on the caller's dispatcher (the gateway calls it on Default, off the main thread).
 */
@Inject
@ContributesBinding(AppScope::class)
class BitmapImageSanitizer : ImageSanitizer {
    override fun sanitize(image: UploadImage, maxEdge: Int): SanitizedImage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0 || w.toLong() * h > MAX_SOURCE_PIXELS) return null
        var sample = 1
        while (max(w, h) / (sample * 2) >= maxEdge) sample *= 2
        val decoded =
            BitmapFactory.decodeByteArray(
                image.bytes,
                0,
                image.bytes.size,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                },
            ) ?: return null
        val scale = minOf(1f, maxEdge.toFloat() / max(decoded.width, decoded.height))
        val bitmap =
            if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).roundToInt().coerceAtLeast(1),
                    (decoded.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                )
            } else decoded
        try {
            val png = image.role != InputRole.Person
            val out = ByteArrayOutputStream(bitmap.byteCount / 4)
            val ok =
                if (png) bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                else bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            if (!ok) return null
            val clean = MetadataStripper.strip(out.toByteArray()) ?: return null
            return SanitizedImage(
                clean,
                if (png) "image/png" else "image/jpeg",
                bitmap.width,
                bitmap.height,
            )
        } finally {
            if (bitmap !== decoded) bitmap.recycle()
            decoded.recycle()
        }
    }

    override fun containsColors(bytes: ByteArray, colors: IntArray): BooleanArray {
        val result = BooleanArray(colors.size)
        val bmp =
            BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = 4 },
            ) ?: return result
        try {
            val counts = IntArray(colors.size)
            val step = max(1, minOf(bmp.width, bmp.height) / 64)
            var samples = 0
            var y = 0
            while (y < bmp.height) {
                var x = 0
                while (x < bmp.width) {
                    val p = bmp.getPixel(x, y)
                    samples++
                    for (i in colors.indices) if (near(p, colors[i])) counts[i]++
                    x += step
                }
                y += step
            }
            for (i in colors.indices) result[i] =
                samples > 0 && counts[i] * 100 >= samples // >= 1 %
        } finally {
            bmp.recycle()
        }
        return result
    }

    private fun near(a: Int, b: Int): Boolean =
        abs(Color.red(a) - Color.red(b)) < 70 &&
            abs(Color.green(a) - Color.green(b)) < 70 &&
            abs(Color.blue(a) - Color.blue(b)) < 70

    private companion object {
        const val MAX_SOURCE_PIXELS = 100_000_000L
    }
}

/**
 * Byte-level metadata removal for PNG and JPEG (defence in depth after re-encoding; pure JVM).
 *
 * - PNG: keeps only `IHDR`, `PLTE`, `tRNS`, `sRGB`, `gAMA`, `IDAT`, `IEND`. Drops `eXIf`, `tEXt`,
 *   `zTXt`, `iTXt`, `tIME`, `iCCP`, `pHYs` and every other ancillary chunk.
 * - JPEG: drops `APP1`..`APP15` (EXIF, XMP, ICC, IPTC/Photoshop, ...) and `COM` before the scan.
 * - Anything else (WebP, HEIF, ...): null; callers re-encode to PNG/JPEG first.
 */
object MetadataStripper {
    private val PNG_KEEP = setOf("IHDR", "PLTE", "tRNS", "sRGB", "gAMA", "IDAT", "IEND")

    fun strip(bytes: ByteArray): ByteArray? =
        when (ImageHeaders.sniffMime(bytes)) {
            "image/png" -> stripPng(bytes)
            "image/jpeg" -> stripJpeg(bytes)
            else -> null
        }

    private fun stripPng(b: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(b.size)
        out.write(b, 0, 8)
        var i = 8
        var sawEnd = false
        while (i + 12 <= b.size) {
            val len =
                ((b[i].toInt() and 0xFF) shl 24) or
                    ((b[i + 1].toInt() and 0xFF) shl 16) or
                    ((b[i + 2].toInt() and 0xFF) shl 8) or
                    (b[i + 3].toInt() and 0xFF)
            if (len < 0 || i + 12 + len > b.size) return null
            val type = String(CharArray(4) { (b[i + 4 + it].toInt() and 0xFF).toChar() })
            val total = 12 + len
            if (type in PNG_KEEP) out.write(b, i, total)
            i += total
            if (type == "IEND") {
                sawEnd = true
                break
            }
        }
        return if (sawEnd) out.toByteArray() else null
    }

    private fun stripJpeg(b: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(b.size)
        out.write(0xFF)
        out.write(0xD8)
        var i = 2
        while (i + 4 <= b.size) {
            if (b[i] != 0xFF.toByte()) return null
            val marker = b[i + 1].toInt() and 0xFF
            if (marker == 0xFF) {
                i++ // fill byte
                continue
            }
            if (marker == 0xD9) {
                out.write(b, i, 2)
                return out.toByteArray()
            }
            if (marker in 0xD0..0xD7 || marker == 0x01) {
                out.write(b, i, 2)
                i += 2
                continue
            }
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (len < 2 || i + 2 + len > b.size) return null
            if (marker == 0xDA) {
                // Start of scan: entropy-coded data and everything after are image data.
                out.write(b, i, b.size - i)
                return out.toByteArray()
            }
            val drop = marker in 0xE1..0xEF || marker == 0xFE
            if (!drop) out.write(b, i, 2 + len)
            i += 2 + len
        }
        return null
    }
}
