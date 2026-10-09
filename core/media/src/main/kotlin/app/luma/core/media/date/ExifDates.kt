package app.luma.core.media.date

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Pure EXIF date parsing (`DateTimeOriginal` + `OffsetTimeOriginal` + `SubSecTimeOriginal`).
 * Without an offset the wall-clock time is interpreted in [fallbackZone]; the caller records that
 * the zone was assumed. Zero-filled and malformed values return null rather than a guess.
 */
object ExifDates {
    fun parse(
        dateTime: String?,
        offset: String?,
        subSec: String?,
        fallbackZone: ZoneId,
    ): Long? {
        val local = parseLocal(dateTime) ?: return null
        val zoneOffset = parseOffset(offset)
        val epochSecond =
            if (zoneOffset != null) local.toEpochSecond(zoneOffset)
            else local.atZone(fallbackZone).toEpochSecond()
        return epochSecond * 1000L + parseSubSecMillis(subSec)
    }

    /** `yyyy:MM:dd HH:mm:ss` (some writers use `-` as the date separator). */
    private fun parseLocal(value: String?): LocalDateTime? {
        val s = value?.trim() ?: return null
        if (s.length < 19) return null
        fun num(from: Int, to: Int): Int? {
            var n = 0
            for (i in from until to) {
                val c = s[i]
                if (c !in '0'..'9') return null
                n = n * 10 + (c - '0')
            }
            return n
        }
        val sep = s[4]
        if (
            (sep != ':' && sep != '-') ||
                s[7] != sep ||
                s[10] != ' ' ||
                s[13] != ':' ||
                s[16] != ':'
        ) {
            return null
        }
        val year = num(0, 4) ?: return null
        val month = num(5, 7) ?: return null
        val day = num(8, 10) ?: return null
        val hour = num(11, 13) ?: return null
        val minute = num(14, 16) ?: return null
        val second = num(17, 19) ?: return null
        if (year == 0 || month !in 1..12 || day !in 1..31) return null
        if (hour > 23 || minute > 59 || second > 60) return null
        return try {
            LocalDateTime.of(year, month, day, hour, minute, second.coerceAtMost(59))
        } catch (_: java.time.DateTimeException) {
            null
        }
    }

    /** `+05:30`, `-08:00`, `Z`. */
    private fun parseOffset(value: String?): ZoneOffset? {
        val s = value?.trim().orEmpty()
        if (s.isEmpty()) return null
        return try {
            ZoneOffset.of(s)
        } catch (_: java.time.DateTimeException) {
            null
        }
    }

    private fun parseSubSecMillis(value: String?): Long {
        val digits = value?.trim()?.takeWhile { it in '0'..'9' }.orEmpty()
        if (digits.isEmpty()) return 0L
        val three = (digits + "00").substring(0, 3)
        return three.toLong()
    }
}
