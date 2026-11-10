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
            people.correct(PersonCorrection.NotThisPerson(FaceId(rejected.id), PersonId(person.id.value)))
            people.correct(PersonCorrection.Stranger(FaceId(stranger.id)))
            people.ingest(listOf(analysis(1), analysis(2), analysis(3), analysis(4)))
            assertNull(catalog.db.peopleDao().face(rejected.id)!!.personId)
            assertEquals(FaceAssignment.Stranger.ordinal, catalog.db.peopleDao().face(stranger.id)!!.assignment)
            assertEquals(2, people.observePeople().first().single().photoCount)
            people.setConsent(FaceGroupingConsent.Declined)
            people.ingest(listOf(analysis(5)))
            assertTrue(catalog.db.peopleDao().facesIn(5).isEmpty())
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
            people.ingest(listOf(FaceAnalysis(unclustered.mediaId, unclustered.faces, listOf(null), listOf(false))))
            val cluster = people.observeClusters(person.id).first().single()
            assertEquals(2, cluster.faceCount)
            assertEquals(2, cluster.representatives.size)
            assertNull(catalog.db.peopleDao().facesIn(1).single().clusterId)
            assertEquals(2, people.observePeople().first().single().photoCount)
        }
    }

    private suspend fun fixture(block: suspend (TestCatalog, CatalogPeopleRepository) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            TestCatalog().use { catalog ->
                catalog.seed(10)
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                val people = CatalogPeopleRepository(catalog.db, UnavailableMlGateway(), UndoRegistry(), Clock { TestCatalog.NOW }, Dispatchers.IO, settings)
                people.setConsent(FaceGroupingConsent.Granted)
                block(catalog, people)
            }
        } finally {
            scope.cancel()
        }
    }

    private fun analysis(media: Long, count: Int = 1): FaceAnalysis = FaceAnalysis(
        MediaId(media),
        List(count) { index -> FaceDetection(NormBox(index * 0.25f, 0f, index * 0.25f + 0.2f, 0.2f), 0.9f, 100, true, true, false, null) },
        List(count) { CLUSTER },
        List(count) { false },
    )

    private companion object { const val CLUSTER = 101L }
}
