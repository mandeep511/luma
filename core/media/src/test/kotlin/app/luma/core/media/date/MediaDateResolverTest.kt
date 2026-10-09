package app.luma.core.media.date

import app.luma.core.model.DateSource
import app.luma.core.model.TimelineDay
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDateResolverTest {
    private val now = 1_787_596_200_000L // 2026-08-24T18:30Z
    private val hour = 3_600_000L

    @Test
    fun capturedTimeWinsWhenPlausible() {
        val r = MediaDateResolver.resolve(now - hour, now - 2 * hour, now, now, now)
        assertEquals(ResolvedDate(now - hour, DateSource.Taken), r)
    }

    @Test
    fun exifIsTheFallbackWhenTheSourceHasNoCaptureTime() {
        val r = MediaDateResolver.resolve(null, now - 5 * hour, now, now, now)
        assertEquals(DateSource.Exif, r.source)
        assertEquals(now - 5 * hour, r.millis)
    }

    @Test
    fun zeroAndEpochDayCaptureTimesAreTreatedAsMissing() {
        // Reset camera clocks and zero-filled fields report 1970-01-01.
        val r = MediaDateResolver.resolve(1_000L, null, now - hour, now, now)
        assertEquals(DateSource.Modified, r.source)
    }

    @Test
    fun captureTimesFarInTheFutureAreRejected() {
        val r = MediaDateResolver.resolve(now + 30 * 24 * hour, null, now - hour, now, now)
        assertEquals(DateSource.Modified, r.source)
        assertTrue(MediaDateResolver.isPlausible(now + hour, now))
        assertFalse(
            MediaDateResolver.isPlausible(now + MediaDateResolver.FUTURE_TOLERANCE_MILLIS + 1, now)
        )
    }

    @Test
    fun fileTimeFallbackUsesTheEarlierOfModifiedAndAdded() {
        // A copied file keeps its old modified time but gets a fresh added time.
        val copied = MediaDateResolver.resolve(null, null, now - 900 * hour, now, now)
        assertEquals(ResolvedDate(now - 900 * hour, DateSource.Modified), copied)
        // An edited file gets a fresh modified time while added stays.
        val edited = MediaDateResolver.resolve(null, null, now, now - 10 * hour, now)
        assertEquals(ResolvedDate(now - 10 * hour, DateSource.Added), edited)
    }

    @Test
    fun withNoTrustworthyTimeTheItemIsUndatedNotFabricated() {
        val r = MediaDateResolver.resolve(null, null, 0L, 0L, now)
        assertEquals(ResolvedDate.Undated, r)
        assertEquals(TimelineDay.UNDATED, MediaDateResolver.dayOf(r.millis, ZoneOffset.UTC, now))
    }

    @Test
    fun onlyFileTimeFallbacksWantExif() {
        assertFalse(MediaDateResolver.wantsExif(DateSource.Taken))
        assertFalse(MediaDateResolver.wantsExif(DateSource.Exif))
        assertTrue(MediaDateResolver.wantsExif(DateSource.Modified))
        assertTrue(MediaDateResolver.wantsExif(DateSource.Added))
        assertTrue(MediaDateResolver.wantsExif(DateSource.Unknown))
    }

    @Test
    fun dayBucketsFollowLocalMidnightAcrossDst() {
        val zone = ZoneId.of("Europe/Berlin")
        // 2026-03-29 is the spring-forward day in Berlin (02:00 -> 03:00).
        fun millis(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
        val beforeMidnight = millis(LocalDateTime.of(2026, 3, 28, 23, 59))
        val afterMidnight = millis(LocalDateTime.of(2026, 3, 29, 0, 1))
        val lateOnDstDay = millis(LocalDateTime.of(2026, 3, 29, 23, 59))
        val far = now + 365L * 24 * hour
        assertEquals(
            LocalDate.of(2026, 3, 28).toEpochDay().toInt(),
            MediaDateResolver.dayOf(beforeMidnight, zone, far),
        )
        assertEquals(
            LocalDate.of(2026, 3, 29).toEpochDay().toInt(),
            MediaDateResolver.dayOf(afterMidnight, zone, far),
        )
        assertEquals(
            LocalDate.of(2026, 3, 29).toEpochDay().toInt(),
            MediaDateResolver.dayOf(lateOnDstDay, zone, far),
        )
    }

    @Test
    fun goaEveningLandsOnTheLocalDayNotTheUtcDay() {
        // 2026-08-24 23:30 in Goa is 18:00 UTC; at 00:30 local on the 25th it is still the 24th
        // UTC.
        val kolkata = ZoneId.of("Asia/Kolkata")
        val justAfterLocalMidnight =
            LocalDateTime.of(2026, 8, 25, 0, 30).atZone(kolkata).toInstant().toEpochMilli()
        assertEquals(
            LocalDate.of(2026, 8, 25).toEpochDay().toInt(),
            MediaDateResolver.dayOf(justAfterLocalMidnight, kolkata, now + 24 * hour),
        )
        assertEquals(
            LocalDate.of(2026, 8, 24).toEpochDay().toInt(),
            MediaDateResolver.dayOf(justAfterLocalMidnight, ZoneOffset.UTC, now + 24 * hour),
        )
    }
}

class ExifDatesTest {
    private val utc = ZoneOffset.UTC

    @Test
    fun parsesDateTimeWithOffsetAndSubseconds() {
        val millis = ExifDates.parse("2026:08:24 19:05:11", "+05:30", "42", utc)
        val expected =
            LocalDateTime.of(2026, 8, 24, 19, 5, 11)
                .toEpochSecond(ZoneOffset.ofHoursMinutes(5, 30)) * 1000 + 420
        assertEquals(expected, millis)
    }

    @Test
    fun withoutOffsetTheFallbackZoneIsAssumed() {
        val zone = ZoneId.of("Asia/Kolkata")
        val millis = ExifDates.parse("2026:08:24 19:05:11", null, null, zone)
        assertEquals(
            LocalDateTime.of(2026, 8, 24, 19, 5, 11).atZone(zone).toInstant().toEpochMilli(),
            millis,
        )
    }

    @Test
    fun acceptsDashSeparatedDates() {
        assertEquals(
            ExifDates.parse("2026:08:24 19:05:11", null, null, utc),
            ExifDates.parse("2026-08-24 19:05:11", null, null, utc),
        )
    }

    @Test
    fun rejectsZeroFilledBlankAndMalformedValues() {
        assertNull(ExifDates.parse("0000:00:00 00:00:00", null, null, utc))
        assertNull(ExifDates.parse("    :  :     :  :  ", null, null, utc))
        assertNull(ExifDates.parse("", null, null, utc))
        assertNull(ExifDates.parse(null, null, null, utc))
        assertNull(ExifDates.parse("2026:13:01 10:00:00", null, null, utc))
        assertNull(ExifDates.parse("2026:02:30 10:00:00", null, null, utc))
        assertNull(ExifDates.parse("2026/08/24 19:05:11", null, null, utc))
    }

    @Test
    fun badOffsetFallsBackToTheZoneRatherThanFailing() {
        assertEquals(
            ExifDates.parse("2026:08:24 19:05:11", null, null, utc),
            ExifDates.parse("2026:08:24 19:05:11", "+99:99", null, utc),
        )
    }
}
