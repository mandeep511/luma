package app.luma.feature.editor.export

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.IOException

/**
 * Metadata policy for the copy (spec: location removal changes the copy, never the original).
 * - [keepExif] false: no EXIF at all (the platform encoder writes none).
 * - [keepExif] true: capture facts are copied from the original; [removeLocation] drops every GPS
 *   tag. Never copied: the embedded thumbnail (it would leak the uncropped photo), XMP (edit
 *   history, original attachments), maker notes, and anything describing the old geometry.
 *   Orientation is reset to normal (rotation is baked into the pixels) and the size tags describe
 *   the copy.
 */
internal data class MetadataPolicy(val keepExif: Boolean, val removeLocation: Boolean)

/**
 * MediaStore side of Export copy: insert a pending row, write, validate, publish, or delete the row
 * on any failure. Blocking: call on the IO dispatcher.
 */
internal class MediaStoreWriter(private val context: Context) {
    private val resolver: ContentResolver
        get() = context.contentResolver

    /**
     * Inserts an `IS_PENDING = 1` image row. [relativePath] null or not writable for images (for
     * example another app's folder) falls back to `Pictures/Gallery/`.
     */
    fun insertPending(
        displayName: String,
        mime: String,
        relativePath: String?,
        dateTakenMillis: Long?,
    ): Uri {
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun values(path: String) =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, path)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                if (dateTakenMillis != null)
                    put(MediaStore.Images.ImageColumns.DATE_TAKEN, dateTakenMillis)
            }
        val preferred =
            relativePath
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { if (it.endsWith('/')) it else "$it/" }
        if (preferred != null) {
            try {
                resolver.insert(collection, values(preferred))?.let {
                    return it
                }
            } catch (e: IllegalArgumentException) {
                // Not a valid primary directory for images: fall through to the default.
            }
        }
        return resolver.insert(collection, values(FALLBACK_PATH))
            ?: throw IOException("MediaStore refused the copy")
    }

    fun write(uri: Uri, bitmap: Bitmap, format: ResolvedFormat, quality: Int) {
        val compress =
            when (format) {
                ResolvedFormat.Jpeg -> Bitmap.CompressFormat.JPEG
                ResolvedFormat.Png -> Bitmap.CompressFormat.PNG
                ResolvedFormat.Webp ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                        Bitmap.CompressFormat.WEBP_LOSSY
                    else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            }
        val stream =
            resolver.openOutputStream(uri, "w") ?: throw IOException("Can't write the copy")
        stream.use {
            if (!bitmap.compress(compress, quality.coerceIn(1, 100), it))
                throw IOException("Encoding failed")
        }
    }

    /** Applies [policy] to the written copy, reading facts from [sourceUri]. */
    fun writeExif(uri: Uri, sourceUri: Uri, policy: MetadataPolicy, width: Int, height: Int) {
        if (!policy.keepExif) return
        val src = readSource(sourceUri, wantLocation = !policy.removeLocation) ?: return
        resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
            val dst = ExifInterface(pfd.fileDescriptor)
            for (tag in CaptureTags) src.getAttribute(tag)?.let { dst.setAttribute(tag, it) }
            if (!policy.removeLocation) {
                for (tag in LocationTags) src.getAttribute(tag)?.let { dst.setAttribute(tag, it) }
            }
            dst.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString(),
            )
            dst.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, width.toString())
            dst.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, height.toString())
            dst.saveAttributes()
        }
    }

    private fun readSource(uri: Uri, wantLocation: Boolean): ExifInterface? {
        // GPS is redacted from MediaStore reads unless the original is requested, which needs
        // ACCESS_MEDIA_LOCATION. Without it the copy simply has no location.
        val original =
            if (
                wantLocation &&
                    context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) ==
                        PackageManager.PERMISSION_GRANTED
            ) {
                runCatching { MediaStore.setRequireOriginal(uri) }.getOrNull()
            } else {
                null
            }
        for (u in listOfNotNull(original, uri)) {
            try {
                resolver.openInputStream(u)?.use {
                    return ExifInterface(it)
                }
            } catch (e: IOException) {
                // Try the next form.
            } catch (e: SecurityException) {
                // Try the next form.
            } catch (e: RuntimeException) {
                // Malformed metadata: the copy goes without it.
            }
        }
        return null
    }

    /**
     * Re-opens the copy and checks it decodes with the expected size and type, and (when HDR was
     * kept) that the gain map survived. A crop preview alone doesn't prove the file (spec).
     */
    fun validate(
        uri: Uri,
        width: Int,
        height: Int,
        format: ResolvedFormat,
        expectHdr: Boolean,
    ): Boolean {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val stream = resolver.openInputStream(uri) ?: return false
        stream.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth != width || opts.outHeight != height) return false
        if (opts.outMimeType != null && opts.outMimeType != format.mimeType) return false
        if (expectHdr && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val probe =
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { d, _, _ ->
                    d.setTargetSampleSize(16)
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            val ok = probe.hasGainmap()
            probe.recycle()
            return ok
        }
        return true
    }

    /** Clears IS_PENDING; returns the file size. */
    fun publish(uri: Uri): Long {
        val size = resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        if (resolver.update(uri, values, null, null) <= 0)
            throw IOException("Couldn't publish the copy")
        return size
    }

    fun delete(uri: Uri) {
        runCatching { resolver.delete(uri, null, null) }
    }

    companion object {
        const val FALLBACK_PATH = "Pictures/Gallery/"

        private val CaptureTags =
            listOf(
                ExifInterface.TAG_DATETIME,
                ExifInterface.TAG_DATETIME_ORIGINAL,
                ExifInterface.TAG_DATETIME_DIGITIZED,
                ExifInterface.TAG_OFFSET_TIME,
                ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
                ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
                ExifInterface.TAG_SUBSEC_TIME,
                ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
                ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
                ExifInterface.TAG_MAKE,
                ExifInterface.TAG_MODEL,
                ExifInterface.TAG_LENS_MAKE,
                ExifInterface.TAG_LENS_MODEL,
                ExifInterface.TAG_F_NUMBER,
                ExifInterface.TAG_EXPOSURE_TIME,
                ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
                ExifInterface.TAG_FOCAL_LENGTH,
                ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
                ExifInterface.TAG_FLASH,
                ExifInterface.TAG_WHITE_BALANCE,
                ExifInterface.TAG_EXPOSURE_PROGRAM,
                ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
                ExifInterface.TAG_METERING_MODE,
                ExifInterface.TAG_ARTIST,
                ExifInterface.TAG_COPYRIGHT,
                ExifInterface.TAG_IMAGE_DESCRIPTION,
                ExifInterface.TAG_COLOR_SPACE,
            )

        private val LocationTags =
            listOf(
                ExifInterface.TAG_GPS_VERSION_ID,
                ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE,
                ExifInterface.TAG_GPS_LONGITUDE_REF,
                ExifInterface.TAG_GPS_ALTITUDE,
                ExifInterface.TAG_GPS_ALTITUDE_REF,
                ExifInterface.TAG_GPS_TIMESTAMP,
                ExifInterface.TAG_GPS_DATESTAMP,
                ExifInterface.TAG_GPS_PROCESSING_METHOD,
                ExifInterface.TAG_GPS_IMG_DIRECTION,
                ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
            )
    }
}
