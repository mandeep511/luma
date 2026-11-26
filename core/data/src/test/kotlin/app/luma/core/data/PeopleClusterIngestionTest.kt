package app.luma.core.data

import app.luma.core.data.ml.FaceAnalysis
import app.luma.core.data.ml.FaceDetection
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.model.FaceAssignment
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceId
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleClusterIngestionTest {
    @Test
    fun promotionAssignsEarlierObservationsAndReplayDoesNotDuplicatePeople() = runBlocking {
        fixture { catalog, people ->
            people.ingest(listOf(analysis(1), analysis(2)))
            assertTrue(people.observePeople().first().isEmpty())
            people.ingest(listOf(analysis(3)))
            val person = people.observePeople().first().single()
            assertEquals(3, person.photoCount)
            for (media in 1L..3L) {
                val face = catalog.db.peopleDao().facesIn(media).single()
                assertEquals(person.id.value, face.personId)
                assertEquals(FaceAssignment.Suggested.ordinal, face.assignment)
            }
            people.ingest(listOf(analysis(1), analysis(2), analysis(3)))
            assertEquals(person.id, people.observePeople().first().single().id)
            assertEquals(3, people.observePeople().first().single().photoCount)
            assertEquals(3, catalog.db.peopleDao().facesInCluster(CLUSTER).size)
        }
    }

    @Test
    fun hidingRestoringAndDeletingPhotosRefreshesPeopleWithoutFaceIngestion() = runBlocking {
        fixture { catalog, people ->
            people.ingest(listOf(analysis(1), analysis(2), analysis(3)))
            val person = people.observePeople().first().single()
            val media = catalog.db.mediaDao()
            val cover = requireNotNull(person.coverMediaId).value
            media.setHiddenBit(listOf(cover), 2)
            val hidden = people.observePeople().first().single()
            assertEquals(2, hidden.photoCount)
            assertNotEquals(person.coverMediaId, hidden.coverMediaId)
            media.clearHiddenBit(listOf(cover), 2)
            assertEquals(3, people.observePeople().first().single().photoCount)
            media.deleteByIds(listOf(1L, 2L, 3L))
            assertTrue(people.observePeople().first().isEmpty())
            assertNull(people.observePerson(person.id).first())
        }
    }

    @Test
    fun multipleObservationsInOnePhotoUseCommittedCountForPromotion() = runBlocking {
        fixture { catalog, people ->
            people.ingest(listOf(analysis(1, count = 3)))
            val person = people.observePeople().first().single()
            assertEquals(1, person.photoCount)
            assertTrue(catalog.db.peopleDao().facesIn(1).all { it.personId == person.id.value })
            assertEquals(3, people.observeClusters(person.id).first().single().faceCount)
        }
    }

    @Test
    fun negativeDecisionAndStrangerSurviveReplayAndPromotion() = runBlocking {
        fixture { catalog, people ->
            people.ingest(listOf(analysis(1), analysis(2), analysis(3)))
            val person = people.observePeople().first().single()
            val rejected = catalog.db.peopleDao().facesIn(1).single()
            val stranger = catalog.db.peopleDao().facesIn(2).single()
            people.correct(
                PersonCorrection.NotThisPerson(FaceId(rejected.id), PersonId(person.id.value))
            )
            people.correct(PersonCorrection.Stranger(FaceId(stranger.id)))
            people.ingest(listOf(analysis(1), analysis(2), analysis(3), analysis(4)))
            assertNull(catalog.db.peopleDao().face(rejected.id)!!.personId)
            assertEquals(
                FaceAssignment.Stranger.ordinal,
                catalog.db.peopleDao().face(stranger.id)!!.assignment,
            )
            assertEquals(2, people.observePeople().first().single().photoCount)
            people.setConsent(FaceGroupingConsent.Declined)
            people.ingest(listOf(analysis(5)))
            assertTrue(catalog.db.peopleDao().facesIn(5).isEmpty())
        }
    }

    @Test
    fun detachToReviewLeavesThePersonAndTheCannotLinkSurvivesReplay() = runBlocking {
        fixture { catalog, people ->
            people.ingest(listOf(analysis(1), analysis(2), analysis(3)))
            val person = people.observePeople().first().single()
            val face = catalog.db.peopleDao().facesIn(1).single()
            people.correct(
                PersonCorrection.DetachFace(FaceId(face.id), PersonId(person.id.value))
            )
            val detached = catalog.db.peopleDao().face(face.id)!!
            assertNull(detached.personId)
            assertNull(detached.clusterId)
            assertTrue("detached faces return to Review", detached.ambiguous)
            assertEquals(FaceAssignment.None.ordinal, detached.assignment)
            assertEquals(2, people.observePeople().first().single().photoCount)
            people.ingest(listOf(analysis(1), analysis(2), analysis(3), analysis(4)))
            assertNull(catalog.db.peopleDao().face(face.id)!!.personId)
        }
    }

    @Test
    fun refreshBoundsRepresentativesAndExcludesHiddenObservations() = runBlocking {
        fixture { catalog, people ->
            people.ingest((1L..10L).map { analysis(it) })
            val person = people.observePeople().first().single()
            assertEquals(8, people.observeClusters(person.id).first().single().representatives.size)
            val hiddenFace = catalog.db.peopleDao().facesIn(2).single().id
            catalog.db.mediaDao().setHiddenBit(listOf(2L), 2)
            people.ingest(listOf(analysis(1)))
            val cluster = people.observeClusters(person.id).first().single()
            assertEquals(9, cluster.faceCount)
            assertFalse(FaceId(hiddenFace) in cluster.representatives)
            assertEquals(8, cluster.representatives.size)
        }
    }

    @Test
    fun removedProposalRefreshesThePreviousCluster() = runBlocking {
        fixture { catalog, people ->
            people.ingest(listOf(analysis(1), analysis(2), analysis(3)))
            val person = people.observePeople().first().single()
            val unclustered = analysis(1)
            people.ingest(
                listOf(
                    FaceAnalysis(
                        unclustered.mediaId,
                        unclustered.faces,
                        listOf(null),
                        listOf(false),
                    )
                )
            )
            val cluster = people.observeClusters(person.id).first().single()
            assertEquals(2, cluster.faceCount)
            assertEquals(2, cluster.representatives.size)
            assertNull(catalog.db.peopleDao().facesIn(1).single().clusterId)
            assertEquals(2, people.observePeople().first().single().photoCount)
        }
    }

    @Test
    fun uncertainCandidateStaysInReviewUntilConfirmed() = runBlocking {
        fixture { catalog, people ->
            people.ingest(listOf(analysis(1), analysis(2), analysis(3)))
            val person = people.observePeople().first().single()
            val fourth = analysis(4)
            people.ingest(
                listOf(FaceAnalysis(fourth.mediaId, fourth.faces, fourth.clusterKeys, listOf(true)))
            )
            assertEquals(3, people.observePeople().first().single().photoCount)
            assertNull(catalog.db.peopleDao().facesIn(4).single().personId)
            val review = people.observeReviewQueue(person.id).first().single()
            assertEquals(person.id, review.suggestedPersonId)
            people.correct(PersonCorrection.Confirm(review.face.id, person.id))
            assertEquals(4, people.observePeople().first().single().photoCount)
        }
    }

    @Test
    fun editRemovesOldMembershipAndRejectsLateResultUntilFreshAnalysisArrives() = runBlocking {
        fixture { catalog, people ->
            val media = catalog.db.mediaDao()
            val before = requireNotNull(media.byId(1))
            people.ingest(listOf(analysis(1), analysis(2), analysis(3)))
            val person = people.observePeople().first().single()
            media.update(listOf(before.copy(revision = before.revision + 1)))
            assertEquals(2, people.observePeople().first().single().photoCount)
            assertTrue(catalog.db.peopleDao().facesIn(1).isEmpty())
            val detection = analysis(1)
            fun page(revision: Long) =
                FaceAnalysis(
                    detection.mediaId,
                    detection.faces,
                    detection.clusterKeys,
                    detection.ambiguous,
                    revision,
                )
            people.ingest(listOf(page(before.revision)))
            assertTrue(catalog.db.peopleDao().facesIn(1).isEmpty())
            people.ingest(listOf(page(before.revision + 1)))
            assertEquals(person.id, people.observePeople().first().single().id)
            assertEquals(3, people.observePeople().first().single().photoCount)
        }
    }

    @Test
    fun cleanRegroupSplitsLegacyContaminationAndRunsOnce() = runBlocking {
        fixture { catalog, people ->
            val batch = (1L..6L).map { vectorAnalysis(it, if (it <= 3) 0 else 1) }
            people.ingest(batch)
            catalog.db
                .searchDao()
                .putKv(app.luma.core.database.model.KvEntity("people.regroup.clean.v2", "complete"))
            assertEquals(1, catalog.db.peopleDao().peopleWithPhotos().size)
            assertTrue(people.rebuildAutomaticGroups())
            val rebuilt = people.observePeople().first()
            assertEquals(2, rebuilt.size)
            assertTrue(rebuilt.all { it.photoCount == 3 })
            assertFalse(people.rebuildAutomaticGroups())
            assertEquals(rebuilt.map { it.id }, people.observePeople().first().map { it.id })
            assertEquals(6, (1L..6L).sumOf { catalog.db.peopleDao().facesIn(it).size })
        }
    }

    @Test
    fun regroupDetachesHiddenLegacyMembershipBeforeRestoration() = runBlocking {
        fixture { catalog, people ->
            val batch = (1L..4L).map { vectorAnalysis(it, 0) }
            people.ingest(batch)
            catalog.db.mediaDao().setHiddenBit(listOf(4), 2)
            assertTrue(people.rebuildAutomaticGroups())
            catalog.db.mediaDao().clearHiddenBit(listOf(4), 2)
            val restored = catalog.db.peopleDao().facesIn(4).single()
            assertNull(restored.personId)
            assertNull(restored.clusterId)
            assertEquals(3, people.observePeople().first().single().photoCount)
        }
    }

    @Test
    fun ingestionDoesNotReuseAnIdenticalVectorsClusterFromAnotherProducer() = runBlocking {
        fixture { catalog, people ->
            fun observation(id: Long, producer: String): FaceAnalysis {
                val source = vectorAnalysis(id, 0)
                return FaceAnalysis(
                    source.mediaId,
                    source.faces,
                    listOf(null),
                    listOf(false),
                    producer = producer,
                )
            }
            people.ingest((1L..3L).map { observation(it, "model-a") })
            people.ingest((4L..6L).map { observation(it, "model-b") })
            val first = catalog.db.peopleDao().facesIn(1).single()
            val second = catalog.db.peopleDao().facesIn(4).single()
            assertNotEquals(first.clusterId, second.clusterId)
            assertNotEquals(first.personId, second.personId)
            assertEquals("model-a", first.embeddingProducer)
            assertEquals("model-b", second.embeddingProducer)
        }
    }

    @Test
    fun identicalVersionedReplayPreservesRebuiltRowsAndSummaries() = runBlocking {
        fixture { catalog, people ->
            suspend fun versioned(id: Long): FaceAnalysis {
                val source = vectorAnalysis(id, 0)
                return FaceAnalysis(
                    source.mediaId,
                    source.faces,
                    source.clusterKeys,
                    source.ambiguous,
                    catalog.db.mediaDao().byId(id)!!.revision,
                    source.producer,
                )
            }
            val batch = (1L..3L).map { versioned(it) }
            people.ingest(batch)
            assertTrue(people.rebuildAutomaticGroups())
            val dao = catalog.db.peopleDao()
            val before = dao.regroupFaces()
            val peopleBefore = dao.regroupPersons()
            val clustersBefore = dao.clustersOfIds(before.mapNotNull { it.clusterId }.distinct())
            people.ingest(batch)
            assertTrue(
                app.luma.core.data.people.PeopleRegrouper.sameSnapshot(before, dao.regroupFaces())
            )
            assertEquals(peopleBefore, dao.regroupPersons())
            assertEquals(
                clustersBefore,
                dao.clustersOfIds(before.mapNotNull { it.clusterId }.distinct()),
            )
            assertFalse(people.rebuildAutomaticGroups())
        }
    }

    @Test
    fun changedVersionedEvidenceTriggersRebuildWithoutCountGrowth() = runBlocking {
        fixture { catalog, people ->
            suspend fun versioned(id: Long, axis: Int): FaceAnalysis {
                val source = vectorAnalysis(id, axis)
                return FaceAnalysis(
                    source.mediaId,
                    source.faces,
                    source.clusterKeys,
                    source.ambiguous,
                    catalog.db.mediaDao().byId(id)!!.revision,
                    source.producer,
                )
            }
            people.ingest((1L..6L).map { versioned(it, if (it <= 3) 0 else 1) })
            assertTrue(people.rebuildAutomaticGroups())
            people.ingest(listOf(versioned(3, 1)))
            assertTrue(people.rebuildAutomaticGroups())
            val rows = catalog.db.peopleDao().regroupFaces().associateBy { it.mediaId }
            assertNotNull(rows.getValue(3).personId)
            assertEquals(rows.getValue(4).personId, rows.getValue(3).personId)
            assertFalse(people.rebuildAutomaticGroups())
        }
    }

    @Test
    fun rebuildingWeakLegacyDetectionsWithdrawsTheirNamedPeopleEntry() = runBlocking {
        fixture { catalog, people ->
            suspend fun native(id: Long, axis: Int, cluster: Long): FaceAnalysis {
                val source = vectorAnalysis(id, axis)
                return FaceAnalysis(
                    source.mediaId,
                    source.faces.map { d ->
                        FaceDetection(
                            d.box,
                            .95f,
                            d.sizePx,
                            d.frontal,
                            d.sharp,
                            d.occluded,
                            d.embedding,
                        )
                    },
                    listOf(cluster),
                    listOf(false),
                    catalog.db.mediaDao().byId(id)!!.revision,
                    "faces.yunet-arcface_r50@test",
                )
            }
            people.ingest((1L..3L).map { native(it, 0, CLUSTER) })
            val dao = catalog.db.peopleDao()
            val contaminated = dao.peopleWithPhotos().single()
            people.rename(PersonId(contaminated.id), "synthetic contaminated")
            // Reproduce the old app's accepted weak detections without relying on new admission.
            dao.upsertFaces((1L..3L).map { dao.facesIn(it).single().copy(quality = .7f) })
            people.ingest((4L..6L).map { native(it, 1, CLUSTER + 1) })
            val before = dao.regroupFaces().associateBy { it.id }
            assertTrue(people.rebuildAutomaticGroups())
            assertEquals(0, dao.person(contaminated.id)!!.photoCount)
            assertNull(dao.person(contaminated.id)!!.coverFaceId)
            assertTrue(dao.peopleWithPhotos().none { it.id == contaminated.id })
            assertTrue(
                (1L..3L).all {
                    dao.facesIn(it).single().let { f -> f.ambiguous && f.personId == null }
                }
            )
            assertEquals(
                (1L..3L).map { dao.facesIn(it).single().id }.toSet(),
                people.observeReviewQueue(null).first().map { it.face.id.value }.toSet(),
            )
            val after = dao.regroupFaces()
            assertEquals(before.keys, after.map { it.id }.toSet())
            assertTrue(
                after.all { it.embedding!!.contentEquals(before.getValue(it.id).embedding!!) }
            )
        }
    }

    private suspend fun fixture(block: suspend (TestCatalog, CatalogPeopleRepository) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            TestCatalog().use { catalog ->
                catalog.seed(10)
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                val people =
                    CatalogPeopleRepository(
                        catalog.db,
                        UnavailableMlGateway(),
                        UndoRegistry(),
                        Clock { TestCatalog.NOW },
                        Dispatchers.IO,
                        settings,
                    )
                people.setConsent(FaceGroupingConsent.Granted)
                block(catalog, people)
            }
        } finally {
            scope.cancel()
        }
    }

    private fun vectorAnalysis(media: Long, axis: Int): FaceAnalysis =
        FaceAnalysis(
            MediaId(media),
            listOf(
                FaceDetection(
                    NormBox(0f, 0f, 0.2f, 0.2f),
                    0.9f,
                    100,
                    true,
                    true,
                    false,
                    ByteArray(512).also { it[axis] = 100 },
                )
            ),
            listOf(CLUSTER),
            listOf(false),
            producer = "test-producer",
        )

    private fun analysis(media: Long, count: Int = 1): FaceAnalysis =
        FaceAnalysis(
            MediaId(media),
            List(count) { index ->
                FaceDetection(
                    NormBox(index * 0.25f, 0f, index * 0.25f + 0.2f, 0.2f),
                    0.9f,
                    100,
                    true,
                    true,
                    false,
                    null,
                )
            },
            List(count) { CLUSTER },
            List(count) { false },
        )

    private companion object {
        const val CLUSTER = 101L
    }
}
