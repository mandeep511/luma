package app.luma.designsystem

import app.luma.designsystem.component.RootPageGesture
import app.luma.designsystem.component.RootSwipeAxis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The root swipe is a host-level gesture that can steal the grid's vertical scroll or jump tabs by
 * accident if any gate is wrong. These are the pure gates the recognizer calls, tested without a
 * composition.
 */
class RootPageGestureTest {

    private fun target(
        index: Int = 0,
        dx: Float,
        dy: Float = 0f,
        velocityX: Float = 0f,
        rtl: Boolean = false,
        enabled: Boolean = true,
        scrolling: Boolean = false,
        inEdgeZone: Boolean = false,
        commitPx: Float = 200f,
        flingPx: Float = 60f,
        flingVelocityPx: Float = 2400f,
        pageCount: Int = 3,
    ) = RootPageGesture.target(
        index = index,
        dx = dx,
        dy = dy,
        velocityX = velocityX,
        rtl = rtl,
        enabled = enabled,
        scrolling = scrolling,
        inEdgeZone = inEdgeZone,
        commitPx = commitPx,
        flingPx = flingPx,
        flingVelocityPx = flingVelocityPx,
        pageCount = pageCount,
    )

    @Test
    fun axisWaitsForSlopThenLocksToTheDominantAxis() {
        assertEquals(RootSwipeAxis.None, RootPageGesture.axis(4f, 3f, slopPx = 24f))
        assertEquals(RootSwipeAxis.Horizontal, RootPageGesture.axis(40f, 10f, slopPx = 24f))
        assertEquals(RootSwipeAxis.Vertical, RootPageGesture.axis(20f, 40f, slopPx = 24f))
        // A diagonal 1:1 drag is a vertical scroll: the list must win.
        assertEquals(RootSwipeAxis.Vertical, RootPageGesture.axis(40f, 40f, slopPx = 24f))
    }

    @Test
    fun travelCommitsForwardAndBackwardInLtr() {
        assertEquals(1, target(index = 0, dx = -240f))
        assertEquals(2, target(index = 1, dx = -240f))
        assertEquals(1, target(index = 2, dx = 240f))
        assertEquals(0, target(index = 1, dx = 240f))
    }

    @Test
    fun theFirstAndLastRootsDoNotWrap() {
        assertNull(target(index = 0, dx = 240f))
        assertNull(target(index = 2, dx = -240f))
    }

    @Test
    fun rtlMirrorsThePhysicalDirectionOnly() {
        assertEquals(1, target(index = 0, dx = 240f, rtl = true))
        assertEquals(0, target(index = 1, dx = -240f, rtl = true))
        assertNull(target(index = 0, dx = -240f, rtl = true))
    }

    @Test
    fun everyBlockingStateSuppressesTheGesture() {
        assertNull(target(dx = -400f, enabled = false))
        assertNull(target(dx = -400f, scrolling = true))
        assertNull(target(dx = -400f, inEdgeZone = true))
        assertNull(target(index = 9, dx = -400f))
        assertNull(target(index = 0, dx = -400f, pageCount = 1))
    }

    @Test
    fun verticalDominanceWinsOverHorizontalTravel() {
        assertNull(target(dx = -300f, dy = 400f))
        assertEquals(1, target(dx = -300f, dy = 120f))
    }

    @Test
    fun aWobbleDoesNotPageButADeliberateFlingDoes() {
        assertNull(target(dx = -30f, velocityX = -100f))
        assertNull("travel alone, slow", target(dx = -120f))
        assertEquals(
            "a short deliberate fling still pages",
            1,
            target(dx = -80f, velocityX = -2600f),
        )
        // The same short travel without the speed is only a drag.
        assertNull(target(dx = -80f, velocityX = -300f))
    }

    @Test
    fun systemBackGestureEdgesAreExcluded() {
        assertEquals(true, RootPageGesture.inEdgeZone(10f, 1080f, startPx = 48f, endPx = 48f))
        assertEquals(true, RootPageGesture.inEdgeZone(1060f, 1080f, startPx = 48f, endPx = 48f))
        assertEquals(false, RootPageGesture.inEdgeZone(540f, 1080f, startPx = 48f, endPx = 48f))
    }

    @Test
    fun aFlingBelowTheSpeedThresholdNeedsFullTravel() {
        assertNull(
            target(
                dx = -80f,
                velocityX = -2300f,
                commitPx = 200f,
                flingPx = 60f,
                flingVelocityPx = 2400f,
            )
        )
        assertEquals(
            1,
            target(
                dx = -80f,
                velocityX = -2500f,
                commitPx = 200f,
                flingPx = 60f,
                flingVelocityPx = 2400f,
            ),
        )
    }
}
