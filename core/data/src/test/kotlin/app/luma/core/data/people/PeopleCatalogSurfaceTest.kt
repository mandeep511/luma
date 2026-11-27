package app.luma.core.data.people

import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.database.model.FaceClusterEntity
import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.PersonEntity
import app.luma.core.model.FaceAssignment
import app.luma.core.model.FaceId
import app.luma.core.model.PersonCorrection
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real-catalog checks for surface reachability, person pruning and anchor detachment. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleCatalogSurfaceTest {
    @Test
    fun onePhotoClustersAreUngroupedAndTwoPhotoClustersAreReviewable() = runBlocking {
        withRepository { catalog, people, dao ->
            catalog.seed(8)
            val media = catalog.db.mediaDao().visibleRows((1L..8L).toList()).associateBy { it.id }
            dao.upsertFaces(
                listOf(
                    face(1, 1, 0.0, media.getValue(1).revision),
                    face(2, 2, 0.0, media.getValue(2).revision),
                    face(3, 3, 90.0, media.getValue(3).revision),
                    face(4, 4, 180.0, media.getValue(4).revision),
                    face(5, 5, 180.0, media.getValue(5).revision),
                    face(6, 6, 180.0, media.getValue(6).revision),
                )
            )
            assertTrue(people.rebuildAutomaticGroups())

            val rows = dao.regroupFaces().associateBy { it.id }
            // Two photos with no person row: kept as a Suggested cluster and reachable in Review.
            assertNotNull(rows.getValue(1).clusterId)
            assertEquals(rows.getValue(1).clusterId, rows.getValue(2).clusterId)
            assertEquals(1, rows.getValue(1).assignment)
            assertNull(rows.getValue(1).personId)
            // One photo: an honest ungrouped observation, not a Suggested identity.
            assertNull(rows.getValue(3).clusterId)
            assertEquals(0, rows.getValue(3).assignment)
            assertNull(rows.getValue(3).personId)
            // Three photos: a real automatic person.
            assertNotNull(rows.getValue(4).personId)

            val review = dao.observeReview(null, 50).first().map { it.id }.toSet()
            assertTrue(review.contains(1L))
            assertTrue(review.contains(2L))
            assertFalse(review.contains(3L))
            val visible = dao.observePeople(false).first()
            assertEquals(1, visible.size)
            assertEquals(3, visible.single().photoCount)
        }
    }

    @Test
    fun photoExclusiveThresholdSeparatesRealGroupsFromGeneratedGrids() = runBlocking {
        withRepository { _, people, _ ->
            // Real group photos measured on 27 November (different women in one frame).
            assertTrue(people.photoExclusiveConflict(.146f))
            assertTrue(people.photoExclusiveConflict(.250f))
            assertTrue(people.photoExclusiveConflict(.298f))
            // A generated multi-panel grid repeats one character; the lowest measured panel pair
            // was .31, and p620's portrait packs stay at .40 or above.
            assertFalse(people.photoExclusiveConflict(.31f))
            assertFalse(people.photoExclusiveConflict(.40f))
            assertFalse(people.photoExclusiveConflict(.55f))
            // A reflection or printed portrait of the same person stays well above .5.
            assertFalse(people.photoExclusiveConflict(.90f))
            // The victim must also be a clear straggler; a 50/50 mix needs a split, not an exile.
            assertTrue(people.photoExclusiveVictim(.146f, .286f))
            assertTrue(people.photoExclusiveVictim(.298f, .549f))
            assertFalse(people.photoExclusiveVictim(.250f, .674f))
            assertFalse(people.photoExclusiveVictim(.310f, .200f))
        }
    }

    @Test
    fun isolatedSingletonThresholdsMatchTheCalibratedCatalog() = runBlocking {
        withRepository { _, people, _ ->
            // Checkered singleton inside 599: centroid .279, best link .43 -> Review.
            assertTrue(people.isolatedOutlier(.279f, .43f))
            // Legitimate low-cosine profiles measured at .456 and above stay.
            assertFalse(people.isolatedOutlier(.164f, .465f))
            assertFalse(people.isolatedOutlier(.30f, .456f))
            assertFalse(people.isolatedOutlier(.335f, .464f))
            assertFalse(people.isolatedOutlier(.30f, .45f))
        }
    }

    @Test
    fun emptyUnnamedPersonsArePrunedIncludingStaleConstraintShells() = runBlocking {
        withRepository { catalog, people, dao ->
            catalog.seed(8)
            val media = catalog.db.mediaDao().visibleRows((1L..8L).toList()).associateBy { it.id }
            val now = TestCatalog.NOW
            val emptyUnnamed = dao.insertPerson(person(null, now))
            val namedEmpty = dao.insertPerson(person("Keep me", now))
            val withFace = dao.insertPerson(person(null, now))
            val withConstraint = dao.insertPerson(person(null, now))
            dao.upsertFaces(
                listOf(
                    face(1, 1, 0.0, media.getValue(1).revision),
                    face(2, 2, 0.0, media.getValue(2).revision),
                    face(3, 3, 0.0, media.getValue(3).revision),
                    face(10, 7, 45.0, media.getValue(7).revision)
                        .copy(
                            assignment = 2,
                            personId = withFace,
                        ),
                    face(11, 8, 300.0, media.getValue(8).revision),
                )
            )
            dao.insertConstraints(
                listOf(
                    FaceConstraintEntity(
                        faceId = 11,
                        personId = withConstraint,
                        kind = FaceConstraintEntity.CANNOT_LINK,
                        createdAtMillis = now,
                    )
                )
            )
            assertTrue(people.rebuildAutomaticGroups())

            val ids = dao.regroupPersons().map { it.id }.toSet()
            assertFalse("unnamed shell must be pruned", emptyUnnamed in ids)
            assertTrue("named owner data must survive", namedEmpty in ids)
            assertTrue("a person with a face must survive", withFace in ids)
            assertFalse(
                "an empty shell referenced only by a stale constraint is pruned",
                withConstraint in ids,
            )
            assertTrue(
                "its stale constraint is removed with the shell",
                dao.regroupConstraints().none { it.personId == withConstraint },
            )
        }
    }

    @Test
    fun aConfirmedAnchorKeepsItsPersonAndLosesItsAutomaticCluster() = runBlocking {
        withRepository { catalog, people, dao ->
            catalog.seed(6)
            val media = catalog.db.mediaDao().visibleRows((1L..6L).toList()).associateBy { it.id }
            val owner = 42L
            dao.upsertPersons(
                listOf(
                    PersonEntity(
                        owner,
                        "Owner",
                        null,
                        false,
                        0,
                        false,
                        false,
                        0,
                        TestCatalog.NOW,
                        TestCatalog.NOW,
                    )
                )
            )
            dao.upsertFaces(
                (1L..3L).map { id ->
                    face(id, id, 0.0, media.getValue(id).revision)
                        .copy(
                            assignment = 2,
                            personId = owner,
                        )
                }
            )
            assertTrue(people.rebuildAutomaticGroups())

            val anchors = dao.regroupFaces().filter { it.id in 1L..3L }
            assertTrue(anchors.all { it.assignment == 2 })
            assertTrue(anchors.all { it.personId == owner })
            assertTrue(
                "confirmed decisions are not automatic cluster members",
                anchors.all { it.clusterId == null },
            )
            assertEquals(3, dao.person(owner)!!.photoCount)
        }
    }

    @Test
    fun anEmptyUnnamedShellWithOnlyAStaleConstraintCanBePruned() = runBlocking {
        withRepository { catalog, people, dao ->
            catalog.seed(4)
            val media = catalog.db.mediaDao().visibleRows((1L..4L).toList()).associateBy { it.id }
            val now = TestCatalog.NOW
            val shell = dao.insertPerson(person(null, now))
            dao.upsertFaces(listOf(face(1, 1, 0.0, media.getValue(1).revision)))
            dao.insertConstraints(
                listOf(
                    FaceConstraintEntity(
                        0,
                        1,
                        shell,
                        FaceConstraintEntity.CANNOT_LINK,
                        now,
                    )
                )
            )
            assertTrue(people.pruneEmptyPersonNow(shell))
            assertNull(dao.person(shell))
            assertTrue(dao.regroupConstraints().none { it.personId == shell })
            // Named people and anyone with evidence never qualify.
            val named = dao.insertPerson(person("Keep", now))
            assertFalse(people.pruneEmptyPersonNow(named))
            assertNotNull(dao.person(named))
        }
    }

    @Test
    fun notAFaceRemovesThePersonAndItsAutomaticCluster() = runBlocking {
        withRepository { catalog, people, dao ->
            catalog.seed(4)
            val media = catalog.db.mediaDao().visibleRows((1L..4L).toList()).associateBy { it.id }
            val person = dao.insertPerson(person(null, TestCatalog.NOW))
            val cluster =
                dao.insertCluster(
                    FaceClusterEntity(0, person, 4, "1,2,3,4", TestCatalog.NOW)
                )
            dao.upsertFaces(
                (1L..4L).map { id ->
                    face(id, id, 0.0, media.getValue(id).revision)
                        .copy(personId = person, clusterId = cluster, assignment = 1)
                }
            )
            assertEquals(1, dao.clusterCount())

            for (id in 1L..4L) {
                people.correct(PersonCorrection.NotAFace(FaceId(id)))
            }
            people.pruneEmptyAutomaticPeopleNow()

            val rows = dao.regroupFaces().filter { it.id in 1L..4L }
            assertTrue(
                "not-a-face rows must not keep an identity or an automatic cluster",
                rows.all {
                    it.personId == null &&
                        it.clusterId == null &&
                        it.assignment == FaceAssignment.NotAFace.ordinal
                },
            )
            assertNull("the empty unnamed person is pruned", dao.person(person))
            assertEquals("the empty automatic cluster is pruned", 0, dao.clusterCount())
        }
    }

    private suspend fun withRepository(
        block:
            suspend (
                TestCatalog,
                CatalogPeopleRepository,
                app.luma.core.database.dao.PeopleDao,
            ) -> Unit
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                settings.set(SettingKeys.AiFaces, true)
                val people =
                    CatalogPeopleRepository(
                        catalog.db,
                        UnavailableMlGateway(),
                        UndoRegistry(),
                        Clock { TestCatalog.NOW },
                        Dispatchers.IO,
                        settings,
                    )
                block(catalog, people, catalog.db.peopleDao())
            } finally {
                scope.coroutineContext[Job]?.cancelAndJoin()
            }
        }
    }

    private fun person(name: String?, now: Long) =
        PersonEntity(0, name, null, false, 0, false, false, 0, now, now)

    private fun face(id: Long, mediaId: Long, degrees: Double, revision: Long) =
        FaceEntity(
            id = id,
            mediaId = mediaId,
            boxLeft = .1f,
            boxTop = .1f,
            boxRight = .3f,
            boxBottom = .3f,
            quality = .95f,
            sizePx = 120,
            frontal = true,
            sharp = true,
            occluded = false,
            personId = null,
            clusterId = null,
            assignment = 1,
            ambiguous = false,
            sortKey = mediaId,
            embedding =
                byteArrayOf(
                    (cos(Math.toRadians(degrees)) * 127).toInt().toByte(),
                    (sin(Math.toRadians(degrees)) * 127).toInt().toByte(),
                    0,
                ),
            createdAtMillis = TestCatalog.NOW,
            embeddingProducer = PRODUCER,
            embeddingRevision = revision,
        )

    private companion object {
        const val PRODUCER = "test.surface"
    }
}
