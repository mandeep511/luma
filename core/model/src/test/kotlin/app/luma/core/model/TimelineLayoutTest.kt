package app.luma.core.model

import java.time.LocalDate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Section bucketing: header positions, ordinal mapping and month landmarks. */
class TimelineLayoutTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay().toInt()

    // Mock 01: 24 Aug 2026 (9 items), 23 Aug 2026 (6), then 2 Jul 2026 (2), then undated (1).
    private val days =
        intArrayOf(day(2026, 8, 24), day(2026, 8, 23), day(2026, 7, 2), TimelineDay.UNDATED)
    private val counts = intArrayOf(9, 6, 2, 1)
    private val layout = TimelineLayout(MediaSort.Taken, days, counts, snapshotSeq = 18)

    @Test
    fun countsHeadersAndMedia() {
        assertEquals(18, layout.mediaCount)
        assertEquals(22, layout.itemCount)
        assertEquals(listOf(0, 10, 17, 20), (0 until 4).map(layout::headerIndex))
    }

    @Test
    fun everyGridIndexMapsToItsSectionAndBack() {
        var ordinal = 0
        for (index in 0 until layout.itemCount) {
            val d = layout.dayIndexAtItem(index)
            if (layout.isHeader(index)) {
                assertEquals(-1, layout.mediaOrdinalAt(index))
                assertEquals(layout.headerIndex(d), index)
            } else {
                assertEquals(ordinal, layout.mediaOrdinalAt(index))
                assertEquals(d, layout.dayIndexOfOrdinal(ordinal))
                assertEquals(index, layout.itemIndexOfOrdinal(ordinal))
                ordinal++
            }
        }
        assertEquals(layout.mediaCount, ordinal)
    }

    @Test
    fun dayLookupLandsOnTheNearestOlderDayWhenEmpty() {
        assertEquals(0, layout.dayIndexForDay(day(2026, 8, 24)))
        assertEquals(1, layout.dayIndexForDay(day(2026, 8, 23)))
        // 1 Aug has no photos: the next older day with photos is 2 Jul.
        assertEquals(2, layout.dayIndexForDay(day(2026, 8, 1)))
        // Newer than everything: the newest day.
        assertEquals(0, layout.dayIndexForDay(day(2027, 1, 1)))
        // Older than every dated day: the undated section.
        assertEquals(3, layout.dayIndexForDay(day(1999, 1, 1)))
    }

    @Test
    fun monthLandmarksMarkTheFirstDayOfEachMonth() {
        assertArrayEquals(intArrayOf(0, 2, 3), IntArray(layout.monthCount, layout::monthStart))
        assertEquals(2026 * 12 + 7, TimelineDay.monthKey(day(2026, 8, 24)))
        assertEquals(2026, TimelineDay.yearOf(TimelineDay.monthKey(day(2026, 8, 24))))
        assertTrue(TimelineDay.monthKey(day(2026, 8, 1)) > TimelineDay.monthKey(day(2026, 7, 31)))
    }

    @Test
    fun emptyLayoutHasNoItems() {
        assertEquals(0, TimelineLayout.Empty.itemCount)
        assertEquals(0, TimelineLayout.Empty.monthCount)
        assertFalse(TimelineLayout.Empty.mediaCount > 0)
    }
}
