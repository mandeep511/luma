package app.luma.core.data.ml

import android.content.Context
import android.os.PowerManager
import app.luma.core.data.TestCatalog
import app.luma.core.database.dao.MediaDao
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.BulkPlan
import app.luma.core.ml.api.Coverage
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.HintLease
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.api.Mask
import app.luma.core.ml.api.Ml
import app.luma.core.ml.api.MlControl
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.ModelResidency
import app.luma.core.ml.api.Partial
import app.luma.core.ml.api.Priority
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.api.SegSession
import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.ml.client.AssetRefResolver
import app.luma.core.model.IndexSpace
import app.luma.core.model.MediaId
import app.luma.core.model.NormPoint
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingsStore
import app.luma.core.preferences.SourceSettingsStore
import java.nio.ByteBuffer
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
class CoreMlGatewayCutoutTest {
    private lateinit var catalog: TestCatalog
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        catalog = TestCatalog()
        scope =
            CoroutineScope(
                SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }
            )
    }

    @After
    fun tearDown() {
        scope.cancel()
        catalog.close()
    }

    private suspend fun onlyPhoto(): Long = catalog.db.mediaDao().visibleIdsPage(0, 10).single()

    private fun gateway(ml: FakeMl): CoreMlGateway {
        val context: Context = RuntimeEnvironment.getApplication()
        val dao: MediaDao = catalog.db.mediaDao()
        val refs: AssetRefResolver = CatalogAssetRefResolver(dao)
        val settings: SettingsStore = SourceSettingsStore(InMemorySettingsSource(emptyMap()), scope)
        return CoreMlGateway(
            ml,
            ml,
            context,
            dao,
            catalog.db.searchDao(),
            refs,
            settings,
            scope,
        )
    }

    @Test
    fun pointPromptPreparesThenAsksForOnePositivePoint() = runBlocking {
        catalog.seed(1)
        val id = onlyPhoto()
        val ml = FakeMl(mask = boxMask(score = 0.82f))
        val result = gateway(ml).segmentSubject(MediaId(id), NormPoint(0.5f, 0.5f))

        assertTrue(result is SubjectCutoutResult.Ok)
        result as SubjectCutoutResult.Ok
        assertEquals(SubjectCutoutSource.Point, result.source)
        assertEquals(0.10f, result.bbox!!.left, 0.02f)
        assertEquals(0.20f, result.bbox.top, 0.02f)
        assertEquals(0.82f, result.score, 0f)
        // No slot reports a calibrated confidence on this build.
        assertTrue(!result.calibrated)
        assertTrue(result.contour.isNotEmpty())

        assertEquals(listOf("prepare", "point"), ml.calls)
        val prompt = ml.lastPointPrompt
        assertEquals(0.5f, prompt!!.first, 0.001f)
        assertEquals(0.5f, prompt.second, 0.001f)
    }

    @Test
    fun automaticPathUsesTheMatteWithoutAPrompt() = runBlocking {
        catalog.seed(1)
        val id = onlyPhoto()
        val ml = FakeMl(mask = boxMask(score = 1f))
        val result = gateway(ml).segmentAll(MediaId(id))

        assertTrue(result is SubjectCutoutResult.Ok)
        assertEquals(SubjectCutoutSource.Automatic, (result as SubjectCutoutResult.Ok).source)
        assertEquals(listOf("matte"), ml.calls)
    }

    @Test
    fun emptyOrFrameFillingMaskIsNoSubject() = runBlocking {
        catalog.seed(1)
        val id = onlyPhoto()

        val empty = FakeMl(mask = Mask(100, 100, alpha(100) { _, _ -> 0 }, 0.9f, false))
        assertSame(
            SubjectCutoutFailure.NoSubject,
            (gateway(empty).segmentSubject(MediaId(id), NormPoint(0.5f, 0.5f))
                    as SubjectCutoutResult.Failure)
                .reason,
        )

        val full = FakeMl(mask = Mask(100, 100, alpha(100) { _, _ -> 255 }, 1f, false))
        assertSame(
            SubjectCutoutFailure.NoSubject,
            (gateway(full).segmentAll(MediaId(id)) as SubjectCutoutResult.Failure).reason,
        )
    }

    @Test
    fun tappingOutsideTheMaskIsNoSubject() = runBlocking {
        catalog.seed(1)
        val id = onlyPhoto()
        val ml = FakeMl(mask = boxMask(score = 0.9f))
        val result = gateway(ml).segmentSubject(MediaId(id), NormPoint(0.95f, 0.95f))
        assertSame(
            SubjectCutoutFailure.NoSubject,
            (result as SubjectCutoutResult.Failure).reason,
        )
    }

    @Test
    fun missingModelAndOutOfScopeAreTyped() = runBlocking {
        catalog.seed(1)
        val id = onlyPhoto()
        val ml = FakeMl(mask = boxMask(score = 0.9f), unavailable = UnavailableReason.ModelAbsent)
        assertSame(
            SubjectCutoutFailure.ModelMissing,
            (gateway(ml).segmentSubject(MediaId(id), NormPoint(0.5f, 0.5f))
                    as SubjectCutoutResult.Failure)
                .reason,
        )
        assertSame(
            SubjectCutoutFailure.OutOfScope,
            (gateway(FakeMl(boxMask(0.9f))).segmentAll(MediaId(999_999))
                    as SubjectCutoutResult.Failure)
                .reason,
        )
    }

    @Test
    fun lostSessionAfterPrepareIsStableFailure() = runBlocking {
        catalog.seed(1)
        val id = onlyPhoto()
        val ml = FakeMl(mask = boxMask(0.9f), pointUnavailable = UnavailableReason.NotIndexed)
        assertSame(
            SubjectCutoutFailure.SessionLost,
            (gateway(ml).segmentSubject(MediaId(id), NormPoint(0.5f, 0.5f))
                    as SubjectCutoutResult.Failure)
                .reason,
        )
    }

    @Test
    fun disconnectedRuntimeIsRejectedBeforeAnyCatalogRead() = runBlocking {
        val ml = FakeMl(mask = boxMask(0.9f)).apply { state.value = RuntimeState.Disconnected }
        val result = gateway(ml).segmentSubject(MediaId(1), NormPoint(0.5f, 0.5f))
        assertSame(
            SubjectCutoutFailure.RuntimeUnavailable,
            (result as SubjectCutoutResult.Failure).reason,
        )
        assertTrue(ml.calls.isEmpty())
    }

    @Test
    fun missingCutoutModelsAreNamedBeforeTheRuntimeIsAsked() = runBlocking {
        // The ormbg incident's honest pre-flight: both cutout slots measured Absent means the pack
        // never arrived, and the gesture says that instead of letting the runtime mislabel it.
        val ml = FakeMl(mask = boxMask(0.9f))
        ml.state.value =
            ml.state.value.copy(
                residency =
                    listOf(
                        ModelResidency("segmenter.encoder", ResidencyLevel.Absent, 0L),
                        ModelResidency("segmenter.lowend", ResidencyLevel.Absent, 0L),
                    )
            )
        assertSame(CutoutAvailability.ModelMissing, gateway(ml).cutoutAvailability())
        assertTrue(ml.calls.isEmpty())
    }

    @Test
    fun onePresentSegmenterIsEnoughToTry() = runBlocking {
        val ml = FakeMl(mask = boxMask(0.9f))
        ml.state.value =
            ml.state.value.copy(
                residency =
                    listOf(
                        ModelResidency("segmenter.encoder", ResidencyLevel.OnDisk, 40_000_000L),
                        ModelResidency("segmenter.lowend", ResidencyLevel.Absent, 0L),
                    )
            )
        assertSame(CutoutAvailability.Ready, gateway(ml).cutoutAvailability())
    }

    @Test
    fun unmeasuredResidencyStaysReadyRatherThanRefusing() = runBlocking {
        // Connected but residency not published yet: unknown is Ready — refusing on a reading we
        // could not take would be a worse lie than trying.
        assertSame(
            CutoutAvailability.Ready,
            gateway(FakeMl(mask = boxMask(0.9f))).cutoutAvailability(),
        )
        val offline = FakeMl(mask = boxMask(0.9f)).apply { state.value = RuntimeState.Disconnected }
        assertSame(CutoutAvailability.Ready, gateway(offline).cutoutAvailability())
    }

    @Test
    fun aStatusZeroPhoneIsReadyEvenAtTheObservedForecast() = runBlocking {
        val power = RuntimeEnvironment.getApplication().getSystemService(PowerManager::class.java)!!
        // The field reading was status 0 with a 0.81–0.89 ten-second forecast. The forecast is
        // not read by the adapter; only the measured status is.
        org.robolectric.Shadows.shadowOf(power)
            .setCurrentThermalStatus(PowerManager.THERMAL_STATUS_NONE)
        assertEquals(
            CutoutAvailability.Ready,
            gateway(FakeMl(mask = boxMask(0.9f))).cutoutAvailability(),
        )
    }

    @Test
    fun aLightStatusIsNotWarm() = runBlocking {
        val power = RuntimeEnvironment.getApplication().getSystemService(PowerManager::class.java)!!
        org.robolectric.Shadows.shadowOf(power)
            .setCurrentThermalStatus(PowerManager.THERMAL_STATUS_LIGHT)
        assertEquals(
            CutoutAvailability.Ready,
            gateway(FakeMl(mask = boxMask(0.9f))).cutoutAvailability(),
        )
    }

    @Test
    fun aSevereStatusIsTooWarm() = runBlocking {
        val power = RuntimeEnvironment.getApplication().getSystemService(PowerManager::class.java)!!
        org.robolectric.Shadows.shadowOf(power)
            .setCurrentThermalStatus(PowerManager.THERMAL_STATUS_SEVERE)
        assertEquals(
            CutoutAvailability.TooWarm,
            gateway(FakeMl(mask = boxMask(0.9f))).cutoutAvailability(),
        )
    }

    private fun boxMask(score: Float): Mask =
        Mask(
            100,
            100,
            alpha(100) { x, y -> if (x in 10..89 && y in 20..89) 255 else 0 },
            score,
            false,
        )

    private fun alpha(side: Int, value: (x: Int, y: Int) -> Int): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(side * side)
        for (y in 0 until side) for (x in 0 until side) buffer.put(value(x, y).toByte())
        buffer.flip()
        return buffer
    }

    private class FakeMl(
        private val mask: Mask,
        private val unavailable: UnavailableReason? = null,
        private val pointUnavailable: UnavailableReason? = null,
    ) : Ml, MlControl {
        val calls = mutableListOf<String>()
        var lastPointPrompt: Pair<Float, Float>? = null
        override val state = MutableStateFlow(RuntimeState.Disconnected.copy(connected = true))

        @Suppress("UNCHECKED_CAST")
        override suspend fun <R> run(
            task: MlTask<R>,
            priority: Priority,
            deadline: Duration?,
            supersede: SupersessionKey?,
        ): MlResult<R> {
            unavailable?.let {
                return MlResult.Unavailable(it) as MlResult<R>
            }
            return when (task) {
                is MlTask.SegmentPrepare -> {
                    calls += "prepare"
                    MlResult.Ok(SegSession(7, AssetId(1), 3, 100, 100)) as MlResult<R>
                }
                is MlTask.SegmentPoint -> {
                    calls += "point"
                    pointUnavailable?.let {
                        return MlResult.Unavailable(it) as MlResult<R>
                    }
                    val p = task.prompts.single() as app.luma.core.ml.api.Prompt.Point
                    lastPointPrompt = p.x to p.y
                    MlResult.Ok(mask) as MlResult<R>
                }
                is MlTask.SubjectMatte -> {
                    calls += "matte"
                    MlResult.Ok(mask) as MlResult<R>
                }
                else -> MlResult.Unavailable(UnavailableReason.NotSupported) as MlResult<R>
            }
        }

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

        override suspend fun enqueueBulk(plan: BulkPlan) = Unit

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
