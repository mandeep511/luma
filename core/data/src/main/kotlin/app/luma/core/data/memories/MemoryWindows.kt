package app.luma.core.data.memories

import app.luma.core.model.MemoryType
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One previous-year day that matched the reference month/day. */
internal data class AnniversaryDay(val day: Int, val year: Int)

/** A nearby previous-year day, ordered by distance from the reference date. */
internal data class NearbyDay(val day: Int, val year: Int, val offsetDays: Int)

/** What an on-this-day materialization may look at. */
internal data class AnniversaryPlan(
    val exact: List<AnniversaryDay>,
    val nearby: List<NearbyDay>,
    val leapDay: Boolean,
)

/**
 * Date arithmetic for memories. Pure and unit-tested: the engine decides *what* exists here, and
 * the repository decides how to persist it.
 *
 * Capture days are epoch days in the ingest zone (the same int as `media.day_taken`). Converting
 * one back to a [LocalDate] is zone-free and exact; only "today" uses the current device zone.
 */
internal object MemoryWindows {
    /** Enough for a lifetime of photos; keeps candidate days bounded. */
    const val MAX_YEARS_BACK: Int = 30

    /** Distance for the labelled sparse-library fallback, never presented as an anniversary. */
    const val NEARBY_RADIUS_DAYS: Int = 7

    /** A rolling recap covers a week. */
    const val WEEK_DAYS: Int = 7

    /** Month-to-date is used from this day of the month; before it, the previous month is shown. */
    const val MONTH_TO_DATE_FROM_DAY: Int = 10

