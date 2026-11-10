package app.luma.core.media.metadata

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.traceSection
import app.luma.core.media.date.ExifDates
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.IOException
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Everything the details sheet reads from inside a file, in one pass. Pure value type: the catalog
 * caches it per (media id, revision) so the file is opened at most once per revision.
 */
data class MetadataSnapshot(
    val make: String? = null,
    val model: String? = null,
    val lens: String? = null,
    val focalLengthMm: Float? = null,
    val focalLength35mm: Int? = null,
    val fNumber: Float? = null,
    val exposureSeconds: Double? = null,
    val iso: Int? = null,
    val exposureBias: Float? = null,
    val flashFired: Boolean? = null,
    val whiteBalance: String? = null,
    val software: String? = null,
    /** EXIF DateTimeOriginal as epoch millis (zone: [utcOffsetSeconds], else the device zone). */
    val takenMillis: Long? = null,
    /** True when [takenMillis] came with OffsetTimeOriginal. */
    val takenHasOffset: Boolean = false,
    val utcOffsetSeconds: Int? = null,
    /** XMP CreateDate or video `creation_time`, epoch millis. */
    val fileMetadataMillis: Long? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
    val accuracyMeters: Float? = null,
    val colorSpace: String? = null,
    val ultraHdr: Boolean = false,
    val motionPhoto: Boolean = false,
    /** True when the reader opened the file and found an EXIF block at all. */
    val hasExif: Boolean = false,
    /** Readable bytes when the file is shorter than it declares; null when intact or unknown. */
    val truncatedReadableBytes: Long? = null,
)

/** Reads [MetadataSnapshot]s. Opens files, so it only ever runs on IO. */
interface MetadataSource {
    suspend fun read(uri: String, mimeType: String, video: Boolean): MetadataSnapshot?
}

@Inject
@ContributesBinding(AppScope::class)
class MediaMetadataReader(
    private val context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : MetadataSource {
    override suspend fun read(uri: String, mimeType: String, video: Boolean): MetadataSnapshot? =
        withContext(io) {
            try {
                if (video) readVideo(uri) else readImage(uri, mimeType)
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: UnsupportedOperationException) {
                null
            } catch (_: RuntimeException) {
                // MediaMetadataRetriever throws plain RuntimeException on unreadable files.
                null
            }
        }

    private fun readImage(uri: String, mimeType: String): MetadataSnapshot? {
        if (!ExifInterface.isSupportedMimeType(mimeType)) return MetadataSnapshot()
        return traceSection("Metadata.readImage") {
            context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { pfd ->
                val exif = ExifInterface(pfd.fileDescriptor)
                fromExif(exif)
            }
        }
    }

    private fun readVideo(uri: String): MetadataSnapshot =
        traceSection("Metadata.readVideo") {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.parse(uri))
                val created = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                val location =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)
                val (lat, lng) = Iso6709.parse(location)
                MetadataSnapshot(
                    fileMetadataMillis = VideoDates.parse(created),
                    latitude = lat,
                    longitude = lng,
                    hasExif = false,
                )
            } finally {
                retriever.release()
            }
        }

    private fun fromExif(exif: ExifInterface): MetadataSnapshot {
        val dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        val offset = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
        val offsetSeconds = offset?.let {
            try {
                ZoneOffset.of(it.trim()).totalSeconds
            } catch (_: java.time.DateTimeException) {
                null
            }
        }
        val taken =
            ExifDates.parse(
                dateTime = dateTime,
                offset = offset,
                subSec = exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL),
                // Without an offset the wall clock is read in the device zone (as MediaStore does),
                // so formatting in the device zone shows the camera's clock; Details shows no zone.
                fallbackZone = java.time.ZoneId.systemDefault(),
            )
        val latLong = exif.latLong
        val xmp = exif.getAttribute(ExifInterface.TAG_XMP)
        val flash = exif.getAttributeInt(ExifInterface.TAG_FLASH, -1)
        val exposure = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, -1.0)
        val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
        val f35 = exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
        val fNumber = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0)
        val iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)
        val bias = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, Double.NaN)
        val altitude = exif.getAltitude(Double.NaN)
        val accuracy = exif.getAttributeDouble(ExifInterface.TAG_GPS_H_POSITIONING_ERROR, -1.0)
        val wb =
            when (exif.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1)) {
                0 -> "Auto"
                1 -> "Manual"
                else -> null
            }
        val colorSpace =
            when (exif.getAttributeInt(ExifInterface.TAG_COLOR_SPACE, -1)) {
                1 -> "sRGB"
                65535 -> if (xmp?.contains("Display P3") == true) "Display P3" else "Uncalibrated"
                else -> null
            }
        return MetadataSnapshot(
            make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() },
            model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() },
            lens =
                exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim()?.takeIf { it.isNotEmpty() },
            focalLengthMm = focal.takeIf { it > 0 }?.toFloat(),
            focalLength35mm = f35.takeIf { it > 0 },
            fNumber = fNumber.takeIf { it > 0 }?.toFloat(),
            exposureSeconds = exposure.takeIf { it > 0 },
            iso = iso.takeIf { it > 0 },
            exposureBias = bias.takeIf { !it.isNaN() }?.toFloat(),
            flashFired = if (flash < 0) null else (flash and 1) == 1,
            whiteBalance = wb,
            software =
                exif.getAttribute(ExifInterface.TAG_SOFTWARE)?.trim()?.takeIf { it.isNotEmpty() },
            takenMillis = taken,
            takenHasOffset = taken != null && offsetSeconds != null,
            utcOffsetSeconds = offsetSeconds,
            fileMetadataMillis = xmp?.let(XmpDates::createDate),
            latitude = latLong?.getOrNull(0),
            longitude = latLong?.getOrNull(1),
            altitudeMeters = altitude.takeIf { !it.isNaN() },
            accuracyMeters = accuracy.takeIf { it >= 0 }?.toFloat(),
            colorSpace = colorSpace,
            ultraHdr = xmp?.contains("hdrgm:Version") == true,
            motionPhoto =
                xmp != null &&
                    (xmp.contains("GCamera:MotionPhoto") || xmp.contains("GCamera:MicroVideo")),
            hasExif = dateTime != null || exif.getAttribute(ExifInterface.TAG_MAKE) != null,
        )
    }
}

