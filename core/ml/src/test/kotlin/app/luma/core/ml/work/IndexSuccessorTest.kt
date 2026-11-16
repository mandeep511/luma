package app.luma.core.ml.work

import android.content.Context
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.luma.core.ml.api.BulkPhase
import app.luma.core.model.WaitReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The invariant this file exists for: **a gate or continue outcome leaves exactly one runnable
 * successor WorkSpec row**. The previous pass tested [planWindow] — the decision — and was green
 * while the drain stopped for eight minutes and then for good, because `follow()` returned before
 * touching WorkManager for `Fresh` and nobody asserted a row. These tests assert rows.
 *
 * The 16 November 2026, 09:36 close: `window=fresh`, `decision=gate`, `next=successor
 * delayMs=120000`, and `WorkSpec` held one SUCCEEDED row named `luma-index-charging`.
 */
@RunWith(RobolectricTestRunner::class)
class IndexSuccessorTest {
    private lateinit var context: Context
    private lateinit var wm: WorkManager

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        val configuration =
            Configuration.Builder()
                .setExecutor(SynchronousExecutor())
                .setMinimumLoggingLevel(android.util.Log.DEBUG)
                .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, configuration)
        wm = WorkManager.getInstance(context)
    }

    private fun states(name: String): List<WorkInfo> = wm.getWorkInfosForUniqueWork(name).get()

    private fun runnable(name: String): List<WorkInfo> =
        states(name).filter { it.state in RUNNABLE }

    private fun closed(end: WindowEnd, window: IndexWindowKind = IndexWindowKind.Charging) =
        IndexScheduler.close(context, planWindow(end, window, gateStreak = 0))

    @Test
    fun aGateCloseLeavesOneRunnableSuccessor() {
        val outcome = closed(WindowEnd.Gate(WaitReason.Thermal, 65_969))
        val followed = outcome as CloseOutcome.Followed

        assertTrue("successor was not committed: $outcome", followed.successor.committed)
        val rows = states(IndexWindowKind.Charging.uniqueName)
        assertEquals("a gate close must leave exactly one row", 1, rows.size)
        assertEquals(WorkInfo.State.ENQUEUED, rows.single().state)
        assertEquals(followed.successor.id, rows.single().id)
        assertEquals(GATE_FIRST_DELAY_MILLIS, followed.plan.delayMillis)
        assertEquals(1, followed.plan.streak)
    }

    @Test
    fun aContinueCloseLeavesOneRunnableSuccessor() {
        val followed = closed(WindowEnd.Continue(65_969)) as CloseOutcome.Followed

        assertTrue(followed.successor.committed)
        val rows = states(IndexWindowKind.Charging.uniqueName)
        assertEquals(1, rows.size)
        assertEquals(WorkInfo.State.ENQUEUED, rows.single().state)
        assertEquals(0L, followed.plan.delayMillis)
    }

    @Test
    fun aCapturePassGateHandsTheDrainToTheChargingChain() {
        // The exact shape of the stall: window=fresh, thermal gate, work left.
        val followed =
            closed(WindowEnd.Gate(WaitReason.Thermal, 65_969), IndexWindowKind.Fresh)
                as CloseOutcome.Followed

        assertTrue(followed.successor.committed)
        assertEquals(IndexWindowKind.Charging, followed.successor.window)
        assertEquals(
            "the successor belongs to the charging chain",
            1,
            runnable(IndexWindowKind.Charging.uniqueName).size,
        )
        assertTrue(
            "the capture chain must not carry the drain",
            runnable(IndexWindowKind.Fresh.uniqueName).isEmpty(),
        )
    }

    @Test
    fun workFromABuildWithoutAWindowKeyContinuesTheDrain() {
        // The row that actually ran at 09:27: enqueued by the pre-fix build, no KEY_WINDOW, kept
        // across the install by KEEP. Its close must not be the end of the chain.
        val kind = IndexWindowKind.of(null)
        assertEquals(IndexWindowKind.Charging, kind)
        val followed =
            IndexScheduler.close(
                context,
                planWindow(WindowEnd.Gate(WaitReason.Thermal, 65_969), kind, gateStreak = 0),
            ) as CloseOutcome.Followed

        assertTrue(followed.successor.committed)
        assertEquals(1, runnable(IndexWindowKind.Charging.uniqueName).size)
    }

    @Test
    fun completionAndStopsScheduleNothing() {
        assertEquals(
            CloseOutcome.Finish,
            closed(WindowEnd.Complete(0, BulkPhase.Complete, 3, 10_000)),
        )
        assertEquals(CloseOutcome.Finish, closed(WindowEnd.Stopped(StopReason.Paused, 900)))
        IndexWindowKind.entries.forEach { kind ->
            assertTrue(
                "no chain may be armed after completion: ${kind.uniqueName}",
                states(kind.uniqueName).isEmpty(),
            )
        }
    }

    @Test
    fun aDeadBinderRetriesTheCurrentWorkInsteadOfAppending() {
        assertEquals(CloseOutcome.Retry, closed(WindowEnd.Unreachable(1_200)))
        IndexWindowKind.entries.forEach { kind ->
            assertTrue(states(kind.uniqueName).isEmpty())
        }
    }

    @Test
    fun aSuccessorAppendedToAFinishedChainIsEnqueued() {
        // The production shape: the charging chain already SUCCEEDED and schedule() has not run
        // since. APPEND must start a new row rather than silently attaching to a dead chain.
        val first = heldRequest<FinishWorker>()
        wm.enqueueUniqueWork(
                IndexWindowKind.Charging.uniqueName,
                ExistingWorkPolicy.APPEND,
                first,
            )
            .result
            .get()
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(first.id)
        assertEquals(
            WorkInfo.State.SUCCEEDED,
            wm.getWorkInfoById(first.id).get()!!.state,
        )

        val followed = closed(WindowEnd.Gate(WaitReason.Thermal, 10)) as CloseOutcome.Followed

        assertTrue(followed.successor.committed)
        assertEquals(2, states(IndexWindowKind.Charging.uniqueName).size)
        assertEquals(1, runnable(IndexWindowKind.Charging.uniqueName).size)
    }

    @Test
    fun aCancelledChainIsReportedAsNotCommitted() {
        // A cancelled leaf makes APPEND produce a CANCELLED successor, which would strand the
        // drain while looking successful. The close must say so, and the worker turns that into
        // Result.retry() so *this* work stays ENQUEUED.
        val first = heldRequest<FinishWorker>()
        wm.enqueueUniqueWork(
                IndexWindowKind.Charging.uniqueName,
                ExistingWorkPolicy.APPEND,
                first,
            )
            .result
            .get()
        wm.cancelUniqueWork(IndexWindowKind.Charging.uniqueName).result.get()

        val followed = closed(WindowEnd.Gate(WaitReason.Thermal, 10)) as CloseOutcome.Followed

        assertFalse(followed.successor.committed)
        assertTrue(runnable(IndexWindowKind.Charging.uniqueName).isEmpty())
    }

    @Test
    fun theSuccessorLineNamesTheRowItCreated() {
        val followed = closed(WindowEnd.Gate(WaitReason.Thermal, 10)) as CloseOutcome.Followed
        // The close line and this id are what reconcile logcat with
        // `no_backup/androidx.work.workdb`.
        assertEquals(
            followed.successor.id,
            states(IndexWindowKind.Charging.uniqueName).single().id,
        )
    }

    /** A request whose constraint is unmet, so the TestScheduler runs it only on demand. */
    private inline fun <reified W : Worker> heldRequest(): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<W>()
            .setConstraints(Constraints.Builder().setRequiresCharging(true).build())
            .build()

    private companion object {
        val RUNNABLE =
            setOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)
    }
}

/** A window that closes by succeeding without touching `:ml`. */
class FinishWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = Result.success()
}
