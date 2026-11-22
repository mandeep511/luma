package app.luma.designsystem

import app.luma.designsystem.component.computeScrollIndicatorGeometry
import app.luma.designsystem.component.isScrollIndicatorVisible
import app.luma.designsystem.component.scrollIndicatorLeft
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
                contentLength = 1_000f,
                scrollOffset = 0f,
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
                contentLength = 10_000f,
                scrollOffset = 0f,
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
                contentLength = 10_000f,
                scrollOffset = 0f,
                startInset = start,
                endInset = end,
                minThumbLength = 44f,
            )
        val bottom =
            computeScrollIndicatorGeometry(
                viewportLength = viewport,
                contentLength = 10_000f,
                scrollOffset = 9_000f,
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
                contentLength = 2_990_000f,
                scrollOffset = 1_495_000f,
                startInset = 12f,
                endInset = 12f,
                minThumbLength = 44f,
            )

        assertTrue(geometry.hasRange)
        assertEquals(44f, geometry.thumbLength, 0.01f)
        assertEquals(0.5f, geometry.fraction, 0.02f)
    }

    @Test
    fun theOffsetMapsLinearlyAcrossTheRemainingTrack() {
        val geometry =
            computeScrollIndicatorGeometry(
                viewportLength = 1_000f,
                contentLength = 2_000f,
                scrollOffset = 500f,
                startInset = 12f,
                endInset = 12f,
                minThumbLength = 44f,
            )

        val thumb = (1_000f - 24f) / 2f
        assertEquals(thumb, geometry.thumbLength, 0.01f)
        // The track is 976 px (1,000 - 12 - 12), not 988: the offset is half the free space
        // after the thumb, measured from the track start.
        assertEquals(12f + (976f - thumb) / 2f, geometry.thumbOffset, 0.01f)
    }

    @Test
    fun insetsLargerThanTheViewportCollapseTheTrack() {
        val geometry =
            computeScrollIndicatorGeometry(
                viewportLength = 100f,
                contentLength = 1_000f,
                scrollOffset = 0f,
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
}
