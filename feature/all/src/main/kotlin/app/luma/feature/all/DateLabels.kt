package app.luma.feature.all

import android.text.format.DateFormat
import androidx.collection.MutableIntObjectMap
import app.luma.core.model.TimelineDay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Localized date labels, formatted once per day and cached: headers and the rail bubble ask for the
 * same few hundred strings over and over while scrolling, and formatting allocates. Main-thread
 * only.
 */
internal class DateLabels(locale: Locale, private val undated: String) {
    private val dayFormat =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMyyyy"), locale)
    private val monthYearFormat =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMyyyy"), locale)
    private val monthFormat = DateTimeFormatter.ofPattern("LLL", locale)

    private val days = MutableIntObjectMap<String>(512)
    private val months = MutableIntObjectMap<String>(128)
    private val shortMonths = MutableIntObjectMap<String>(128)

    /** "24 Aug 2026" (order and spelling follow the locale). */
    fun day(day: Int): String {
        if (day == TimelineDay.UNDATED) return undated
        days[day]?.let {
            return it
        }
        if (days.size > MAX) days.clear()
        return LocalDate.ofEpochDay(day.toLong()).format(dayFormat).also { days[day] = it }
    }

    /** "Aug 2026" for a [TimelineDay.monthKey]. */
    fun monthYear(monthKey: Int): String {
        if (monthKey == TimelineDay.UNDATED) return undated
        months[monthKey]?.let {
            return it
        }
        return monthDate(monthKey).format(monthYearFormat).also { months[monthKey] = it }
    }

    /** "Aug" (the rail's landmark label). */
    fun month(monthKey: Int): String {
        if (monthKey == TimelineDay.UNDATED) return undated
        shortMonths[monthKey]?.let {
            return it
        }
        return monthDate(monthKey).format(monthFormat).also { shortMonths[monthKey] = it }
    }

    private fun monthDate(monthKey: Int): LocalDate =
        LocalDate.of(TimelineDay.yearOf(monthKey), Math.floorMod(monthKey, 12) + 1, 1)

    private companion object {
        const val MAX = 4096
    }
}
