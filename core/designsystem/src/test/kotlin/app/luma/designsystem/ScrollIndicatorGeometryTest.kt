package app.luma.designsystem

import app.luma.designsystem.component.LumaScrollSpring
import app.luma.designsystem.component.computeScrollIndicatorGeometry
import app.luma.designsystem.component.scrubTarget
import app.luma.designsystem.component.intraItemFraction
import app.luma.designsystem.component.isScrollIndicatorVisible
import app.luma.designsystem.component.lazyScrollFraction
import app.luma.designsystem.component.scrollIndicatorLeft
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The scroll thumb's geometry is a pure function so the position can be checked without Compose:
 * zero range hides it, the minimum length survives a 23k library, and the ends respect the inset.
 */
class ScrollIndicatorGeometryTest {

    @Test
    fun contentThatFitsHasNoThumb() {
        val geometry =
            computeScrollIndicatorGeometry(
                viewportLength = 1_000f,
                visibleShare = 1f,
                fraction = 0f,
                startInset = 12f,
                endInset = 12f,
                minThumbLength = 44f,
            )

        assertFalse(geometry.hasRange)
        assertEquals(0f, geometry.thumbLength, 0f)
        assertEquals(0f, geometry.thumbOffset, 0f)
    }

    @Test
    fun anEmptyViewportHasNoThumb() {
        val geometry =
            computeScrollIndicatorGeometry(
                viewportLength = 0f,
                visibleShare = 0.01f,
                fraction = 0f,
                startInset = 12f,
                endInset = 12f,
                minThumbLength = 44f,
            )

        assertFalse(geometry.hasRange)
    }

    @Test
    fun theThumbStartsAndEndsInsideTheVerticalInsets() {
        val viewport = 1_000f
        val start = 12f
        val end = 12f
        val track = viewport - start - end
        val thumb = track * 0.1f

        val top =
            computeScrollIndicatorGeometry(
                viewportLength = viewport,
                visibleShare = 0.1f,
                fraction = 0f,
                startInset = start,
                endInset = end,
                minThumbLength = 44f,
            )
        val bottom =
            computeScrollIndicatorGeometry(
                viewportLength = viewport,
                visibleShare = 0.1f,
                fraction = 1f,
                startInset = start,
                endInset = end,
                minThumbLength = 44f,
            )

        assertTrue(top.hasRange)
        assertEquals(start, top.thumbOffset, 0.01f)
        assertEquals(thumb, top.thumbLength, 0.01f)
        assertEquals(1f, bottom.fraction, 0.001f)
        assertEquals(viewport - end, bottom.thumbOffset + bottom.thumbLength, 0.01f)
    }

    @Test
    fun theThumbIsNeverShorterThanTheMinimum() {
        val geometry =
            computeScrollIndicatorGeometry(
                viewportLength = 2_400f,
                visibleShare = 0.000_8f,
                fraction = 0.5f,
                startInset = 12f,
                endInset = 12f,
                minThumbLength = 44f,
            )

        assertTrue(geometry.hasRange)
        assertEquals(44f, geometry.thumbLength, 0.01f)
        assertEquals(0.5f, geometry.fraction, 0.001f)
    }

    @Test
    fun theFractionMapsLinearlyAcrossTheRemainingTrack() {
        val geometry =
            computeScrollIndicatorGeometry(
                viewportLength = 1_000f,
                visibleShare = 0.5f,
                fraction = 0.5f,
                startInset = 12f,
                endInset = 12f,
                minThumbLength = 44f,
            )

        val thumb = (1_000f - 24f) / 2f
        assertEquals(thumb, geometry.thumbLength, 0.01f)
        // The track is 976 px (1,000 - 12 - 12), not 988: the thumb travels half the free space
        // after the thumb, measured from the track start.
        assertEquals(12f + (976f - thumb) / 2f, geometry.thumbOffset, 0.01f)
    }

    @Test
    fun insetsLargerThanTheViewportCollapseTheTrack() {
        val geometry =
            computeScrollIndicatorGeometry(
                viewportLength = 100f,
                visibleShare = 0.1f,
                fraction = 0f,
                startInset = 200f,
                endInset = 200f,
                minThumbLength = 44f,
            )

        assertFalse(geometry.hasRange)
    }

