package app.luma.feature.people.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Collage from a person page: only an explicit 2–9 photos, never a select-all scope. */
class PersonCollageSelectionTest {
    @Test
    fun twoThroughNineChosenPhotosAreAccepted() {
        assertEquals(listOf(1L, 2L), personCollageSelection(setOf(1L, 2L), allSelected = false))
        assertEquals(9, personCollageSelection((1L..9L).toSet(), allSelected = false)?.size)
    }

    @Test
    fun onePhotoIsNotEnough() {
        assertNull(personCollageSelection(setOf(1L), allSelected = false))
    }

    @Test
    fun tenPhotosIsTooMany() {
        assertNull(personCollageSelection((1L..10L).toSet(), allSelected = false))
    }

    @Test
    fun selectAllIsAScopeAndNeverACollage() {
        assertNull(personCollageSelection((1L..4L).toSet(), allSelected = true))
    }
}
