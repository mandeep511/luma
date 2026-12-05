package app.luma.core.ml.work

import android.content.Context
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The watchdog's contract, asserted against real WorkManager rows: it arms exactly one window when
 * durable work is left and nothing is scheduled, and it is silent otherwise. This is the guard that
 * makes the drain's own successor path non-critical — the difference between "we fixed the bug
 * again" and "the corpus cannot silently stop any more".
 */
@RunWith(RobolectricTestRunner::class)
class IndexWatchdogTest {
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
        IndexResultAccess.visible = false
    }

    private fun states(name: String): List<WorkInfo> = wm.getWorkInfosForUniqueWork(name).get()

    private fun runnable(): List<WorkInfo> =
        IndexWindowKind.entries.flatMap { states(it.uniqueName) }.filter { it.state in RUNNABLE }

    private fun run(
        pending: Int? = 22_696,
        consent: Boolean = true,
        paused: Boolean = false,
        appVisible: Boolean = false,
        onlyWhileCharging: Boolean = true,
    ): WatchdogDecision =
        runWatchdog(
            context,
            pending = pending,
            consent = consent,
            paused = paused,
            appVisible = appVisible,
            firstIndexDone = true,
            onlyWhileCharging = onlyWhileCharging,
        )

    @Test
    fun pendingWorkWithNothingScheduledArmsOneWindow() {
        assertEquals(WatchdogDecision.Enqueue, run())
        val rows = states(IndexWindowKind.Charging.uniqueName)
        assertEquals(1, rows.size)
        assertEquals(WorkInfo.State.ENQUEUED, rows.single().state)
    }

    @Test
    fun aSecondTriggerDoesNotAddASecondWindow() {
        assertEquals(WatchdogDecision.Enqueue, run())
        assertEquals(WatchdogDecision.Idle("window-scheduled"), run())
        assertEquals(1, runnable().size)
    }

    @Test
    fun aWindowAlreadyEnqueuedOrRunningSilencesIt() {
        // schedule() armed the drain; the watchdog must not add anything.
        IndexScheduler.schedule(
            context,
            firstIndexDone = true,
            policy = app.luma.core.ml.api.IndexPolicy(onlyWhileCharging = true),
        )
        assertEquals(WatchdogDecision.Idle("window-scheduled"), run())
        assertEquals(1, runnable().size)
    }

    @Test
    fun theGatesThatRefuseKeepItSilent() {
        assertEquals(WatchdogDecision.Idle("app-visible"), run(appVisible = true))
        assertEquals(WatchdogDecision.Idle("consent-off"), run(consent = false))
        assertEquals(WatchdogDecision.Idle("paused"), run(paused = true))
        assertEquals(WatchdogDecision.Idle("runtime-unreachable"), run(pending = null))
        assertEquals(WatchdogDecision.Idle("no-pending"), run(pending = 0))
        assertTrue("no window may be armed by a refused gate", runnable().isEmpty())
    }

    @Test
    fun itArmsTheBatteryChainOnlyWhenThePolicyAllowsIt() {
        run(onlyWhileCharging = false)
        // One row per chain, never two: the constraints (charging; battery-not-low + idle) decide
        // which of them actually runs, exactly as schedule() does. Arming both is what keeps a
        // battery-only configuration draining without inventing a window at close time.
        assertEquals(1, states(IndexWindowKind.Charging.uniqueName).size)
        assertEquals(1, states(IndexWindowKind.Battery.uniqueName).size)
        assertEquals(2, runnable().size)
    }

    @Test
    fun parkedChargingWorkDoesNotHideALostBatteryChain() {
        IndexScheduler.schedule(
            context,
            firstIndexDone = true,
            policy = app.luma.core.ml.api.IndexPolicy(onlyWhileCharging = false),
        )
        wm.cancelUniqueWork(IndexWindowKind.Battery.uniqueName).result.get()

        assertEquals(WatchdogDecision.Enqueue, run(onlyWhileCharging = false))
        assertEquals(2, runnable().size)
        assertEquals(WatchdogDecision.Idle("window-scheduled"), run(onlyWhileCharging = false))
    }

    @Test
    fun batteryPermittedWatchdogCanRecoverWithoutACharger() {
        IndexScheduler.schedule(
            context,
            firstIndexDone = true,
            policy = app.luma.core.ml.api.IndexPolicy(onlyWhileCharging = false),
        )
        val watchdog = states(IndexWatchdog.NAME).single()
        assertTrue(!watchdog.constraints.requiresCharging())
        assertTrue(watchdog.constraints.requiresBatteryNotLow())
    }

    @Test
    fun keepGoingAwayOffCancelsHiddenWorkAndReturningCanRearmIt() {
        val policy = app.luma.core.ml.api.IndexPolicy(backgroundEnabled = false)
        IndexScheduler.schedule(context, true, policy)
        assertTrue(runnable().isEmpty())
        IndexResultAccess.visible = true
        IndexScheduler.schedule(context, true, policy)
        assertEquals(2, runnable().size)
        IndexResultAccess.visible = false
        IndexScheduler.schedule(context, true, policy)
        assertTrue(runnable().isEmpty())
    }

    @Test
    fun aFirstIndexIsChargingOnlyRegardlessOfTheSetting() {
        runWatchdog(
            context,
            pending = 10,
            consent = true,
            paused = false,
            appVisible = false,
            firstIndexDone = false,
            onlyWhileCharging = false,
        )
        assertEquals(1, states(IndexWindowKind.Charging.uniqueName).size)
        assertTrue(
            "the first full index waits for a charger, whatever the setting says",
            states(IndexWindowKind.Battery.uniqueName).isEmpty(),
        )
    }

    @Test
    fun theLineNamesTheDecisionAndTheReason() {
        val view =
            WatchdogView(
                pending = 22_696,
                consent = true,
                paused = false,
                appVisible = false,
                scheduled = 0,
            )
        assertEquals(
            "index watchdog decision=enqueue reason=pending pending=22696 scheduled=0",
            watchdogLine(view, WatchdogDecision.Enqueue),
        )
        assertEquals(
            "index watchdog decision=idle reason=window-scheduled pending=22696 scheduled=1",
            watchdogLine(view.copy(scheduled = 1), WatchdogDecision.Idle("window-scheduled")),
        )
    }

    @Test
    fun consentOffCancelsTheWatchdogAndEveryChain() {
        run()
        assertTrue(runnable().isNotEmpty())

        IndexScheduler.stop(context)

        assertTrue(runnable().isEmpty())
        assertEquals(
            "the periodic worker must not survive consent off",
            0,
            states(IndexWatchdog.NAME).count { it.state in RUNNABLE },
        )
    }

    private companion object {
        val RUNNABLE =
            setOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)
    }
}