    @Test
    fun theThumbSitsOnTheTrailingEdgeInBothDirections() {
        assertEquals(395f, scrollIndicatorLeft(400f, 2f, 3f, rtl = false), 0.01f)
        assertEquals(2f, scrollIndicatorLeft(400f, 2f, 3f, rtl = true), 0.01f)
    }

    @Test
    fun visibilityNeedsBothRangeAndReveal() {
        assertTrue(isScrollIndicatorVisible(hasScrollRange = true, revealAlpha = 1f))
        assertFalse(isScrollIndicatorVisible(hasScrollRange = false, revealAlpha = 1f))
        assertFalse(isScrollIndicatorVisible(hasScrollRange = true, revealAlpha = 0f))
    }

    @Test
    fun aKnownTotalKeepsTheThumbStillWhenAPageAppends() {
        // Same viewport, same first item; only the loaded count grew (1024 -> 1280). With the
        // folder's real 5,000-item total both frames describe the same place.
        val before =
            lazyScrollFraction(
                firstIndex = 1_000,
                intra = 0.4f,
                loaded = 1_024,
                expected = 5_000,
                canScrollBackward = true,
                canScrollForward = true,
            )
        val after =
            lazyScrollFraction(
                firstIndex = 1_000,
                intra = 0.4f,
                loaded = 1_280,
                expected = 5_000,
                canScrollBackward = true,
                canScrollForward = true,
            )
        assertEquals(before, after, 0f)
    }

    @Test
    fun theLoadedEdgeOfAPagedListIsNotTheEndOfTheTrack() {
        val fraction =
            lazyScrollFraction(
                firstIndex = 1_279,
                intra = 0f,
                loaded = 1_280,
                expected = 5_000,
                canScrollBackward = true,
                canScrollForward = false,
            )

        assertTrue("a loaded page edge must not park the thumb at the bottom", fraction < 0.5f)
    }

    @Test
    fun withinItemProgressStaysInsideOneItem() {
        assertEquals(0.5f, intraItemFraction(offset = 50, itemSize = 100), 0.001f)
        assertEquals(1f, intraItemFraction(offset = 400, itemSize = 100), 0.001f)
        assertEquals(0f, intraItemFraction(offset = 20, itemSize = 0), 0.001f)
    }

    @Test
    fun theFirstFrameSnapsButLaterFramesNeverTeleport() {
        val spring = LumaScrollSpring(stiffness = 760f, damping = 47f)
        spring.snapTo(0f)
        // One late frame is long, but the thumb only moves part of the way.
        val afterOneFrame = spring.advance(target = 1f, dtSeconds = 1f / 30f)
        assertTrue("moved from the start", afterOneFrame > 0f)
        assertTrue("did not teleport on one frame", afterOneFrame < 0.9f)
    }

    @Test
    fun sixtyHertzAndOneTwentyHertzSettleTheSameWithinAHair() {
        fun run(stepsPerSecond: Int): Float {
            val spring = LumaScrollSpring(stiffness = 760f, damping = 47f)
            spring.snapTo(0f)
            val dt = 1f / stepsPerSecond
            repeat(stepsPerSecond / 4) { spring.advance(target = 1f, dtSeconds = dt) }
            return spring.value
        }

        val sixty = run(60)
        val oneTwenty = run(120)
        assertTrue(
            "60 Hz=$sixty and 120 Hz=$oneTwenty should be within a percent",
            abs(sixty - oneTwenty) < 0.01f,
        )
    }

    @Test
    fun aSettledSpringDoesNotKeepDrifting() {
        val spring = LumaScrollSpring(stiffness = 760f, damping = 47f)
        spring.snapTo(0f)
        repeat(120) { spring.advance(target = 1f, dtSeconds = 1f / 60f) }
        assertEquals(1f, spring.value, 0.002f)
        assertTrue(spring.isSettled)
    }

    @Test
    fun dragUsesFullExtentAndStopsAtLoadedEdge() {
        assertEquals(150, scrubTarget(0.15f, 200, 1001))
        assertEquals(150, scrubTarget(0.15f, 400, 1001))
        assertEquals(199, scrubTarget(0.9f, 200, 1001))
        assertEquals(999, scrubTarget(1f, 1000, 500))
        assertEquals(-1, scrubTarget(0f, 0, 1001))
    }
}
