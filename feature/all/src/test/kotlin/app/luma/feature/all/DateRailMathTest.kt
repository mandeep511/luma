package app.luma.feature.all

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rail's second generation is only tasteful if the invisible parts are honest: which boundary
 * is detentable, how fast a label may speak, and when a release is allowed to move the library.
 * These are pure decisions, so they are pinned here rather than discovered on a phone.
 */
class DateRailMathTest {

    private val months = floatArrayOf(0f, 0.02f, 0.04f, 0.06f, 0.08f, 0.10f)
    private val years = floatArrayOf(0f, 0.55f, 0.95f)

    @Test
    fun monthsAreDetentableOnlyWhenTheyHaveRoomUnderTheFinger() {
        // 0.02 of a 1000px track is 20px: legible.
        assertEquals(
            RailDetentLevel.Month,
            railDetentLevel(0.03f, months, years, trackPx = 1000f, minSpacingPx = 16f),
        )
        // The same months on a 500px track are 10px apart: the year takes over.
        assertEquals(
            RailDetentLevel.Year,
            railDetentLevel(0.03f, months, years, trackPx = 500f, minSpacingPx = 16f),
        )
        // Boundaries packed tighter than the finger can feel are not a detent.
        assertEquals(
            RailDetentLevel.None,
            railDetentLevel(
                0.5f,
                months,
                floatArrayOf(0f, 0.004f, 0.008f),
                trackPx = 500f,
                minSpacingPx = 16f,
            ),
        )
        // One isolated year mark is a legitimate landmark even though it is far away; the warp
        // itself only engages inside its window, so an isolated boundary never pulls from afar.
        assertEquals(
            RailDetentLevel.Year,
            railDetentLevel(0.5f, months, floatArrayOf(0f), trackPx = 500f, minSpacingPx = 16f),
        )
    }

    @Test
    fun theBoundaryIsTheNearestOneNotTheNextOne() {
        assertEquals(0.02f, detentBoundary(0.029f, RailDetentLevel.Month, months, years), 0.0001f)
        assertEquals(0.04f, detentBoundary(0.031f, RailDetentLevel.Month, months, years), 0.0001f)
        assertEquals(0.95f, detentBoundary(0.90f, RailDetentLevel.Year, months, years), 0.0001f)
        // No detent level means the finger itself, never a guessed snap.
        assertEquals(0.77f, detentBoundary(0.77f, RailDetentLevel.None, months, years), 0.0001f)
    }

    @Test
    fun fastTravelOnlyEarnsTheCoarseFact() {
        assertEquals(RailLabelLevel.Day, railLabelLevel(100f, 150f, 700f))
        assertEquals(RailLabelLevel.Month, railLabelLevel(300f, 150f, 700f))
        assertEquals(RailLabelLevel.Year, railLabelLevel(900f, 150f, 700f))
    }

    @Test
    fun oneJitterySampleCannotFlipTheLabel() {
        // A single 16ms sample at 2000px/s is pulled toward, never equal to, the raw speed.
        val once = lowPassSpeed(0f, 2000f, 16f, 60f)
        assertTrue("one frame is a sample, not a fact: $once", once < 500f)
        var smoothed = once
        repeat(20) { smoothed = lowPassSpeed(smoothed, 2000f, 16f, 60f) }
        assertTrue("a sustained scrub reaches the speed: $smoothed", smoothed > 1500f)
        assertEquals(2000f, lowPassSpeed(0f, 2000f, 16f, 0f), 0.0001f)
        assertEquals(12f, lowPassSpeed(12f, 2000f, 0f, 60f), 0.0001f)
    }

    @Test
    fun aReleaseSettlesOnlyWhenTheDetentWasRealAndTheContentIsClose() {
        assertTrue(
            shouldSettleOnDetent(
                fingerFraction = 0.021f,
                boundaryFraction = 0.02f,
                trackPx = 1000f,
                halfWidthPx = 14f,
                strength = 1f,
                contentDistanceRows = 0.4f,
                maxContentRows = 1.5f,
            )
        )
        // Too far from the boundary: the user let go somewhere else on purpose.
        assertFalse(
            shouldSettleOnDetent(
                0.04f,
                0.02f,
                1000f,
                14f,
                1f,
                0.4f,
                1.5f,
            )
        )
        // A fast scrub has no detent, so it must not move after release.
        assertFalse(shouldSettleOnDetent(0.021f, 0.02f, 1000f, 14f, 0f, 0.4f, 1.5f))
        // Content more than 1.5 rows away: let the grid stay where the finger left it.
        assertFalse(shouldSettleOnDetent(0.021f, 0.02f, 1000f, 14f, 1f, 2f, 1.5f))
    }

    @Test
    fun spacingAtTheEndsUsesTheOneSidedGap() {
        assertEquals(0.02f, localSpacing(months, 0), 0.0001f)
        assertEquals(0.02f, localSpacing(months, months.lastIndex), 0.0001f)
        assertEquals(1f, localSpacing(floatArrayOf(0.4f), 0), 0.0001f)
    }

    @Test
    fun aRailIndexIsClampedToTheRealRange() {
        assertEquals(0, railIndexFor(-0.2f, 100))
        assertEquals(100, railIndexFor(1.4f, 100))
        assertEquals(50, railIndexFor(0.5f, 100))
    }

    @Test
    fun rowsAreCountedByTheGridNotByTheItem() {
        assertEquals(0.5f, rowsBetween(10, 12, columns = 4), 0.0001f)
        assertEquals(2f, rowsBetween(10, 18, columns = 4), 0.0001f)
        assertEquals(Float.MAX_VALUE, rowsBetween(10, 18, columns = 0), 0.0001f)
    }
}
