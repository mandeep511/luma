package app.luma.core.data.search

import app.luma.core.data.CatalogVersion
import app.luma.core.data.LibraryStatus
import app.luma.core.data.LibrarySync
import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.MediaEntity
import app.luma.core.ml.api.Coverage
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.HintLease
import app.luma.core.ml.api.Ml
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.ModelPresence
import app.luma.core.ml.api.Partial
import app.luma.core.ml.api.Priority
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.IndexSpace
import app.luma.core.model.SearchCoverage
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SourceSettingsStore
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The owner's 18 November report: after "Delete face data" the coverage popup still said "3,612 of
 * N photos checked for faces". The Faces coverage number must follow the faces table (live
 * evidence, emptied by the purge), never the ML ledger, whose `done` rows record that a scan was
 * scheduled and never decrement. The sequence here is the owner's: data present, count shown, data
 * deleted through the real repository, count updated.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FaceCoverageTruthTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var catalog: TestCatalog
    private lateinit var people: CatalogPeopleRepository
    private lateinit var coverage: Flow<SearchCoverage>
    private val ledger = LedgerMl()

    @Before
    fun setUp() {
        catalog = TestCatalog()
    }

    @After
    fun tearDown() {
        catalog.close()
        scope.cancel()
    }

    @Test
    fun deletedFaceDataDropsTheCoverageCountToTheLiveFacesTable() = runBlocking {
        catalog.seed(20)
        seedFaces(12) // Includes one video. Only eleven photos contribute.
        buildRepos()
        people.setConsent(FaceGroupingConsent.Granted)
        // The ledger says 3,612 photos are done and will keep saying so forever; the count on the
        // card must read the 11 photos with committed face rows instead.
        ledger.set(
            IndexSpace.Faces,
            Coverage(
                space = IndexSpace.Faces,
                done = 3_612,
                total = 20,
                failed = 0,
                model = ModelPresence.OnDisk,
                supported = true,
            ),
        )

        val before = awaitCoverage {
            val faces = it.space(IndexSpace.Faces)
            faces.indexed == 11 && faces.consented
        }
        assertEquals(3_612, ledger.coverage(IndexSpace.Faces).value.done)
        assertEquals(11, before.facesIndexed)
        assertTrue(before.space(IndexSpace.Faces).consented)

        // The owner's exact action: People -> Delete face data.
        people.setConsent(FaceGroupingConsent.Declined, purge = true)

        val after = awaitCoverage { it.space(IndexSpace.Faces).indexed == 0 }
        assertEquals(0, after.facesIndexed)
        assertFalse(after.space(IndexSpace.Faces).consented)
        // The ledger never decremented; the count fell because the evidence did, not a fake dip.
        assertEquals(3_612, ledger.coverage(IndexSpace.Faces).value.done)
    }

    @Test
    fun coverageCountsDistinctPhotosNotFaceBoxes() = runBlocking {
        catalog.seed(20)
        // Three faces in one photo, one each in two others: 3 photos, 5 boxes.
        catalog.db
            .peopleDao()
            .insertFaces(
                (1..3).map { face(mediaId = 1) } + listOf(face(mediaId = 2), face(mediaId = 3))
            )
        buildRepos()
        people.setConsent(FaceGroupingConsent.Granted)

        val c = awaitCoverage { it.total == 18 }
        assertEquals(3, c.facesIndexed)
    }

    @Test
    fun facesOfInvisiblePhotosAreNotCoverage() = runBlocking {
        catalog.seed(20)
        // A trashed photo leaves every other coverage count; its faces must not claim it.
        catalog.db.mediaDao().setHiddenBit(listOf(1L), MediaEntity.HIDDEN_TRASHED)
        catalog.db.peopleDao().insertFaces(listOf(face(mediaId = 1), face(mediaId = 2)))
        buildRepos()
        people.setConsent(FaceGroupingConsent.Granted)

        val c = awaitCoverage { it.total == 17 }
        assertEquals(1, c.facesIndexed)
    }

    private suspend fun buildRepos() {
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
        val clock = Clock { TestCatalog.NOW }
        val index = FlatVectorIndex(catalog.db, clock, scope, Dispatchers.IO, Dispatchers.Default)
        val engine = SearchEngine(catalog.db, index, UnavailableMlGateway(), scope, Dispatchers.IO)
        val repository =
            CatalogSearchRepository(
                catalog.db,
                engine,
                index,
                UnavailableMlGateway(),
                ledger,
                settings,
                FixedSync(),
                clock,
                SearchDoctor.None,
                scope,
                Dispatchers.IO,
            )
        coverage = repository.observeCoverage()
    }

    /**
     * Awaits a real emission of the throttled stream; the throttle is ~1 s, so allow generous room.
     */
    private suspend fun awaitCoverage(predicate: (SearchCoverage) -> Boolean): SearchCoverage =
        withTimeout(15_000) { coverage.first(predicate) }

    /** Face rows for photos 1..[count], as the detector would commit them. */
    private suspend fun seedFaces(count: Int) {
        catalog.db.peopleDao().insertFaces((1L..count.toLong()).map { face(mediaId = it) })
    }

    private fun face(mediaId: Long) =
        FaceEntity(
            mediaId = mediaId,
            boxLeft = 0.1f,
            boxTop = 0.1f,
            boxRight = 0.4f,
            boxBottom = 0.4f,
            quality = 0.9f,
            sizePx = 320,
            frontal = true,
            sharp = true,
            occluded = false,
            personId = null,
            clusterId = null,
            assignment = 0,
            ambiguous = false,
            sortKey = TestCatalog.NOW,
            embedding = null,
            createdAtMillis = TestCatalog.NOW,
        )

    /**
     * A runtime whose ledger claims never change: what the real ledger looks like after a purge.
     */
    private class LedgerMl : Ml {
        private val spaces = mutableMapOf<IndexSpace, MutableStateFlow<Coverage>>()

        fun set(space: IndexSpace, value: Coverage) {
            spaces.getOrPut(space) { MutableStateFlow(Coverage.empty(space)) }.value = value
        }

        override val state = MutableStateFlow(RuntimeState.Disconnected.copy(connected = true))

        override suspend fun <R> run(
            task: MlTask<R>,
            priority: Priority,
            deadline: Duration?,
            supersede: SupersessionKey?,
        ): MlResult<R> = MlResult.Unavailable(UnavailableReason.ModelAbsent)

        override fun <R> stream(
            task: MlTask<R>,
            priority: Priority,
            supersede: SupersessionKey?,
        ): Flow<Partial<R>> = emptyFlow()

        override fun hint(hint: Hint, ttl: Duration): HintLease =
            object : HintLease {
                override fun renew(ttl: Duration) = Unit

                override fun close() = Unit
            }

        override suspend fun enqueueBulk(plan: app.luma.core.ml.api.BulkPlan) = Unit

        override fun coverage(space: IndexSpace): StateFlow<Coverage> =
            spaces.getOrPut(space) { MutableStateFlow(Coverage.empty(space)) }
    }

    /** The search repository reads only `version`; the rest is inert. */
    private class FixedSync : LibrarySync {
        override val status = MutableStateFlow(LibraryStatus.Unknown)
        override val version = MutableStateFlow(CatalogVersion.Initial)
        override val requestedPermissions = emptyArray<String>()

        override fun start() = Unit

        override fun requestSync() = Unit

        override fun refreshAccess() = Unit

        override suspend fun seedSynthetic(count: Int) = Unit

        override suspend fun clearSynthetic() = Unit
    }
}
