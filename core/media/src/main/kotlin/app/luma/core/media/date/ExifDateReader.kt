package app.luma.core.media.date

import android.content.Context
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import app.luma.core.common.traceSection
import dev.zacsweers.metro.Inject
import java.io.IOException
import java.time.ZoneId

/**
 * Reads the EXIF capture time of one item. Opens the file, so it only runs in the lazy EXIF
 * backfill pass (items whose source reported no capture time), never during the main scan and never
 * on the main thread.
 */
fun interface ExifDateSource {
    /** Epoch millis, or null when the item has no usable EXIF date (or cannot be read). */
    fun read(uri: String, mimeType: String): Long?
}

@Inject
class ExifDateReader(private val context: Context) : ExifDateSource {
    override fun read(uri: String, mimeType: String): Long? {
        if (!ExifInterface.isSupportedMimeType(mimeType)) return null
        return traceSection("Exif.readDate") {
            try {
                context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { pfd ->
                    val exif = ExifInterface(pfd.fileDescriptor)
                    ExifDates.parse(
                        dateTime =
                            exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                                ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED),
                        offset = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL),
                        subSec = exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL),
                        fallbackZone = ZoneId.systemDefault(),
                    )
                }
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: UnsupportedOperationException) {
                null
            }
        }
    }
}
