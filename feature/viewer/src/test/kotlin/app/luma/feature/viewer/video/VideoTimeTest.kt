package app.luma.feature.viewer.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTimeTest {
    @Test
    fun formatsMinutesAndSeconds() {
        assertEquals("0:00", formatVideoTime(0, 72_000))
        assertEquals("0:24", formatVideoTime(24_999, 72_000))
        assertEquals("1:12", formatVideoTime(72_000, 72_000))
        assertEquals("10:05", formatVideoTime(605_000, 900_000))
        assertEquals("59:59", formatVideoTime(3_599_999, 3_599_999))
    }

    @Test
    fun usesHoursPatternForHourLongClips() {
        assertEquals("0:00:24", formatVideoTime(24_000, 3_600_000))
        assertEquals("1:02:03", formatVideoTime(3_723_000, 4_000_000))
        assertEquals("12:00:00", formatVideoTime(43_200_000, 43_200_000))
    }

    @Test
    fun clampsNegativePositions() {
        assertEquals("0:00", formatVideoTime(-500, 72_000))
    }

    @Test
    fun templateCoversEveryLabelOfTheClip() {
        assertEquals("0:00", videoTimeTemplate(72_000))
        assertEquals("00:00", videoTimeTemplate(600_000))
        assertEquals("0:00:00", videoTimeTemplate(3_600_000))
        assertEquals("00:00:00", videoTimeTemplate(36_000_000))
        // Every label of a clip is at most as long as its template (fixed slot, no shift).
        for (total in longArrayOf(9_000, 72_000, 599_999, 600_000, 3_599_999, 7_200_000)) {
            val template = videoTimeTemplate(total)
            var pos = 0L
            while (pos <= total) {
                assertTrue(formatVideoTime(pos, total).length <= template.length)
                pos += 997
            }
            // The total itself fills the slot exactly.
            assertEquals(template.length, formatVideoTime(total, total).length)
        }
    }

    @Test
    fun mapsBetweenFractionAndPosition() {
        assertEquals(1f / 3f, progressFraction(24_000, 72_000), 1e-6f)
        assertEquals(0f, progressFraction(5_000, 0), 0f)
        assertEquals(1f, progressFraction(80_000, 72_000), 0f)
        assertEquals(36_000L, fractionToPositionMs(0.5f, 72_000))
        assertEquals(0L, fractionToPositionMs(-1f, 72_000))
        assertEquals(72_000L, fractionToPositionMs(2f, 72_000))
        assertEquals(0L, fractionToPositionMs(0.5f, 0))
        // Round trip within a millisecond.
        val ms = 24_321L
        assertEquals(ms, fractionToPositionMs(progressFraction(ms, 72_000), 72_000))
    }

    @Test
    fun mapsPointerToRailFraction() {
        assertEquals(0f, railFraction(5f, 10f, 100f), 0f)
        assertEquals(0.5f, railFraction(60f, 10f, 100f), 1e-6f)
        assertEquals(1f, railFraction(500f, 10f, 100f), 0f)
        assertEquals(0f, railFraction(50f, 10f, 0f), 0f)
    }

    @Test
    fun stepsClampToTheClip() {
        assertEquals(34_000L, stepPosition(24_000, 10_000, 72_000))
        assertEquals(0L, stepPosition(4_000, -10_000, 72_000))
        assertEquals(72_000L, stepPosition(68_000, 10_000, 72_000))
    }

    @Test
    fun throttleLetsOneSeekThroughPerInterval() {
        val t = SeekThrottle(minIntervalMs = 60)
        assertTrue(t.shouldSeek(nowMs = 1_000, targetMs = 10))
        assertFalse(t.shouldSeek(nowMs = 1_030, targetMs = 20))
        assertFalse(t.shouldSeek(nowMs = 1_059, targetMs = 30))
        assertTrue(t.shouldSeek(nowMs = 1_060, targetMs = 40))
        // Same target again is dropped even after the interval.
        assertFalse(t.shouldSeek(nowMs = 2_000, targetMs = 40))
        assertTrue(t.shouldSeek(nowMs = 2_000, targetMs = 41))
    }

    @Test
    fun throttleResetsBetweenDrags() {
        val t = SeekThrottle(minIntervalMs = 60)
        assertTrue(t.shouldSeek(1_000, 10))
        t.reset()
        assertTrue(t.shouldSeek(1_001, 10))
    }

    @Test
    fun throttleBoundsSeeksFromA120HzDrag() {
        val t = SeekThrottle(minIntervalMs = SCRUB_SEEK_INTERVAL_MS)
        var seeks = 0
        // One second of 120 Hz input, a new target on each event.
        for (i in 0 until 120) if (t.shouldSeek(nowMs = i * 1_000L / 120, targetMs = i * 100L))
            seeks++
        assertTrue("seeks=$seeks", seeks in 15..17)
    }
}
