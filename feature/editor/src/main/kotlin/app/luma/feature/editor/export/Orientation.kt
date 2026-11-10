package app.luma.feature.editor.export

import android.content.ContentResolver
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import app.luma.feature.editor.recipe.Affine
import java.io.IOException

/**
 * EXIF orientation as a raw -> oriented pixel transform. Region decoders work in raw (stored)
 * pixels while every recipe coordinate is in oriented pixels, so export maps through this. All
 * eight codes are handled, including the mirrored ones (2, 4, 5, 7) that a degrees-only orientation
 * can't express.
 */
object Orientation {
    fun swapsAxes(code: Int): Boolean =
        when (code) {
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_TRANSVERSE,
            ExifInterface.ORIENTATION_ROTATE_270 -> true
            else -> false
        }

    /** Raw [rawW] × [rawH] pixels -> oriented pixels, into [out]. */
    fun rawToOriented(code: Int, rawW: Int, rawH: Int, out: Affine): Affine {
        val w = rawW.toFloat()
        val h = rawH.toFloat()
        out.reset()
        when (code) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> {
                out.a = -1f
                out.e = w
            }
            ExifInterface.ORIENTATION_ROTATE_180 -> {
                out.a = -1f
                out.d = -1f
                out.e = w
                out.f = h
            }
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                out.d = -1f
                out.f = h
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                // x' = y, y' = x
                out.a = 0f
                out.d = 0f
                out.c = 1f
                out.b = 1f
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> {
                // x' = h - y, y' = x
                out.a = 0f
                out.d = 0f
                out.c = -1f
                out.e = h
                out.b = 1f
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                // x' = h - y, y' = w - x
                out.a = 0f
                out.d = 0f
                out.c = -1f
                out.e = h
                out.b = -1f
                out.f = w
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> {
                // x' = y, y' = w - x
                out.a = 0f
                out.d = 0f
                out.c = 1f
                out.b = -1f
                out.f = w
            }
            else -> Unit
        }
        return out
    }

    /** The file's EXIF orientation code; normal when absent or unreadable. Blocking: call on IO. */
    fun read(resolver: ContentResolver, uri: Uri): Int =
        try {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it)
                    .getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        } catch (e: SecurityException) {
            ExifInterface.ORIENTATION_NORMAL
        } catch (e: RuntimeException) {
            // ExifInterface throws runtime exceptions on some malformed files.
            ExifInterface.ORIENTATION_NORMAL
        }
}
