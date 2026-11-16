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
import androidx.work.testing.WorkManagerTestInitHelper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The ordering hazard named in the brief, isolated: a window commits its successor with `APPEND`
 * **from inside `doWork`**, while it is the leaf of its own chain, and then returns success.
 *
 * This needs a threaded executor rather than [androidx.work.testing.SynchronousExecutor]: a
 * synchronous executor runs `doWork` and WorkManager's serial enqueue queue on the same thread, so
 * awaiting the commit from inside the worker would deadlock (and the test would be measuring the
 * harness, not the product). Production has a fixed thread pool and a separate background pool for
 * `doWork`, which is exactly what this reproduces.
 */
@RunWith(RobolectricTestRunner::class)
class IndexSuccessorInWorkerTest {
    private lateinit var context: Context
    private lateinit var wm: WorkManager
    private lateinit var executor: ExecutorService

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        executor = Executors.newSingleThreadExecutor()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(executor).build(),
        )
        wm = WorkManager.getInstance(context)
    }

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    @Test
    fun aSuccessorCommittedFromInsideTheRunningWorkerSurvivesItsSuccess() {
        val request: OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<CommitOnCloseWorker>()
                .setConstraints(Constraints.Builder().setRequiresCharging(true).build())
                .build()
        wm.enqueueUniqueWork(
                IndexWindowKind.Charging.uniqueName,
                ExistingWorkPolicy.APPEND,
                request,
            )
            .result
            .get(10, TimeUnit.SECONDS)
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(request.id)

        val parent = awaitState(request.id, WorkInfo.State.SUCCEEDED)
        assertEquals(
            "the worker must commit its successor, not retry",
            WorkInfo.State.SUCCEEDED,
            parent,
        )

        val rows = await { infos ->
            infos.count { it.id != request.id && it.state in RUNNABLE } == 1
        }
        assertEquals(2, rows.size)
        val successor = rows.first { it.id != request.id }
        assertTrue(
            "successor state after the parent succeeded: ${successor.state}",
            successor.state in RUNNABLE,
        )
    }

    private fun awaitState(id: java.util.UUID, want: WorkInfo.State): WorkInfo.State? {
        val deadline = System.currentTimeMillis() + 15_000
        var last: WorkInfo.State? = null
        while (System.currentTimeMillis() < deadline) {
            last = wm.getWorkInfoById(id).get(5, TimeUnit.SECONDS)?.state
            if (last == want || last == WorkInfo.State.FAILED) return last
            Thread.sleep(50)
        }
        return last
    }

    private fun await(predicate: (List<WorkInfo>) -> Boolean): List<WorkInfo> {
        val deadline = System.currentTimeMillis() + 15_000
        var rows: List<WorkInfo> = emptyList()
        while (System.currentTimeMillis() < deadline) {
            rows = wm.getWorkInfosForUniqueWork(IndexWindowKind.Charging.uniqueName).get()
            if (predicate(rows)) return rows
            Thread.sleep(50)
        }
        return rows
    }

    private companion object {
        val RUNNABLE =
            setOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)
    }
}

/** A window that commits its own successor from inside `doWork`, then returns success. */
class CommitOnCloseWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val outcome =
            IndexScheduler.close(
                applicationContext,
                WindowPlan.Follow(IndexWindowKind.Charging, 120_000, streak = 1),
            )
        return when (outcome) {
            is CloseOutcome.Followed ->
                if (outcome.successor.committed) Result.success() else Result.retry()
            else -> Result.failure()
        }
    }
}
