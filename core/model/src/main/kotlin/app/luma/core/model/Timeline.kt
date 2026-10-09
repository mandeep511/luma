package app.luma.core.model

import java.time.LocalDate

/**
 * Local calendar day as an epoch-day number (days since 1970-01-01 in the zone used at ingest).
 * [UNDATED] marks items with no trustworthy time; it sorts after every real day.
 */
public object TimelineDay {
    public const val UNDATED: Int = Int.MIN_VALUE

    /** `year * 12 + (month - 1)`, or [UNDATED] for undated items. Monotonic in [day]. */
    public fun monthKey(day: Int): Int {
        if (day == UNDATED) return UNDATED
        val date = LocalDate.ofEpochDay(day.toLong())
        return date.year * 12 + (date.monthValue - 1)
    }

    public fun yearOf(monthKey: Int): Int = Math.floorDiv(monthKey, 12)
}

/**
 * The lean record a grid cell needs: identity, how to fetch pixels, and the badges it draws. Built
 * from a narrow projection of the catalog, so a 256-item block costs a few tens of KiB.
 */
public data class TimelineItem(
    val id: MediaId,
    val uri: String,
    val kind: MediaKind,
    /** 0 for stills. */
    val durationMillis: Long,
    val revision: Long,
    val orientationDegrees: Int,
    /** Active sort key in epoch millis, plus the bucket [day] it was filed under. */
    val sortKey: Long,
    val day: Int,
)

/**
 * The full shape of the timeline from the precomputed day buckets: one header per day followed by
 * that day's items, newest first. It holds only primitive arrays (a few KiB even for 100k items),
 * so the grid knows its exact item count, every header position and the rail's month landmarks
 * before a single media row is loaded. Item index space: `[header d0][items d0...][header d1]...`.
 *
 * Immutable after construction; [snapshotSeq] is the catalog ingest high-water mark (max media id)
 * the layout describes, so rows ingested later can be held back until the user applies them.
 */
public class TimelineLayout(
    public val sort: MediaSort,
    /** Bucket days in display order (descending, [TimelineDay.UNDATED] last). */
    private val days: IntArray,
    /** Items per day, same order as [days]; every entry is > 0. */
    private val counts: IntArray,
    public val snapshotSeq: Long,
) {
    init {
        require(days.size == counts.size) { "days and counts differ in length" }
    }

    public val dayCount: Int = days.size

    private val mediaStarts = IntArray(dayCount)
    private val headerIndices = IntArray(dayCount)

    public val mediaCount: Int

    init {
        var acc = 0
        for (i in 0 until dayCount) {
            mediaStarts[i] = acc
            headerIndices[i] = acc + i
            acc += counts[i]
        }
        mediaCount = acc
    }

    /** Headers plus media. */
    public val itemCount: Int
        get() = mediaCount + dayCount

    public fun day(dayIndex: Int): Int = days[dayIndex]

    public fun count(dayIndex: Int): Int = counts[dayIndex]

    public fun headerIndex(dayIndex: Int): Int = headerIndices[dayIndex]

    public fun mediaStart(dayIndex: Int): Int = mediaStarts[dayIndex]

    /** The day section containing grid [index] (its header or one of its items). */
    public fun dayIndexAtItem(index: Int): Int = lastAtOrBelow(headerIndices, index)

    public fun isHeader(index: Int): Boolean = headerIndices[dayIndexAtItem(index)] == index

    /** Media ordinal (0-based position among media only) at grid [index], or -1 for a header. */
    public fun mediaOrdinalAt(index: Int): Int {
        val d = dayIndexAtItem(index)
        return if (headerIndices[d] == index) -1 else index - d - 1
    }

    public fun dayIndexOfOrdinal(ordinal: Int): Int = lastAtOrBelow(mediaStarts, ordinal)

    public fun itemIndexOfOrdinal(ordinal: Int): Int = ordinal + dayIndexOfOrdinal(ordinal) + 1

    /**
     * Index of [day] in this layout, or of the nearest older day when [day] has no items (so a jump
     * to an empty date lands on the next available moment). Returns [dayCount] - 1 when [day] is
     * older than everything.
     */
    public fun dayIndexForDay(day: Int): Int {
        // days are descending: find the first index whose day <= target.
        var lo = 0
        var hi = dayCount
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (days[mid] > day) lo = mid + 1 else hi = mid
        }
        return lo.coerceAtMost(dayCount - 1)
    }

    /**
     * First day index of each month, newest first. Used for rail landmarks, month haptics and the
     * date picker. Computed on first use and cached.
     */
    private val monthStartArray: IntArray by lazy {
        val out = IntArray(dayCount)
        var n = 0
        var previous = Int.MAX_VALUE
        for (i in 0 until dayCount) {
            val m = TimelineDay.monthKey(days[i])
            if (i == 0 || m != previous) out[n++] = i
            previous = m
        }
        out.copyOf(n)
    }

    /** Number of months that have items. */
    public val monthCount: Int
        get() = monthStartArray.size

    /** Day index of the first day of month [m] (0 = newest month). */
    public fun monthStart(m: Int): Int = monthStartArray[m]

    /** Largest i with `sorted[i] <= value` (sorted ascending, non-empty, `sorted[0] == 0`). */
    private fun lastAtOrBelow(sorted: IntArray, value: Int): Int {
        var lo = 0
        var hi = sorted.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (sorted[mid] <= value) lo = mid else hi = mid - 1
        }
        return lo
    }

    public companion object {
        public val Empty: TimelineLayout =
            TimelineLayout(MediaSort.Taken, IntArray(0), IntArray(0), snapshotSeq = 0L)
    }
}
