package app.luma.feature.search.state

import app.luma.core.model.NormBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionMathTest {
    @Test
    fun fitPadsTheBoundingShapeAndSnapsToTheImage() {
        val box = RegionMath.fit(0.40f, 0.50f, 0.60f, 0.70f)
        assertEquals(0.365f, box.left, 0.001f)
        assertEquals(0.465f, box.top, 0.001f)
        assertEquals(0.635f, box.right, 0.001f)
        assertEquals(0.735f, box.bottom, 0.001f)
    }

    @Test
    fun fitNeverLeavesTheImageAndKeepsAUsableMinimum() {
        val corner = RegionMath.fit(0.94f, 0.95f, 0.98f, 0.99f)
        assertTrue(corner.left >= 0f && corner.top >= 0f)
        assertTrue(corner.right <= 1f && corner.bottom <= 1f)
        assertTrue(corner.width >= RegionMath.MIN_SIZE - 0.0001f)
        assertTrue(corner.height >= RegionMath.MIN_SIZE - 0.0001f)

        val tap = RegionMath.fit(0.5f, 0.5f, 0.5f, 0.5f)
        assertEquals(RegionMath.MIN_SIZE, tap.width, 0.0001f)
        assertEquals(RegionMath.MIN_SIZE, tap.height, 0.0001f)
    }

    @Test
    fun moveStaysInsideTheImageAndKeepsSize() {
        val box = NormBox(0.1f, 0.1f, 0.4f, 0.3f)
        val moved = RegionMath.move(box, 1f, 1f)
        assertEquals(0.7f, moved.left, 0.0001f)
        assertEquals(0.8f, moved.top, 0.0001f)
        assertEquals(0.3f, moved.width, 0.0001f)
        assertEquals(0.2f, moved.height, 0.0001f)
    }

    @Test
    fun resizeMovesOneEdgeAndNeverInvertsTheBox() {
        val box = NormBox(0.2f, 0.2f, 0.8f, 0.8f)
        val left = RegionMath.resize(box, RegionHandle.Left, -0.4f, 0f)
        assertEquals(0.0f, left.left, 0.0001f)
        assertEquals(0.8f, left.right, 0.0001f)

        // Dragging the left edge past the right edge clamps to the minimum, never a negative box.
        val clamped = RegionMath.resize(box, RegionHandle.Left, 2f, 0f)
        assertEquals(0.8f - RegionMath.MIN_SIZE, clamped.left, 0.0001f)
        assertTrue(clamped.left < clamped.right)

        val corner = RegionMath.resize(box, RegionHandle.BottomRight, 0.5f, 0.5f)
        assertEquals(1f, corner.right, 0.0001f)
        assertEquals(1f, corner.bottom, 0.0001f)
    }

    @Test
    fun handleHitTestingPrefersCornersThenEdgesThenInside() {
        val box = NormBox(0.2f, 0.2f, 0.8f, 0.8f)
        assertEquals(RegionHandle.TopLeft, RegionMath.handleAt(box, 0.2f, 0.2f))
        assertEquals(RegionHandle.BottomRight, RegionMath.handleAt(box, 0.8f, 0.8f))
        assertEquals(RegionHandle.Left, RegionMath.handleAt(box, 0.2f, 0.5f))
        assertEquals(RegionHandle.Top, RegionMath.handleAt(box, 0.5f, 0.2f))
        assertEquals(RegionHandle.Inside, RegionMath.handleAt(box, 0.5f, 0.5f))
        assertEquals(RegionHandle.None, RegionMath.handleAt(box, 0.05f, 0.05f))
        assertEquals(RegionHandle.None, RegionMath.handleAt(null, 0.5f, 0.5f))
    }

    @Test
    fun areaAndUsabilityFollowTheBox() {
        assertEquals(0.36f, RegionMath.areaOf(NormBox(0.2f, 0.2f, 0.8f, 0.8f)), 0.0001f)
        assertTrue(RegionMath.isUsable(NormBox(0.1f, 0.1f, 0.3f, 0.3f)))
        assertFalse(RegionMath.isUsable(NormBox(0.5f, 0.5f, 0.5f, 0.5f)))
        assertFalse(RegionMath.isUsable(null))
    }
}