/** ISO 6709 strings from MP4 `©xyz` (`+15.5553+073.7517/`). */
internal object Iso6709 {
    fun parse(value: String?): Pair<Double?, Double?> {
        val s = value?.trim()?.trimEnd('/') ?: return null to null
        if (s.isEmpty()) return null to null
        // Second sign marks the start of the longitude.
        var split = -1
        for (i in 1 until s.length) {
            if (s[i] == '+' || s[i] == '-') {
                split = i
                break
            }
        }
        if (split < 0) return null to null
        val lat = s.substring(0, split).toDoubleOrNull()
        var end = s.length
        for (i in split + 1 until s.length) {
            if (s[i] == '+' || s[i] == '-') {
                end = i
                break
            }
        }
        val lng = s.substring(split, end).toDoubleOrNull()
        return if (lat == null || lng == null || (lat == 0.0 && lng == 0.0)) null to null
        else lat to lng
    }
}

/** Video `creation_time` (`20260824T183000.000Z`). */
internal object VideoDates {
    fun parse(value: String?): Long? {
        val s = value?.trim() ?: return null
        if (s.length < 15 || s.startsWith("1904") || s.startsWith("1970")) return null
        return try {
            val year = s.substring(0, 4).toInt()
            val month = s.substring(4, 6).toInt()
            val day = s.substring(6, 8).toInt()
            val hour = s.substring(9, 11).toInt()
            val minute = s.substring(11, 13).toInt()
            val second = s.substring(13, 15).toInt()
            java.time.LocalDateTime.of(year, month, day, hour, minute, second)
                .toInstant(ZoneOffset.UTC)
                .toEpochMilli()
        } catch (_: RuntimeException) {
            null
        }
    }
}

/** XMP `xmp:CreateDate` (ISO 8601, attribute or element form). */
internal object XmpDates {
    fun createDate(xmp: String): Long? {
        val raw = XmpFields.value(xmp, "xmp:CreateDate") ?: return null
        return try {
            java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli()
        } catch (_: java.time.DateTimeException) {
            try {
                java.time.LocalDateTime.parse(raw).toInstant(ZoneOffset.UTC).toEpochMilli()
            } catch (_: java.time.DateTimeException) {
                null
            }
        }
    }
}

/**
 * Minimal XMP field lookup without an XML parser: `name="value"` attributes and
 * `<name>value</name>` elements (including `rdf:Alt`/`rdf:li` wrappers). Good enough for the few
 * fields Gallery reads; never used to rewrite XMP.
 */
object XmpFields {
    fun value(xmp: String, name: String): String? {
        val attr = "$name=\""
        val a = xmp.indexOf(attr)
        if (a >= 0) {
            val start = a + attr.length
            val end = xmp.indexOf('"', start)
            if (end > start) return xmp.substring(start, end).trim().takeIf { it.isNotEmpty() }
        }
        val open = "<$name"
        val e = xmp.indexOf(open)
        if (e < 0) return null
        val gt = xmp.indexOf('>', e)
        if (gt < 0 || xmp[gt - 1] == '/') {
            // <name rdf:resource="..."/>
            val res = xmp.indexOf("rdf:resource=\"", e)
            if (res in 0 until (if (gt < 0) xmp.length else gt)) {
                val start = res + "rdf:resource=\"".length
                val end = xmp.indexOf('"', start)
                if (end > start) return xmp.substring(start, end).trim()
            }
            return null
        }
        val close = xmp.indexOf("</$name>", gt)
        if (close < 0) return null
        var inner = xmp.substring(gt + 1, close)
        val li = inner.indexOf("<rdf:li")
        if (li >= 0) {
            val liGt = inner.indexOf('>', li)
            val liEnd = inner.indexOf("</rdf:li>", liGt)
            if (liGt >= 0 && liEnd > liGt) inner = inner.substring(liGt + 1, liEnd)
        }
        return inner.trim().takeIf { it.isNotEmpty() && !it.startsWith("<") }
    }
}
