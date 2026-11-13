package app.luma.core.data.memories

import app.luma.core.data.memories.MemoryWindows.MAX_YEARS_BACK
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Date policy: capture-local days, explicit Feb 29, and honest recap windows. */
class MemoryWindowsTest {
    @Test
    fun feb29OnlyMatchesLeapYearsExactly() {
        val plan = MemoryWindows.anniversaryPlan(LocalDate.of(2028, 2, 29))
        assertTrue(plan.leapDay)
        val years = plan.exact.map { it.year }
        assertTrue(years.contains(2024))
        assertTrue(years.contains(2020))
        assertFalse(years.contains(2027))
        assertFalse(years.contains(2025))
        assertEquals(1, years.count { it == 2024 })
    }

    @Test
    fun feb29NearbyPlanOffersAdjacentDaysAsApproximateOnly() {
        val plan = MemoryWindows.anniversaryPlan(LocalDate.of(2028, 2, 29))
        val offsets = plan.nearby.map { it.offsetDays }.toSet()
        assertTrue(offsets.contains(-1))
        assertTrue(offsets.contains(1))
        // Sorted by distance: ±1 before ±2.
        assertEquals(1, kotlin.math.abs(plan.nearby.first().offsetDays))
        // No nearby entry is presented as an exact day.
        assertFalse(plan.nearby.any { it.offsetDays == 0 })
    }

    @Test
    fun exactPlanForOrdinaryDayCoversEveryPreviousYear() {
        val plan = MemoryWindows.anniversaryPlan(LocalDate.of(2026, 11, 14))
        assertFalse(plan.leapDay)
        assertEquals(MAX_YEARS_BACK, plan.exact.size)
        assertEquals(2025, plan.exact.first().year)
        assertEquals(1996, plan.exact.last().year)
    }

    @Test
    fun weekIsSevenLocalDaysInclusive() {
        val range = MemoryWindows.weekRange(LocalDate.of(2026, 11, 14))
        assertEquals(LocalDate.of(2026, 11, 8).toEpochDay().toInt(), range.first)
        assertEquals(LocalDate.of(2026, 11, 14).toEpochDay().toInt(), range.last)
        assertEquals(7, range.last - range.first + 1)
    }

    @Test
    fun monthUsesMonthToDateLateAndThePreviousCompleteMonthEarly() {
        val late = MemoryWindows.monthRange(LocalDate.of(2026, 11, 14))
        assertTrue(late.toDate)
        assertEquals(YearMonth.of(2026, 11), late.month)
        assertEquals(LocalDate.of(2026, 11, 1).toEpochDay().toInt(), late.startDay)
        assertEquals(LocalDate.of(2026, 11, 14).toEpochDay().toInt(), late.endDay)

        val early = MemoryWindows.monthRange(LocalDate.of(2026, 11, 3))
        assertFalse(early.toDate)
        assertEquals(YearMonth.of(2026, 10), early.month)
        assertEquals(LocalDate.of(2026, 10, 1).toEpochDay().toInt(), early.startDay)
        assertEquals(LocalDate.of(2026, 10, 31).toEpochDay().toInt(), early.endDay)
    }

    @Test
    fun yearLabelOnlyNamesYearsThatActuallyHaveItems() {
        val days =
            listOf(
                    LocalDate.of(2019, 11, 14),
                    LocalDate.of(2021, 11, 14),
                    LocalDate.of(2021, 11, 15),
                )
                .map { it.toEpochDay().toInt() }
        assertEquals("2021, 2019", MemoryWindows.yearLabel(days))
        assertEquals("", MemoryWindows.yearLabel(emptyList()))
    }

    @Test
    fun neutralNotificationTitleNeverNamesAPerson() {
        val days =
            listOf(LocalDate.of(2019, 4, 2), LocalDate.of(2021, 4, 2)).map {
                it.toEpochDay().toInt()
            }
        assertEquals(
            "A memory from 2019–2021",
            MemoryWindows.neutralNotificationTitle(app.luma.core.model.MemoryType.OnThisDay, days),
        )
    }
}
