package app.luma.feature.people.model

import app.luma.core.model.PersonId
import org.junit.Assert.assertEquals
import org.junit.Test

/** The People grid must not reorder unnamed groups while clustering updates their counts. */
class PeopleOrderingTest {
    private fun person(id: Long, name: String?, count: Int) =
        PersonCard(PersonId(id), name, count, false, false, 0, false, null)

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
