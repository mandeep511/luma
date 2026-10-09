package app.luma.feature.viewer.zoom

import androidx.compose.ui.geometry.MutableRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gesture-frame behaviour of the zoom state (no animations involved). */
class ViewerZoomStateTest {
    private fun state() =
        ViewerZoomState().apply { setGeometry(1080f, 2400f, 0f, 480f, 1080f, 1440f, 4096) }

    @Test
    fun pinchKeepsCentroidContentPoint() {
        val z = state()
        z.beginGesture()
        z.onGesture(cx = 800f, cy = 1000f, panX = 0f, panY = 0f, zoom = 2f)
        assertEquals(2f, z.scale, 0.0001f)
        // Content point under (800, 1000) at fit is 260px right of the box centre.
        assertEquals(800f - 540f - 260f * 2f, z.offsetX, 0.01f)
        assertTrue(z.isZoomed)
        assertFalse(z.isSettled)
    }

    @Test
    fun panPastEdgeIsResisted() {
        val z = state()
        z.beginGesture()
        z.onGesture(540f, 1200f, 0f, 0f, 2f) // centred at 2x: x bounds are ±540
        z.onGesture(540f, 1200f, 2000f, 0f, 1f)
        assertTrue(z.offsetX > 540f)
        assertTrue(z.offsetX < 540f + 168f)
        assertFalse(z.canPanX(10f))
        assertTrue(z.canPanX(-10f))
    }

    @Test
    fun atFitThereIsNoHorizontalPan() {
        val z = state()
        assertFalse(z.canPanX(10f))
        assertFalse(z.canPanX(-10f))
    }

    @Test
    fun resetSnapsToFitAndVisibleRegionIsWhole() {
        val z = state()
        z.beginGesture()
        z.onGesture(540f, 1200f, 0f, 0f, 3f)
        z.reset(null, animated = false)
        assertEquals(1f, z.scale, 0f)
        assertTrue(z.isSettled)
        val r = MutableRect(0f, 0f, 0f, 0f)
        z.visibleRegion(r)
        assertEquals(0f, r.left, 0f)
        assertEquals(1f, r.right, 0f)
        assertEquals(0f, r.top, 0f)
        assertEquals(1f, r.bottom, 0f)
    }
}
