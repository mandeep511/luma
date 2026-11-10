package app.luma.app.settings

import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.ml.api.BulkPlan
import app.luma.core.ml.api.Coverage
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.HintLease
import app.luma.core.ml.api.Ml
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.Partial
import app.luma.core.ml.api.Priority
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.SpaceCoverage
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Readiness facts must not turn a disconnected runtime's stand-in 100% into a real battery. */
class AppSettingsFactsTest {
    private class TestMl(initial: RuntimeState) : Ml {
        override val state = MutableStateFlow(initial)

        override fun coverage(space: IndexSpace): StateFlow<Coverage> =
            MutableStateFlow(Coverage.empty(space))

        override suspend fun <R> run(
            task: MlTask<R>,
            priority: Priority,
            deadline: Duration?,
            supersede: SupersessionKey?,
        ): MlResult<R> = MlResult.Unavailable(UnavailableReason.Restarting)

        override fun <R> stream(
            task: MlTask<R>,
            priority: Priority,
            supersede: SupersessionKey?,
        ): Flow<Partial<R>> =
            flowOf<Partial<R>>(Partial.Unavailable(UnavailableReason.Restarting))

        override fun hint(hint: Hint, ttl: Duration): HintLease =
            object : HintLease {
                override fun renew(ttl: Duration) = Unit

                override fun close() = Unit
            }

        override suspend fun enqueueBulk(plan: BulkPlan) = Unit
    }

    private class TestIndexing(initial: IndexingStatus) : IndexingStatusSource {
        override val status = MutableStateFlow(initial)
    }

    private val visual =
        IndexingStatus(
            phase = IndexingPhase.Running,
            understood = 990,
            total = 1_000,
            spaces =
                listOf(
                    SpaceCoverage(IndexSpace.Visual, 7, 10),
                    SpaceCoverage(IndexSpace.Faces, 900, 1_000),
                ),
            waitingFor = null,
            percent = 70,
            etaMinutes = null,
        )

    private fun facts(status: IndexingStatus, ml: Ml, verified: Boolean = false) =
        AppSettingsFacts(
            TestIndexing(status),
            MutableStateFlow(verified),
            ml,
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

    @Test
    fun disconnectedRuntimeLeavesBatteryAndChargerUnknown() {
        // RuntimeState.Disconnected deliberately carries batteryPercent = 100; it is not real.
        val ml = TestMl(RuntimeState.Disconnected)
        val f = facts(visual, ml).indexing.value
        assertNull(f.batteryPercent)
        assertNull(f.charging)
        assertFalse(f.firstPassDone)
        // Visual coverage still comes from the durable indexer, not the runtime.
        assertEquals(7, f.done)
        assertEquals(10, f.total)
        assertNull(f.today)
        assertNull(f.minutesLeft)
    }

    @Test
    fun connectedRuntimeSuppliesBatteryChargerAndFirstPass() {
        val ml =
            TestMl(
                RuntimeState.Disconnected.copy(
                    connected = true,
                    batteryPercent = 52,
                    charging = false,
                    firstIndexDone = true,
                )
            )
        val f = facts(visual, ml, verified = true).indexing.value
        assertEquals(52, f.batteryPercent)
        assertEquals(false, f.charging)
        assertTrue(f.firstPassDone)
        assertTrue(f.searchModelOnDisk)
    }

    @Test
    fun modelVerificationFlowsIntoFacts() {
        val ml = TestMl(RuntimeState.Disconnected.copy(connected = true))
        val verified = MutableStateFlow(true)
        val f =
            AppSettingsFacts(
                TestIndexing(visual),
                verified,
                ml,
                CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            )
        assertTrue(f.indexing.value.searchModelOnDisk)

        val missing =
            AppSettingsFacts(
                TestIndexing(visual),
                MutableStateFlow(false),
                ml,
                CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            )
        assertFalse(missing.indexing.value.searchModelOnDisk)
    }
}
