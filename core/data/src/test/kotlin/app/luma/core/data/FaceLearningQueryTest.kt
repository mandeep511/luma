package app.luma.core.data

import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.database.model.FaceEntity
import app.luma.core.model.FaceAssignment
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceLearning
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The two-stage status's data source. The People screen reports "faces found" and "faces learned"
 * from this one aggregate, so the boundaries matter: a "Not a face" decision is not a face, and a
 * manual tag is learned because the user supplied the identity the pipeline could not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FaceLearningQueryTest {
    private lateinit var scope: CoroutineScope
    private lateinit var catalog: TestCatalog
    private lateinit var people: CatalogPeopleRepository

    @Before
    fun setUp() {
        runBlocking {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            catalog = TestCatalog()
            catalog.seed(10)
            val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
            settings.awaitLoaded()
            people =
                CatalogPeopleRepository(
                    catalog.db,
                    UnavailableMlGateway(),
                    UndoRegistry(),
                    Clock { TestCatalog.NOW },
                    Dispatchers.IO,
                    settings,
                )
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
        catalog.close()
    }

    @Test
    fun anEmptyCatalogIsZeroDetectedAndZeroLearned() = runBlocking {
        people.setConsent(FaceGroupingConsent.Granted)
        assertEquals(FaceLearning(detected = 0, learned = 0), people.observeFaceLearning().first())
    }

    @Test
    fun detectedCountsEveryRealFaceAndLearnedCountsVectorsAndManualTags() = runBlocking {
        people.setConsent(FaceGroupingConsent.Granted)
        face(media = 1, assignment = FaceAssignment.Suggested, embedding = byteArrayOf(1, 2))
        face(media = 1, assignment = FaceAssignment.Confirmed, embedding = byteArrayOf(3, 4))
        face(media = 2, assignment = FaceAssignment.ManualTag, embedding = null)
        face(media = 2, assignment = FaceAssignment.None, embedding = null)
        // User said it is not a face: it stays out of both counts, even with a vector.
        face(media = 3, assignment = FaceAssignment.NotAFace, embedding = byteArrayOf(5, 6))

        assertEquals(
            FaceLearning(detected = 4, learned = 3),
            people.observeFaceLearning().first(),
        )
    }

    @Test
    fun aNewlyEmbeddedFaceMovesTheLearnedCountWithoutChangingDetected() = runBlocking {
        people.setConsent(FaceGroupingConsent.Granted)
        face(media = 1, assignment = FaceAssignment.Suggested, embedding = null)
        assertEquals(FaceLearning(detected = 1, learned = 0), people.observeFaceLearning().first())

        face(media = 2, assignment = FaceAssignment.Suggested, embedding = byteArrayOf(7))

        assertEquals(FaceLearning(detected = 2, learned = 1), people.observeFaceLearning().first())
    }

    @Test
    fun consentGateReportsNothingRatherThanAStaleCount() = runBlocking {
        people.setConsent(FaceGroupingConsent.NotAsked)
        face(media = 1, assignment = FaceAssignment.Suggested, embedding = byteArrayOf(1))

        assertEquals(FaceLearning(detected = 0, learned = 0), people.observeFaceLearning().first())
    }

    private suspend fun face(media: Long, assignment: FaceAssignment, embedding: ByteArray?) {
        catalog.db
            .peopleDao()
            .insertFace(
                FaceEntity(
                    mediaId = media,
                    boxLeft = 0.1f,
                    boxTop = 0.1f,
                    boxRight = 0.4f,
                    boxBottom = 0.4f,
                    quality = if (assignment == FaceAssignment.ManualTag) null else 0.9f,
                    sizePx = 120,
                    frontal = true,
                    sharp = true,
                    occluded = false,
                    personId = null,
                    clusterId = null,
                    assignment = assignment.ordinal,
                    ambiguous = false,
                    sortKey = TestCatalog.NOW,
                    embedding = embedding,
                    createdAtMillis = TestCatalog.NOW,
                )
            )
    }
}
