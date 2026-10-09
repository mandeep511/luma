package app.luma.feature.viewer.zoom

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomMathTest {
    private val out = FloatArray(2)

    @Test
    fun fitRectContainsAndCentres() {
        val r = fitRect(Size(1080f, 2400f), 3072, 4096)
        assertEquals(1080f, r.width, 0.01f)
        assertEquals(1440f, r.height, 0.01f)
        assertEquals(480f, r.top, 0.01f)
        val wide = fitRect(Size(1080f, 2400f), 4000, 1600)
        assertEquals(0f, wide.left, 0.01f)
        assertEquals(432f, wide.height, 0.01f)
    }

    @Test
    fun boundsCentreWhenSmallerThanViewport() {
        ZoomMath.offsetBounds(1080f, 540f, 1080f, 1f, out)
        assertEquals(0f, out[0], 0f)
        assertEquals(0f, out[1], 0f)
        // Height 1440 in a 2400 viewport at 1.2x (1728) is still smaller: locked at centre.
        ZoomMath.offsetBounds(2400f, 1200f, 1440f, 1.2f, out)
        assertEquals(0f, out[0], 0f)
        assertEquals(0f, out[1], 0f)
    }

    @Test
    fun boundsLetEdgesReachViewportEdges() {
        ZoomMath.offsetBounds(1080f, 540f, 1080f, 2f, out)
        assertEquals(-540f, out[0], 0.01f)
        assertEquals(540f, out[1], 0.01f)
    }

    @Test
    fun zoomAboutCentroidKeepsContentPointFixed() {
        val anchor = 800f
        val centre = 540f
        val o0 = 30f
        val s0 = 1.5f
        val s1 = 3f
        val o1 = ZoomMath.offsetForZoomAbout(anchor, centre, o0, s0, s1)
        val q0 = (anchor - centre - o0) / s0
        val q1 = (anchor - centre - o1) / s1
        assertEquals(q0, q1, 0.0001f)
    }

    @Test
    fun viscousEdgeIsMonotonicAndBounded() {
        var last = 0f
        for (d in 1..2000 step 50) {
            val v = ZoomMath.viscous(d.toFloat(), 168f)
            assertTrue(v > last)
            assertTrue(v < 168f)
            last = v
        }
        assertEquals(-ZoomMath.viscous(100f, 64f), ZoomMath.viscous(-100f, 64f), 0f)
        assertEquals(300f, ZoomMath.unviscous(ZoomMath.viscous(300f, 168f), 168f), 0.5f)
    }

    @Test
    fun rubberScaleNeverBelowGestureMinimum() {
        assertEquals(1f, ZoomMath.rubberScale(1f, 4f), 0f)
        assertTrue(ZoomMath.rubberScale(0.2f, 4f) >= ZoomMath.MIN_GESTURE_SCALE)
        assertTrue(ZoomMath.rubberScale(8f, 4f) < 8f)
        assertTrue(ZoomMath.rubberScale(8f, 4f) > 4f)
    }

    @Test
    fun doubleTapTogglesBetweenFitAndDetail() {
        // Portrait 3:4 on a tall phone: filling the height needs 2400/1440 = 1.67 < 2.5.
        assertEquals(2.5f, ZoomMath.doubleTapTarget(1f, 1080f, 1440f, 1080f, 2400f, 8f), 0f)
        // Panorama: filling the height needs 2400/432 = 5.56.
        val pano = ZoomMath.doubleTapTarget(1f, 1080f, 432f, 1080f, 2400f, 16f)
        assertEquals(2400f / 432f, pano, 0.01f)
        assertEquals(4f, ZoomMath.doubleTapTarget(1f, 1080f, 432f, 1080f, 2400f, 4f), 0f)
        assertEquals(1f, ZoomMath.doubleTapTarget(3f, 1080f, 1440f, 1080f, 2400f, 8f), 0f)
    }

    @Test
    fun maxScaleFollowsSourceResolution() {
        assertEquals(4f, ZoomMath.maxScale(1080, 1080f), 0f)
        assertEquals(16f, ZoomMath.maxScale(16000, 1080f), 0f)
        assertEquals(4096f / 1080f * 3f, ZoomMath.maxScale(4096, 1080f), 0.01f)
    }

    @Test
    fun edgeDetectionForPagingHandOff() {
        assertTrue(ZoomMath.atEdge(540f, -540f, 540f, delta = 10f))
        assertFalse(ZoomMath.atEdge(540f, -540f, 540f, delta = -10f))
        assertFalse(ZoomMath.atEdge(0f, -540f, 540f, delta = 10f))
    }

    @Test
    fun visibleSpanAtFitIsWholeImage() {
        ZoomMath.visibleSpan(1080f, 540f, 1080f, 1f, 0f, out)
        assertEquals(0f, out[0], 0f)
        assertEquals(1f, out[1], 0f)
        // 2x, panned fully right (offset -540): the right half is visible.
        ZoomMath.visibleSpan(1080f, 540f, 1080f, 2f, -540f, out)
        assertEquals(0.5f, out[0], 0.0001f)
        assertEquals(1f, out[1], 0.0001f)
    }
}
