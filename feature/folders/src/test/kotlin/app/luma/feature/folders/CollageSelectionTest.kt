package app.luma.feature.folders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Collage from a folder/collection selection: only an explicit 2–9 photos. A whole-view select-all is
 * a scope, not an arrangement of chosen photos, so it is refused here exactly like it is on All.
 */
class CollageSelectionTest {
    private fun snapshot(count: Int, allSelected: Boolean = false): SelectionSnapshot =
        SelectionSnapshot(
            allSelected = allSelected,
            ids = LongArray(if (allSelected) 0 else count) { (it + 1).toLong() },
            count = count,
        )

    @Test
    fun twoThroughNineExplicitPhotosAreAccepted() {
        assertEquals(listOf(1L, 2L), collageSelection(snapshot(2)))
        assertEquals(9, collageSelection(snapshot(9))?.size)
    }

    @Test
    fun onePhotoIsNotEnough() {
        assertNull(collageSelection(snapshot(1)))
    }

    @Test
    fun tenPhotosIsTooMany() {
        assertNull(collageSelection(snapshot(10)))
    }

    @Test
    fun selectAllIsAScopeAndNeverACollage() {
        assertNull(collageSelection(snapshot(count = 4_000, allSelected = true)))
    }
}
