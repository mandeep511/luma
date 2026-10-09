package app.luma.feature.search.state

import app.luma.core.model.TimeRange
import java.time.Instant
import java.time.ZoneId

/** Quick date scopes in the Filters sheet. */
internal enum class DatePreset {
    ThisMonth,
    ThisYear,
    Last12Months,
}

/**
 * Inclusive epoch-millis ranges for [DatePreset]s in the user's zone, relative to [nowMillis].
 * Pure; built when the sheet opens, never per frame.
 */
internal fun DatePreset.range(nowMillis: Long, zone: ZoneId): TimeRange {
    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    val start =
        when (this) {
            DatePreset.ThisMonth -> today.withDayOfMonth(1)
            DatePreset.ThisYear -> today.withDayOfYear(1)
            DatePreset.Last12Months -> today.minusMonths(12).plusDays(1)
        }
    val end =
        when (this) {
            DatePreset.ThisMonth -> today.withDayOfMonth(today.lengthOfMonth())
            DatePreset.ThisYear -> today.withDayOfYear(today.lengthOfYear())
            DatePreset.Last12Months -> today
        }
    val from = start.atStartOfDay(zone).toInstant().toEpochMilli()
    val to = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
    return TimeRange(from, to)
}
