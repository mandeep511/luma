package app.luma.core.media.date

import app.luma.core.model.DateSource
import app.luma.core.model.TimelineDay
import java.time.Instant
import java.time.ZoneId

/** A resolved chronological time and where it came from. */
data class ResolvedDate(val millis: Long, val source: DateSource) {
    companion object {
        /** Sort key for [DateSource.Unknown]: after every real time in a newest-first order. */
        const val UNDATED_MILLIS: Long = Long.MIN_VALUE
        val Undated = ResolvedDate(UNDATED_MILLIS, DateSource.Unknown)
    }
}

/**
 * Chronological date policy (spec "Sort semantics", research all-timeline "Time provenance"):
 * 1. The source's capture time ([DateSource.Taken]) when plausible.
 * 2. EXIF `DateTimeOriginal` ([DateSource.Exif]) when the source has none. EXIF is read lazily by a
 *    follow-up pass, so the first resolution may use step 3 and later upgrade to EXIF.
 * 3. The earlier plausible file time ([DateSource.Modified] or [DateSource.Added]): copies keep the
 *    original modification time while getting a fresh added time, and edits bump the modification
 *    time while the added time stays; the earlier of the two is the better capture estimate.
 * 4. [DateSource.Unknown]: never fabricate a date; the item goes to the Undated group.
 *
 * A time is plausible when it is after the first day of the epoch (cameras with a reset clock and
 * zero-filled fields report 1970-01-01) and not more than [FUTURE_TOLERANCE_MILLIS] ahead of now.
 */
object MediaDateResolver {
    const val FUTURE_TOLERANCE_MILLIS: Long = 48L * 60 * 60 * 1000
    private const val EPOCH_DAY_MILLIS: Long = 24L * 60 * 60 * 1000

    fun isPlausible(millis: Long?, nowMillis: Long): Boolean =
        millis != null &&
            millis >= EPOCH_DAY_MILLIS &&
            millis <= nowMillis + FUTURE_TOLERANCE_MILLIS

    fun resolve(
        takenMillis: Long?,
        exifMillis: Long?,
        modifiedMillis: Long,
        addedMillis: Long,
        nowMillis: Long,
    ): ResolvedDate {
        if (isPlausible(takenMillis, nowMillis))
            return ResolvedDate(takenMillis!!, DateSource.Taken)
        if (isPlausible(exifMillis, nowMillis)) return ResolvedDate(exifMillis!!, DateSource.Exif)
        val modifiedOk = isPlausible(modifiedMillis, nowMillis)
        val addedOk = isPlausible(addedMillis, nowMillis)
        return when {
            modifiedOk && addedOk ->
                if (modifiedMillis <= addedMillis) ResolvedDate(modifiedMillis, DateSource.Modified)
                else ResolvedDate(addedMillis, DateSource.Added)
            modifiedOk -> ResolvedDate(modifiedMillis, DateSource.Modified)
            addedOk -> ResolvedDate(addedMillis, DateSource.Added)
            else -> ResolvedDate.Undated
        }
    }

    /** True when an EXIF read could improve [source] (only file-time fallbacks qualify). */
    fun wantsExif(source: DateSource): Boolean =
        source == DateSource.Modified || source == DateSource.Added || source == DateSource.Unknown

    /**
     * Local calendar day for bucketing, DST-correct for [zone]. Times that are not plausible map to
     * [TimelineDay.UNDATED] so a zero `DATE_ADDED` never files an item under 1 January 1970.
     */
    fun dayOf(millis: Long, zone: ZoneId, nowMillis: Long): Int {
        if (millis == ResolvedDate.UNDATED_MILLIS || !isPlausible(millis, nowMillis)) {
            return TimelineDay.UNDATED
        }
        val offsetSeconds = zone.rules.getOffset(Instant.ofEpochMilli(millis)).totalSeconds
        return Math.floorDiv(millis + offsetSeconds * 1000L, EPOCH_DAY_MILLIS).toInt()
    }
}
