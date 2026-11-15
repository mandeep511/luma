package app.luma.core.data.ml

import android.content.Context
import app.luma.core.data.TestCatalog
import app.luma.core.database.dao.MediaDao
import app.luma.core.database.model.KvEntity
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.BulkOrigin
import app.luma.core.ml.api.BulkPlan
import app.luma.core.ml.api.Coverage
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.HintLease
import app.luma.core.ml.api.ImageVectorPage
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.api.Ml
import app.luma.core.ml.api.MlControl
import app.luma.core.ml.api.MlError
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.ModelResidency
import app.luma.core.ml.api.Partial
import app.luma.core.ml.api.Priority
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.ml.client.AssetRefResolver
import app.luma.core.model.IndexSpace
import app.luma.core.model.MediaId
import app.luma.core.model.SearchUnavailable
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.core.preferences.SourceSettingsStore
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoreMlGatewayUnderstandingTest {
    private lateinit var catalog: TestCatalog
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        catalog = TestCatalog()
        scope =
            CoroutineScope(
                SupervisorJob() +
                    Dispatchers.Default +
                    // CoreMlGateway seeds library work on startup; the test host has no
                    // WorkManager, and that background path is not what these tests assert.
                    CoroutineExceptionHandler { _, _ -> }
            )
    }

    @After
    fun tearDown() {
        scope.cancel()
        catalog.close()
    }

    @Test
    fun consentOffReturnsConsentOffAndQueuesNothing() = runBlocking {
        catalog.seed(1)
        val id = onlyPhotoId()
        val ml = FakeMl()
        val gateway = gateway(ml, understanding = false, packPresent = true)

        assertSame(UnderstandImageResult.ConsentOff, gateway.understandImage(id))
        delay(200)
        assertTrue(ml.plans.isEmpty())
    }

    @Test
    fun facesOffDoesNotBlockWholeImageUnderstanding() = runBlocking {
        catalog.seed(1)
        val id = onlyPhotoId()
        val ml = FakeMl()
        val gateway =
            gateway(ml, understanding = true, faces = false, packPresent = true)

        assertSame(UnderstandImageResult.Accepted, gateway.understandImage(id))
        val plan = ml.plans.first { it.origin == BulkOrigin.Viewport }
        assertEquals(setOf(IndexSpace.Visual), plan.spaces)
        assertEquals(1, plan.items.size)
        assertEquals(id.value, plan.items.single().asset.id.value)
    }

    @Test
    fun unverifiedPackIsModelMissingAndDoesNotQueueAViewportItem() = runBlocking {
        catalog.seed(1)
        val id = onlyPhotoId()
        val ml = FakeMl()
        val gateway = gateway(ml, understanding = true, packPresent = false)

        assertSame(UnderstandImageResult.ModelMissing, gateway.understandImage(id))
        assertTrue(ml.plans.none { it.origin == BulkOrigin.Viewport })
    }

    @Test
    fun disconnectedRuntimeIsUnavailableAndDoesNotQueue() = runBlocking {
        catalog.seed(1)
        val id = onlyPhotoId()
        val ml = FakeMl().apply { state.value = RuntimeState.Disconnected }
        val gateway = gateway(ml, understanding = true, packPresent = true)

        assertSame(UnderstandImageResult.RuntimeUnavailable, gateway.understandImage(id))
        assertTrue(ml.plans.none { it.origin == BulkOrigin.Viewport })
    }

    @Test
    fun missingOrHiddenPhotoIsOutOfScope() = runBlocking {
        catalog.seed(1)
        val id = onlyPhotoId()
        val ml = FakeMl()
        val gateway = gateway(ml, understanding = true, packPresent = true)

        assertSame(UnderstandImageResult.OutOfScope, gateway.understandImage(MediaId(999_999)))
        catalog.db.mediaDao().setHiddenBit(listOf(id.value), 1)
        assertSame(UnderstandImageResult.OutOfScope, gateway.understandImage(id))
        assertTrue(ml.plans.none { it.origin == BulkOrigin.Viewport })
    }

    @Test
    fun libraryPlanSeedsTextOnlyWhileReadingTextIsAllowed() = runBlocking {
        catalog.seed(1)
        val onMl = FakeMl()
        val on = gateway(onMl, understanding = true, packPresent = true, readText = true)
        // The gateway's startup policy can enqueue once on its own; drop that before the explicit
        // call so the assertion is about this plan.
        delay(200)
        onMl.plans.clear()
        on.enqueueLibraryIndex()

        assertTrue(
            "OCR roots are seeded only when the plan names IndexSpace.Text",
            onMl.plans.any { IndexSpace.Text in it.spaces },
        )

        val offMl = FakeMl()
        val off = gateway(offMl, understanding = true, packPresent = true, readText = false)
        delay(200)
        offMl.plans.clear()
        off.enqueueLibraryIndex()

        assertTrue(offMl.plans.isNotEmpty())
        assertTrue(offMl.plans.none { IndexSpace.Text in it.spaces })
    }

    @Test
    fun observedIdentityMustMatchTheCurrentRevision() = runBlocking {
        catalog.seed(1)
        val id = onlyPhotoId()
        val row = catalog.db.mediaDao().byId(id.value)!!
        val ml = FakeMl()
        val gateway = gateway(ml, understanding = true, packPresent = true)
        val dao = catalog.db.searchDao()

        assertFalse(gateway.observeImageIndexed(id).first())
        dao.putKv(
            KvEntity(
                MlResultsBridge.identityKey(id.value),
                "${ImageVectorPage.MODEL}:${row.revision}",
            )
        )
        assertTrue(
            withTimeout(2_000) { gateway.observeImageIndexed(id).first { it } }
        )

        dao.putKv(
            KvEntity(
                MlResultsBridge.identityKey(id.value),
                "${ImageVectorPage.MODEL}:${row.revision + 1}",
            )
        )
        assertFalse(withTimeout(2_000) { gateway.observeImageIndexed(id).first() })
    }

    @Test
    fun searchLikelyWarmHoldsOneLeaseAndReadsEncoderResidency() = runBlocking {
        val ml = FakeMl()
        val gateway = gateway(ml, understanding = true, packPresent = true)
        delay(200)

        gateway.warmTextEncoder()
        assertEquals(listOf(Hint.SearchLikely), ml.hints)
        // A second focus event renews the same lease instead of starting another climb.
        gateway.warmTextEncoder()
        assertEquals(1, ml.hints.size)
        assertEquals(1, ml.renewals.get())

        // No published residency yet: unknown is "still preparing", never an error.
        assertEquals(TextEncoderState.Preparing, gateway.textEncoderState())

        ml.state.value =
            ml.state.value.copy(
                residency =
                    listOf(
                        ModelResidency(
                            app.luma.core.ml.models.SlotIds.Semantic.value,
                            ResidencyLevel.OnDisk,
                            0,
                        )
                    )
            )
        assertEquals(TextEncoderState.Preparing, gateway.textEncoderState())

        ml.state.value =
            ml.state.value.copy(
                residency =
                    listOf(
                        ModelResidency(
                            app.luma.core.ml.models.SlotIds.Semantic.value,
                            ResidencyLevel.AccelResident,
                            0,
                        )
                    )
            )
        // Engine open, warm-up not paid yet: the query can encode, so this is Ready, not Preparing.
        assertEquals(TextEncoderState.Ready, gateway.textEncoderState())

        ml.state.value =
            ml.state.value.copy(
                residency =
                    listOf(
                        ModelResidency(
                            app.luma.core.ml.models.SlotIds.Semantic.value,
                            ResidencyLevel.Hot,
                            0,
                        )
                    )
            )
        assertEquals(TextEncoderState.Ready, gateway.textEncoderState())

        ml.state.value =
            ml.state.value.copy(
                residency =
                    listOf(
                        ModelResidency(
                            app.luma.core.ml.models.SlotIds.Semantic.value,
                            ResidencyLevel.Absent,
                            0,
                        )
                    )
            )
        assertEquals(TextEncoderState.Missing, gateway.textEncoderState())

        // A runtime that is restarting is not "preparing": the encode reports the busy/restart
        // reason instead, which is what RuntimeBusy means.
        ml.state.value = RuntimeState.Disconnected
        assertEquals(TextEncoderState.Missing, gateway.textEncoderState())
    }

    @Test
    fun aRuntimeFailureIsHonestAndNotContention() = runBlocking {
        val ml = FakeMl()
        ml.result =
            MlResult.Failed(
                MlError(MlError.Code.Internal, "IllegalStateException: pack not verified")
            )
        val gateway = gateway(ml, understanding = true, packPresent = true)
        delay(200)

        val outcome = gateway.embedText("black tshirt", supersede = null)

        // A failed encode is an error, never "busy": contention has its own reason.
        assertEquals(SearchUnavailable.RuntimeError, (outcome as Embedding.Unavailable).reason)
    }

    @Test
    fun throttledIsItsOwnReason() = runBlocking {
        val ml = FakeMl()
        ml.result = MlResult.Unavailable(UnavailableReason.Throttled)
        val gateway = gateway(ml, understanding = true, packPresent = true)
        delay(200)

        val outcome = gateway.embedText("black tshirt", supersede = null)

        assertEquals(SearchUnavailable.Throttled, (outcome as Embedding.Unavailable).reason)
    }

    @Test
    fun consentOffNeverWarmsAndReportsTheEncoderMissing() = runBlocking {
        val ml = FakeMl()
        val gateway = gateway(ml, understanding = false, packPresent = true)
        delay(200)

        gateway.warmTextEncoder()
        gateway.hintSearchLikely()
        assertTrue("consent off must not touch the runtime", ml.hints.isEmpty())
        assertEquals(TextEncoderState.Missing, gateway.textEncoderState())
    }

    @Test
    fun embeddingFailuresAreNeverReportedAsContention() = runBlocking {
        val ml = FakeMl()
        val gateway = gateway(ml, understanding = true, packPresent = true)
        delay(200)
        ml.result = MlResult.Failed(MlError(MlError.Code.Internal, "executor failure"))
        assertEquals(
            SearchUnavailable.RuntimeError,
            (gateway.embedText("query", null) as Embedding.Unavailable).reason,
        )
        ml.result = MlResult.Unavailable(UnavailableReason.Restarting)
        assertEquals(
            SearchUnavailable.Restarting,
            (gateway.embedText("query", null) as Embedding.Unavailable).reason,
        )
        ml.result = MlResult.Unavailable(UnavailableReason.Throttled)
        assertEquals(
            SearchUnavailable.Throttled,
            (gateway.embedText("query", null) as Embedding.Unavailable).reason,
        )
        ml.result = MlResult.Unavailable(UnavailableReason.ModelAbsent)
        assertEquals(
            SearchUnavailable.ModelMissing,
            (gateway.embedText("query", null) as Embedding.Unavailable).reason,
        )
    }

    @Test
    fun disabledEmbeddingReportsConsentRatherThanMissingPack() = runBlocking {
        val gateway = gateway(FakeMl(), understanding = false, packPresent = true)
        delay(200)
        assertEquals(
            SearchUnavailable.IndexNotStarted,
            (gateway.embedText("query", null) as Embedding.Unavailable).reason,
        )
    }

    private suspend fun onlyPhotoId(): MediaId =
        MediaId(catalog.db.mediaDao().visibleIdsPage(0, 10).single())

    private fun gateway(
        ml: FakeMl,
        understanding: Boolean,
        faces: Boolean = false,
        packPresent: Boolean,
        readText: Boolean = true,
    ): CoreMlGateway {
        val context: Context = RuntimeEnvironment.getApplication()
        val dao = catalog.db.mediaDao()
        val search = catalog.db.searchDao()
        val refs: AssetRefResolver = CatalogAssetRefResolver(dao)
        val store: SettingsStore = store(understanding, faces, readText)
        return TestGateway(
            ml,
            ml,
            context,
            dao,
            search,
            refs,
            store,
            scope,
            packPresent,
        )
    }

    private fun store(
        understanding: Boolean,
        faces: Boolean,
        readText: Boolean = true,
    ): SettingsStore {
        val source =
            InMemorySettingsSource(
                mapOf(
                    SettingKeys.AiUnderstandEnabled.id to understanding.toString(),
                    SettingKeys.AiFaces.id to faces.toString(),
                    SettingKeys.AiReadText.id to readText.toString(),
                )
            )
        return SourceSettingsStore(source, scope)
    }

    private class TestGateway(
        ml: Ml,
        control: MlControl,
        context: Context,
        dao: MediaDao,
        search: app.luma.core.database.dao.SearchDao,
        refs: AssetRefResolver,
        settings: SettingsStore,
        scope: CoroutineScope,
        private val packPresent: Boolean,
    ) : CoreMlGateway(ml, control, context, dao, search, refs, settings, scope) {
        protected override suspend fun verifiedSearchPack(): Boolean = packPresent
    }

    private class FakeMl : Ml, MlControl {
        var result: MlResult<Nothing> = MlResult.Unavailable(UnavailableReason.ModelAbsent)
        val plans = CopyOnWriteArrayList<BulkPlan>()
        val hints = CopyOnWriteArrayList<Hint>()
        val renewals = java.util.concurrent.atomic.AtomicInteger()
        override val state = MutableStateFlow(RuntimeState.Disconnected.copy(connected = true))

        override suspend fun <R> run(
            task: MlTask<R>,
            priority: Priority,
            deadline: Duration?,
            supersede: SupersessionKey?,
        ): MlResult<R> = result

        override fun <R> stream(
            task: MlTask<R>,
            priority: Priority,
            supersede: SupersessionKey?,
        ): Flow<Partial<R>> = emptyFlow()

        override fun hint(hint: Hint, ttl: Duration): HintLease {
            hints += hint
            return object : HintLease {
                override fun renew(ttl: Duration) {
                    renewals.incrementAndGet()
                }

                override fun close() = Unit
            }
        }

        override suspend fun enqueueBulk(plan: BulkPlan) {
            plans += plan
        }

        override fun coverage(space: IndexSpace): StateFlow<Coverage> =
            MutableStateFlow(Coverage.empty(space))

        override fun signal(signal: UiSignal) = Unit

        override suspend fun forget(assets: List<AssetId>) = Unit

        override suspend fun setHidden(assets: List<AssetId>, hidden: Boolean) = Unit

        override suspend fun setBulkPaused(paused: Boolean) = Unit

        override suspend fun setIndexPolicy(policy: IndexPolicy) = Unit

        override suspend fun openBulkWindow(context: BulkContext): Long = 0L

        override suspend fun closeBulkWindow(token: Long) = Unit
    }
}