    private val DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)

    private val SHORT_DAY_MONTH: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    fun dayOf(date: LocalDate): Int = date.toEpochDay().toInt()

    fun dateOf(day: Int): LocalDate = LocalDate.ofEpochDay(day.toLong())

    /** `year * 12 + (month - 1)` for a real capture day. */
    fun monthOf(day: Int): Int {
        val date = dateOf(day)
        return date.year * 12 + date.monthValue - 1
    }

    fun today(nowMillis: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()

    /** The local epoch day of an instant, used for impression evidence. */
    fun dayAt(nowMillis: Long, zone: ZoneId): Int = today(nowMillis, zone).toEpochDay().toInt()

    /** First millisecond of a local epoch day; a same-day impression is >= this value. */
    fun startOfDayMillis(day: Int, zone: ZoneId): Long =
        dateOf(day).atStartOfDay(zone).toInstant().toEpochMilli()

    /**
     * Exact same-month/day days in previous years, most recent first. Feb 29 exists only in leap
     * years, so it simply has fewer exact entries; it is never silently mapped to Feb 28.
     */
    fun exactAnniversaries(today: LocalDate, maxYears: Int = MAX_YEARS_BACK): List<AnniversaryDay> {
        val out = ArrayList<AnniversaryDay>(maxYears)
        for (back in 1..maxYears) {
            val year = today.year - back
            if (year < 1) continue
            val date =
                try {
                    LocalDate.of(year, today.monthValue, today.dayOfMonth)
                } catch (_: DateTimeException) {
                    // 29 February in a non-leap year has no exact match.
                    null
                }
            if (date != null) out += AnniversaryDay(dayOf(date), year)
        }
        return out
    }

    /**
     * The sparse/edge fallback: previous-year days within [radius] of the reference date, ordered
     * by absolute distance then by recency. Callers must label these as approximate.
     */
    fun nearbyAnniversaries(
        today: LocalDate,
        maxYears: Int = MAX_YEARS_BACK,
        radius: Int = NEARBY_RADIUS_DAYS,
    ): List<NearbyDay> {
        val out = ArrayList<NearbyDay>()
        for (back in 1..maxYears) {
            val year = today.year - back
            if (year < 1) continue
            for (offset in -radius..radius) {
                if (offset == 0) continue // exact is handled by exactAnniversaries
                val base = today.plusDays(offset.toLong())
                // A year-boundary offset is not "near" the same reference date in an earlier year.
                if (base.year != today.year) continue
                val date =
                    try {
                        base.withYear(year)
                    } catch (_: DateTimeException) {
                        null
                    }
                if (date != null) out += NearbyDay(dayOf(date), year, offset)
            }
        }
        return out.sortedWith(
            compareBy<NearbyDay> { kotlin.math.abs(it.offsetDays) }.thenByDescending { it.year }
        )
    }

    /**
     * On-this-day plan. Feb 29 is explicit: exact leap-year occurrences first; if there are none,
     * the nearest Feb 28 / Mar 1 days are a *nearby* state, not an anniversary.
     */
    fun anniversaryPlan(today: LocalDate): AnniversaryPlan =
        AnniversaryPlan(
            exact = exactAnniversaries(today),
            nearby = nearbyAnniversaries(today),
            leapDay = today.monthValue == 2 && today.dayOfMonth == 29,
        )

    /** Rolling week: the seven local days ending today (inclusive). */
    fun weekRange(today: LocalDate): IntRange {
        val start = today.minusDays((WEEK_DAYS - 1).toLong())
        return dayOf(start)..dayOf(today)
    }

    /**
     * Recap month. Late in a month (from the 10th) the current month-to-date is coherent and
     * labelled as such; early in a month the last complete month is used instead. Both are honest,
     * finished-or-in-progress windows, never "best of".
     */
    fun monthRange(today: LocalDate): MonthRange {
        val monthToDate = today.dayOfMonth >= MONTH_TO_DATE_FROM_DAY
        val month = YearMonth.from(today)
        return if (monthToDate) {
            MonthRange(
                startDay = dayOf(month.atDay(1)),
                endDay = dayOf(today),
                month = month,
                toDate = true,
            )
        } else {
            val previous = month.minusMonths(1)
            MonthRange(
                startDay = dayOf(previous.atDay(1)),
                endDay = dayOf(previous.atEndOfMonth()),
                month = previous,
                toDate = false,
            )
        }
    }

    internal data class MonthRange(
        val startDay: Int,
        val endDay: Int,
        val month: YearMonth,
        val toDate: Boolean,
    )

    /** Distinct years, newest first, for subtitles. Never invents a year with no item. */
    fun yearLabel(days: Collection<Int>, max: Int = 4): String {
        val years = days.map { dateOf(it).year }.distinct().sortedDescending()
        if (years.isEmpty()) return ""
        val head = years.take(max).joinToString(", ")
        return if (years.size > max) "$head…" else head
    }

    fun itemCountLabel(count: Int): String = if (count == 1) "1 item" else "$count items"

    fun monthLabel(month: YearMonth): String =
        month.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) +
            " " +
            month.year

    fun monthToDateLabel(month: YearMonth): String =
        month.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + " so far"

    fun shortDate(day: Int): String = SHORT_DAY_MONTH.format(dateOf(day))

    fun dayMonth(day: Int): String = DAY_MONTH.format(dateOf(day))

    fun weekLabel(startDay: Int, endDay: Int): String =
        if (startDay == endDay) shortDate(startDay)
        else "${shortDate(startDay)}–${shortDate(endDay)}"

    /**
     * Neutral, lock-screen-safe title for a notification. It never names a person, pet or place; it
     * only describes when the content came from.
     */
    fun neutralNotificationTitle(type: MemoryType, itemDays: Collection<Int>): String =
        when (type) {
            MemoryType.RecentWeek -> "A memory from this week"
            MemoryType.RecentMonth -> "A memory from a recent month"
            MemoryType.PersonOverYears,
            MemoryType.Trip,
            MemoryType.Place,
            MemoryType.SimilarShots,
            MemoryType.Themed -> "A memory from your library"
            MemoryType.AnnualRecap -> {
                val year = itemDays.firstOrNull()?.let { dateOf(it).year }
                if (year == null) "A memory from your library" else "A memory from $year"
            }
            MemoryType.OnThisDay -> {
                val years = itemDays.map { dateOf(it).year }.distinct().sorted()
                when {
                    years.isEmpty() -> "A memory from your library"
                    years.size == 1 -> "A memory from ${years.first()}"
                    else -> "A memory from ${years.first()}–${years.last()}"
                }
            }
        }
}
