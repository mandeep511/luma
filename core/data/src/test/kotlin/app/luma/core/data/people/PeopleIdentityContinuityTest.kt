package app.luma.core.data.people

import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.PersonEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PeopleIdentityContinuityTest {
    @Test
    fun splitRetainsAnOldIdentityOnlyOnItsLargestPromotableOverlap() {
        val before = (1L..8L).map { face(it, 7, null) }
        val after = before.map { it.copy(personId = null, clusterId = if (it.id <= 5) 10 else 20) }
        val result = PeopleIdentityContinuity.owners(before, after, emptyMap(), listOf(person(7)))
        assertEquals(mapOf(10L to 7L), result)
        assertEquals(
            result,
            PeopleIdentityContinuity.owners(
                before.reversed(),
                after.reversed(),
                emptyMap(),
                listOf(person(7)),
            ),
        )
    }

    @Test
    fun anchorsWinAndTheOtherComponentCanStillReuseTheOldName() {
        val before = (1L..7L).map { face(it, 7, null) }
        val after = before.map { it.copy(personId = null, clusterId = if (it.id <= 4) 10 else 20) }
        assertEquals(
            mapOf(10L to 8L, 20L to 7L),
            PeopleIdentityContinuity.owners(
                before,
                after,
                mapOf(10L to 8L),
                listOf(person(7), person(8)),
            ),
        )
    }

    @Test
    fun tinyOrUncertainComponentsCannotBorrowAnExistingIdentity() {
        val before = (1L..3L).map { face(it, 7, null) }
        val after = before.map { it.copy(personId = null, clusterId = 10, ambiguous = it.id == 3L) }
        assertFalse(
            PeopleIdentityContinuity.owners(before, after, emptyMap(), listOf(person(7)))
                .containsKey(10L)
        )
    }

    @Test
    fun anOldDisplayIdCannotOverrideARejection() {
        val before = (1L..3L).map { face(it, 7, null) }
        val after = before.map { it.copy(personId = null, clusterId = 10) }
        val rejection = app.luma.core.database.model.FaceConstraintEntity(1, 1, 7, 1, 1)
        assertFalse(
            PeopleIdentityContinuity.owners(
                    before,
                    after,
                    emptyMap(),
                    listOf(person(7)),
                    listOf(rejection),
                )
                .containsKey(10L)
        )
    }

    private fun person(id: Long) =
        PersonEntity(id, "owner-label", null, false, 0, false, false, 0, 1, 1)

    private fun face(id: Long, person: Long?, cluster: Long?) =
        FaceEntity(
            id,
            id,
            .1f,
            .1f,
            .3f,
            .3f,
            .95f,
            120,
            true,
            true,
            false,
            person,
            cluster,
            1,
            false,
            id,
            byteArrayOf(127, 0, 0),
            1,
            "test.continuity",
            1,
        )
}
