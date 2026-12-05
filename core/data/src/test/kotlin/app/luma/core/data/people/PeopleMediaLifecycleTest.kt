package app.luma.core.data.people

import androidx.room3.withWriteTransaction
import app.luma.core.data.TestCatalog
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.PersonEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Media triggers must keep People honest even when no face remains to drive a regroup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleMediaLifecycleTest {
    @Test
    fun deletingTheLastPhotoClearsItsSummaryWithoutTouchingAnotherPerson() = runBlocking {
        TestCatalog().use { catalog ->
            seedPeople(catalog)
            val dao = catalog.db.peopleDao()
            val other = dao.person(2)
            assertEquals(1, dao.person(1)!!.photoCount)

            catalog.db.mediaDao().deleteByIds(listOf(1))

            val owner = dao.person(1)!!
            assertEquals("explicit identity is retained", "Owner", owner.name)
            assertEquals(0, owner.photoCount)
            assertNull(owner.coverFaceId)
            assertFalse(dao.observePeople(false).first().any { it.id == owner.id })
            assertEquals("unrelated summaries are not rewritten", other, dao.person(2))
            assertTrue(dao.facesIn(1).isEmpty())
        }
    }

    @Test
    fun aDisconnectedSourceHidesPeopleAndRestorationReusesTheirStoredDecisions() = runBlocking {
        TestCatalog().use { catalog ->
            seedPeople(catalog)
            val media = catalog.db.mediaDao()
            val dao = catalog.db.peopleDao()
            val source = media.byId(1)!!.sourceId
            val evidence = dao.facesIn(1).single()

            media.markSourceInaccessible(source)
            assertTrue(dao.observePeople(false).first().isEmpty())
            assertEquals(0, dao.person(1)!!.photoCount)
            assertNull(dao.person(1)!!.coverFaceId)
            assertEquals(
                "dormant face decisions survive lost access",
                evidence,
                dao.facesIn(1).single(),
            )

            media.markAccessible(listOf(1, 2, 3))
            assertEquals(1, dao.person(1)!!.photoCount)
            assertEquals(1L, dao.person(1)!!.coverFaceId)
            assertEquals(evidence, dao.facesIn(1).single())
            assertEquals(setOf(1L, 2L), dao.observePeople(false).first().map { it.id }.toSet())
        }
    }

    @Test
    fun aSameCountVisibilitySwapRefreshesTheCoverWithoutACountChangeSignal() = runBlocking {
        TestCatalog().use { catalog ->
            seedPeople(catalog, additionalOwnerFace = true)
            val media = catalog.db.mediaDao()
            val dao = catalog.db.peopleDao()
            val count = dao.regroupFaceCount()
            val other = dao.person(2)
            assertEquals(1L, dao.person(1)!!.coverFaceId)

            catalog.db.withWriteTransaction {
                media.markInaccessible(listOf(1))
                media.markAccessible(listOf(3))
            }

            assertEquals(
                "a distinct-count observer may see no change",
                count,
                dao.regroupFaceCount(),
            )
            assertEquals(1, dao.person(1)!!.photoCount)
            assertEquals(3L, dao.person(1)!!.coverFaceId)
            assertEquals(other, dao.person(2))
            assertEquals(3L, dao.observePeople(false).first().single { it.id == 1L }.coverMediaId)
        }
    }

    private suspend fun seedPeople(catalog: TestCatalog, additionalOwnerFace: Boolean = false) {
        catalog.seed(3)
        val dao = catalog.db.peopleDao()
        dao.upsertPersons(listOf(person(1, "Owner"), person(2, "Other")))
        val faces = mutableListOf(face(1, 1), face(2, 2))
        if (additionalOwnerFace) {
            catalog.db.mediaDao().markInaccessible(listOf(3))
            faces += face(3, 1)
        }
        dao.upsertFaces(faces)
        dao.refreshPersons(listOf(1, 2), TestCatalog.NOW)
    }

    private fun person(id: Long, name: String) =
        PersonEntity(id, name, null, false, 0, false, false, 0, TestCatalog.NOW, TestCatalog.NOW)

    private fun face(id: Long, person: Long) =
        FaceEntity(
            id = id,
            mediaId = id,
            boxLeft = .1f,
            boxTop = .1f,
            boxRight = .3f,
            boxBottom = .3f,
            quality = .95f,
            sizePx = 120,
            frontal = true,
            sharp = true,
            occluded = false,
            personId = person,
            clusterId = null,
            assignment = 3,
            ambiguous = false,
            sortKey = id,
            embedding = null,
            createdAtMillis = TestCatalog.NOW,
        )
}
