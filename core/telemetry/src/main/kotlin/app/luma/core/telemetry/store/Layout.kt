package app.luma.core.telemetry.store

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/**
 * Storage tiers (section 5.1): one file per day / month / year, so retention is "delete a file".
 */
enum class Tier(val dir: String) {
    Minute("m"),
    Hour("h"),
    Day("d");

    /** Window length in minutes, for labelling rolled-up blocks. */
    val windowMinutes: Long
        get() =
            when (this) {
                Minute -> 1L
                Hour -> 60L
                Day -> 1440L
            }
}

/** File naming and the time arithmetic that maps a window to its file. */
object Layout {
    const val OPEN_EXT = ".seg"
    const val CLOSED_EXT = ".segz"
    const val DICT = "dict.bin"
    const val EVENTS_DIR = "ev"
    const val CRASH_DIR = "crash"
    const val DEBUG_DIR = "dbg"

    /** `2026-10-09` (minute tier), `2026-10` (hour tier) or `2026` (day tier). */
    fun key(tier: Tier, windowStartMin: Long, zone: ZoneId): String {
        val date = Instant.ofEpochSecond(windowStartMin * 60L).atZone(zone).toLocalDate()
        return when (tier) {
            Tier.Minute -> date.toString()
            Tier.Hour -> YearMonth.from(date).toString()
            Tier.Day -> date.year.toString()
        }
    }

    /** Epoch millis at which the period named by [key] ends (exclusive). */
    fun keyEndMs(tier: Tier, key: String, zone: ZoneId): Long =
        try {
            val next =
                when (tier) {
                    Tier.Minute -> LocalDate.parse(key).plusDays(1)
                    Tier.Hour -> YearMonth.parse(key).plusMonths(1).atDay(1)
                    Tier.Day -> LocalDate.of(key.toInt() + 1, 1, 1)
                }
            next.atStartOfDay(zone).toInstant().toEpochMilli()
        } catch (_: Exception) {
            Long.MAX_VALUE // unparseable name: never age it out by name
        }

    fun deflate(bytes: ByteArray, off: Int = 0, len: Int = bytes.size): ByteArray {
        val bos = ByteArrayOutputStream(maxOf(64, len / 3))
        val d = Deflater(Deflater.BEST_COMPRESSION)
        DeflaterOutputStream(bos, d).use { it.write(bytes, off, len) }
        d.end()
        return bos.toByteArray()
    }

    /** Inflates as much as is readable; a truncated or corrupt tail yields the valid prefix. */
    fun inflate(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size * 3)
        try {
            InflaterInputStream(ByteArrayInputStream(bytes)).use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
        } catch (_: java.io.IOException) {
            // keep the prefix
        }
        return out.toByteArray()
    }
}
