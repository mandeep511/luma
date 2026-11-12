package app.luma.feature.all

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for "long-pressing one photo selects the whole row and the photo beneath it".
 *
 * A long press selects exactly the pressed tile. Extending the range — and the edge auto-scroll
 * that moves content under a still finger — requires a real drag past touch slop; otherwise the
 * grid scrolled under the press and the range grew by itself.
 */
class GridDragSelectTest {
    private val slop = 8f

    @Test
    fun aStillFingerNeverArmsTheRange() {
        assertFalse(GridDragSelect.armed(100f, 100f, 100f, 100f, slop))
        assertFalse("sub-slop tremor", GridDragSelect.armed(100f, 100f, 104f, 103f, slop))
    }

    @Test
    fun aRealDragArmsTheRange() {
        assertTrue(GridDragSelect.armed(100f, 100f, 100f, 130f, slop))
        assertTrue(GridDragSelect.armed(100f, 100f, 130f, 100f, slop))
    }

    @Test
    fun theThresholdIsEuclideanNotPerAxis() {
        // 6dp on each axis is 8.49dp of travel: past an 8dp slop, though neither axis is.
        assertTrue(GridDragSelect.armed(0f, 0f, 6f, 6f, slop))
    }

    @Test
    fun exactlyTheSlopDoesNotArm() {
        assertFalse(GridDragSelect.armed(0f, 0f, slop, 0f, slop))
    }
}
