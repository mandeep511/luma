package app.luma.core.data.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.IOException

/**
 * One pending-row discipline for images Gallery creates: reserve, write JPEG, read the bytes back,
 * publish. Used by the collage exporter and the video-frame exporter, so neither can quietly ship a
 * half-written or wrong-size row. The original is never opened for writing.
 *
 * Call from an IO dispatcher. One instance is cheap; it holds only the resolver.
 */
class MediaStoreImageSink(context: Context) {
    private val resolver = context.contentResolver

    fun insertPending(
        displayName: String,
        widthPx: Int,
        heightPx: Int,
        dateTakenMillis: Long,
        relativePath: String = "Pictures/Gallery",
        mimeType: String = "image/jpeg",
    ): Uri {
        val values =
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Images.Media.DATE_TAKEN, dateTakenMillis)
                put(MediaStore.Images.Media.WIDTH, widthPx)
                put(MediaStore.Images.Media.HEIGHT, heightPx)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
        return resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Can't reserve a place for the image.")
    }

    fun writeJpeg(uri: Uri, bitmap: Bitmap, quality: Int = 95) {
        resolver.openOutputStream(uri)?.use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                throw IOException("The image couldn't be encoded.")
            }
        } ?: throw IOException("Can't write the image.")
    }

    /**
     * True only when the row reopens and reports exactly the pixels we meant to write.
     *
     * Bounds-only decoding returns **null** by contract, so the stream open is the only failure
     * signal here. Using the decode result as one made every validation fail and every save delete
     * its own pending row.
     */
    fun validate(uri: Uri, widthPx: Int, heightPx: Int): Boolean {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val stream = runCatching { resolver.openInputStream(uri) }.getOrNull() ?: return false
        runCatching { stream.use { BitmapFactory.decodeStream(it, null, opts) } }
        return opts.outWidth == widthPx && opts.outHeight == heightPx
    }

    /** Makes the row visible and returns its byte size (0 when the provider hides it). */
    fun publish(uri: Uri): Long {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                null,
                null,
            )
        }
        return resolver.query(uri, arrayOf(MediaStore.Images.Media.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        } ?: 0L
    }

    fun delete(uri: Uri) {
        runCatching { resolver.delete(uri, null, null) }
    }
}
