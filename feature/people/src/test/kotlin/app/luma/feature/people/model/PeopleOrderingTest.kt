package app.luma.feature.people.model

import app.luma.core.model.PersonId
import org.junit.Assert.assertEquals
import org.junit.Test

/** The People grid must not reorder unnamed groups while clustering updates their counts. */
class PeopleOrderingTest {
    private fun person(id: Long, name: String?, count: Int) =
        PersonCard(PersonId(id), name, count, false, false, 0, false, null)

    private fun me(id: Long, name: String?, count: Int) =
        PersonCard(PersonId(id), name, count, true, false, 0, false, null)

    @Test
    fun youStayFirstAcrossACountOrNameChange() {
        val previous = listOf(1L, 2L, 3L, 4L)
        val next =
            listOf(
                person(2, "Asha", 482),
                me(3, "Rohan", 41),
                person(1, "Meera", 30),
                person(4, null, 27),
            )
        assertEquals(
            listOf(3L, 2L, 1L, 4L),
            stablePeopleOrder(previous, next).map { it.key },
        )
    }

    @Test
    fun changingWhoIsYouMovesThatPersonToTheTopImmediately() {
        val previous = listOf(1L, 2L, 3L)
        val next = listOf(me(1, "Asha", 10), person(2, "Rohan", 9), person(3, "Meera", 8))
        assertEquals(listOf(1L, 2L, 3L), stablePeopleOrder(previous, next).map { it.key })

        // The user re-marks "me" on person 2 in the same visit.
        val changed = listOf(person(1, "Asha", 10), me(2, "Rohan", 9), person(3, "Meera", 8))
        assertEquals(listOf(2L, 1L, 3L), stablePeopleOrder(previous, changed).map { it.key })
    }

    @Test
    fun youSurviveWithNoPhotosWhileEveryoneElseIsGone() {
        val next = listOf(me(9, null, 0))
        assertEquals(listOf(9L), stablePeopleOrder(listOf(1L, 2L), next).map { it.key })
    }

    @Test
    fun aCountChangeDoesNotMoveAGroupUnderTheFinger() {
        val previous = listOf(1L, 4L, 5L)
        // The catalog now returns the unnamed groups in the opposite count order.
        val next = listOf(person(1, "Asha", 482), person(5, null, 40), person(4, null, 27))
        assertEquals(
            listOf(1L, 4L, 5L),
            stablePeopleOrder(previous, next).map { it.key },
        )
    }

    @Test
    fun aNewlyFormedGroupIsAppendedInsteadOfInsertingAboveExistingOnes() {
        val previous = listOf(4L, 5L)
        val next = listOf(person(6, null, 90), person(5, null, 40), person(4, null, 27))
        assertEquals(
            listOf(4L, 5L, 6L),
            stablePeopleOrder(previous, next).map { it.key },
        )
    }

    @Test
    fun namedPeopleStayFirstInTheirCurrentNameOrder() {
        val previous = listOf(1L, 2L, 4L)
        val next =
            listOf(
                person(2, "Rohan", 216),
                person(1, "Asha", 482),
                person(4, null, 27),
            )
        assertEquals(
            listOf(2L, 1L, 4L),
            stablePeopleOrder(previous, next).map { it.key },
        )
    }

    @Test
    fun aGoneGroupIsDroppedAndTheRestKeepTheirPlaces() {
        val previous = listOf(4L, 5L, 6L)
        val next = listOf(person(6, null, 9), person(4, null, 27))
        assertEquals(listOf(4L, 6L), stablePeopleOrder(previous, next).map { it.key })
    }

    @Test
    fun theFirstEmissionKeepsTheCatalogOrder() {
        val next = listOf(person(5, null, 40), person(4, null, 27))
        assertEquals(next, stablePeopleOrder(emptyList(), next))
    }
}
