package app.luma.feature.all

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Selection is by stable media id, counts can be inverted for select-all, and the saveable copy
 * survives process recreation. No Android or Compose UI is involved.
 */
class SelectionStateTest {
    @Test
    fun onlySelectedNamesTheOneExplicitSelection() {
        val selection = SelectionState()
        assertNull(selection.onlySelected())
        selection.start(41)
        assertEquals(41L, selection.onlySelected())
        selection.set(7, true)
        assertNull(
            "two selected photos are a batch, not a single current photo",
            selection.onlySelected(),
        )
        selection.selectAll()
        assertNull(
            "inverted select-all cannot name its survivor without resolving the snapshot",
            selection.onlySelected(),
        )
    }

    @Test
    fun beginOpensTheModeBeforeItsFirstPhotoIsKnown() {
        val selection = SelectionState()
        selection.begin()
        assertTrue("the cold day long press opens the mode immediately", selection.active)
        assertFalse("nothing is selected yet", selection.count > 0)
        assertFalse("it is not the viewer's sticky mode", selection.sticky)
        assertNull(selection.onlySelected())

        selection.set(41, true)
        selection.begin()
        assertEquals("begin never clears an item the user already chose", 1, selection.count)
        selection.clear()
        assertFalse(selection.active)
    }

    @Test
    fun selectionIsStableByMediaIdAndTogglingDoesNotDuplicateIds() {
        val selection = SelectionState()
        assertEquals(0, selection.count)
        assertFalse(selection.active)

        selection.start(41)
        selection.toggle(7)
        selection.toggle(41)
        selection.toggle(7)

        assertTrue(selection.active)
        assertEquals(0, selection.count)
        assertFalse(selection.isSelected(41))
        assertFalse(selection.isSelected(7))

        selection.clear()
        assertFalse(selection.active)
        assertFalse(selection.isSelected(41))
    }

    @Test
    fun selectAllCountsTheWholeResultAndExclusionsAreStable() {
        val selection = SelectionState()
        selection.total = 5_000
        selection.selectAll()

        assertTrue(selection.allSelected)
        assertEquals(5_000, selection.count)
        assertTrue(selection.isSelected(99))

        selection.toggle(99)
        assertFalse(selection.isSelected(99))
        assertEquals(4_999, selection.count)

        val snapshot = selection.snapshot()
        assertTrue(snapshot.allSelected)
        assertEquals(4_999, snapshot.count)
        assertEquals(listOf(99L), snapshot.ids.toList())
    }

    @Test
    fun selectOnlyKeepsTheFailedSubsetAndPrunesTheRest() {
        val selection = SelectionState()
        selection.start(1)
        selection.set(2, true)
        selection.selectOnly(longArrayOf(2))

        assertTrue(selection.active)
        assertFalse(selection.isSelected(1))
        assertTrue(selection.isSelected(2))
        assertEquals(1, selection.count)
    }

    @Test
    fun aLongPressSelectsExactlyThePressedPhoto() {
        val selection = SelectionState()
        selection.start(42)
        assertTrue(selection.active)
        assertEquals(1, selection.count)
        assertTrue(selection.isSelected(42))
        assertFalse(selection.isSelected(41))
        assertFalse(selection.isSelected(43))
    }

    @Test
    fun theViewerToggleAlwaysActivatesAndKeepsTheModeAlive() {
        val selection = SelectionState()
        assertTrue(selection.toggleInViewer(7))
        assertTrue(selection.active)
        assertTrue(selection.sticky)

        // Deselecting the last photo inside the viewer must not end selection mode: Back lands on a
        // grid that is still selecting (the expand flow's corner case).
        assertFalse(selection.toggleInViewer(7))
        assertEquals(0, selection.count)
        assertTrue(selection.active)
        assertTrue(selection.sticky)
        selection.exitIfEmpty()
        assertTrue("sticky mode survives an empty selection", selection.active)
    }

    @Test
    fun aPlainGridSelectionStillExitsWhenItEmpties() {
        val selection = SelectionState()
        selection.start(1)
        selection.set(1, false)
        selection.exitIfEmpty()
        assertFalse(selection.active)
        assertFalse(selection.sticky)
    }

    @Test
    fun theSaverRoundTripsTheStickyMode() {
        val selection = SelectionState()
        selection.toggleInViewer(5)
        val saved = with(SaverScope { true }) { SelectionState.Saver.run { save(selection) } }
        val restored = requireNotNull(SelectionState.Saver.restore(requireNotNull(saved)))
        assertTrue(restored.active)
        assertTrue(restored.sticky)
        assertTrue(restored.isSelected(5))
    }

    @Test
    fun saverRoundTripsMultipleIdsAndTheInvertedFlag() {
        val selection = SelectionState()
        selection.start(11)
        selection.set(12, true)
        selection.set(13, true)

        val scope = SaverScope { true }
        val saved = with(scope) { SelectionState.Saver.run { save(selection) } }
        val restored = requireNotNull(SelectionState.Saver.restore(requireNotNull(saved)))

        assertTrue(restored.active)
        assertFalse(restored.allSelected)
        assertEquals(3, restored.count)
        assertTrue(restored.isSelected(11))
        assertTrue(restored.isSelected(12))
        assertTrue(restored.isSelected(13))
        assertFalse(restored.isSelected(14))
    }

    @Test
    fun saverRoundTripsSelectAllExclusions() {
        val selection = SelectionState()
        selection.total = 40
        selection.selectAll()
        selection.toggle(3)

        val scope = SaverScope { true }
        val saved = with(scope) { SelectionState.Saver.run { save(selection) } }
        val restored = requireNotNull(SelectionState.Saver.restore(requireNotNull(saved)))

        assertTrue(restored.active)
        assertTrue(restored.allSelected)
        assertTrue(restored.isSelected(1))
        assertFalse(restored.isSelected(3))
    }
}
