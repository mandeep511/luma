package app.luma.designsystem.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for "long-pressing one photo selects the whole row and the photo beneath it".
 *
 * A long press selects exactly the pressed tile. Extending the range - and the edge auto-scroll
 * that moves content under a still finger - requires a real drag past touch slop; otherwise the
 * grid scrolled under the press and the range grew by itself.
 */
class LumaGridDragSelectionTest {
    private val slop = 8f

    @Test
    fun aStillFingerNeverArmsTheRange() {
        assertFalse(LumaGridDragArmed.armed(100f, 100f, 100f, 100f, slop))
        assertFalse("sub-slop tremor", LumaGridDragArmed.armed(100f, 100f, 104f, 103f, slop))
    }

    @Test
    fun aRealDragArmsTheRange() {
        assertTrue(LumaGridDragArmed.armed(100f, 100f, 100f, 130f, slop))
        assertTrue(LumaGridDragArmed.armed(100f, 100f, 130f, 100f, slop))
    }

    @Test
    fun theThresholdIsEuclideanNotPerAxis() {
        // 6dp on each axis is 8.49dp of travel: past an 8dp slop, though neither axis is.
        assertTrue(LumaGridDragArmed.armed(0f, 0f, 6f, 6f, slop))
    }

    @Test
    fun exactlyTheSlopDoesNotArm() {
        assertFalse(LumaGridDragArmed.armed(0f, 0f, slop, 0f, slop))
    }

    /** A tiny model of the grid: one id per index, headers are null, selection is a set. */
    private class Model(val headerAt: Set<Int> = emptySet()) {
        val selected = mutableSetOf<Long>()
        val began = mutableListOf<Long>()
        var ended = 0
        val drag =
            LumaGridDragSelection().apply {
                idAt = { index -> if (index in headerAt) null else index.toLong() }
                isSelected = { it in selected }
                setSelected = { id, on -> if (on) selected += id else selected -= id }
                onBegin = { began += it }
                onEnd = { ended++ }
            }
    }

    @Test
    fun onePressSelectsExactlyThePressedItem() {
        val m = Model()
        assertTrue(m.drag.begin(4))
        assertEquals(setOf(4L), m.selected)
        assertEquals(listOf(4L), m.began)
        m.drag.end()
        assertEquals(1, m.ended)
    }

    @Test
    fun draggingUpThenBackRestoresTheOriginalSelection() {
        val m = Model()
        m.selected += 2L
        m.drag.begin(5)
        m.drag.move(8)
        // The range starts at the pressed photo, not at the top of the list.
        assertEquals(setOf(2L, 5L, 6L, 7L, 8L), m.selected)
        m.drag.move(5)
        assertEquals(setOf(2L, 5L), m.selected)
    }

    @Test
    fun aHeaderDoesNotMoveTheRange() {
        val m = Model(headerAt = setOf(6))
        m.drag.begin(4)
        m.drag.move(6)
        assertEquals(setOf(4L), m.selected)
        m.drag.move(8)
        assertEquals(setOf(4L, 5L, 7L, 8L), m.selected)
    }

    @Test
    fun draggingFromASelectedPhotoDeselectsItsRange() {
        val m = Model()
        m.selected += (3L..8L)
        m.drag.begin(5)
        m.drag.move(7)
        assertEquals(setOf(3L, 4L, 8L), m.selected)
        m.drag.move(5)
        // The pressed photo stays toggled: reversing restores the crossed range, not the anchor.
        assertEquals(setOf(3L, 4L, 6L, 7L, 8L), m.selected)
    }

    @Test
    fun aSlowDragCrossesEachIndexOnlyOnce() {
        val m = Model()
        m.drag.begin(0)
        var writes = 0
        m.drag.setSelected = { id, on ->
            writes++
            if (on) m.selected += id else m.selected -= id
        }
        m.drag.move(1)
        m.drag.move(2)
        m.drag.move(2)
        m.drag.move(3)
        // The anchor was written by the real setter, before this one replaced it for counting.
        assertEquals(3, writes)
        assertEquals((0L..3L).toSet(), m.selected)
    }
}
