package app.luma.core.ml.work

import app.luma.core.ml.api.BulkPhase
import app.luma.core.ml.api.RuntimeState
import app.luma.core.model.WaitReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The window can only claim "done" from the durable count, sustained. These cases are the device
 * regression of 16 November 2026: at 02:03:32 a DAG rebuild published an empty node set, the count
 * read zero, the worker returned success with ~20.5k rows still queued, and background indexing did
 * not resume for the rest of the day.
 */
class IndexWindowTest {
    private fun state(
        phase: BulkPhase = BulkPhase.Idle,
        remaining: Int = 0,
        wait: WaitReason? = null,
        connected: Boolean = true,
        understanding: Boolean = true,
    ) =
        RuntimeState.Disconnected.copy(
            connected = connected,
            bulkPhase = phase,
            bulkRemaining = remaining,
            waitingFor = wait,
            understandingEnabled = understanding,
        )

    @Test
    fun aRebuildingGraphCannotCompleteWhileDurableRowsRemain() {
        val watch = BulkWindowWatch()
        // Exactly the shapes a mid-rebuild snapshot produces: Idle, then Complete, both with rows.
        assertNull(watch.observe(30_000, state(BulkPhase.Idle, remaining = 20_528)))
        assertNull(watch.observe(60_000, state(BulkPhase.Complete, remaining = 20_528)))
        assertNull(watch.observe(90_000, state(BulkPhase.Running, remaining = 20_528)))
    }

    @Test
    fun aSustainedDurableZeroCompletes() {
        val watch = BulkWindowWatch()
        assertNull(watch.observe(20_000, state(BulkPhase.Complete)))
        assertNull(watch.observe(25_000, state(BulkPhase.Complete)))
        val end = watch.observe(30_000, state(BulkPhase.Complete))
        val done = end as WindowEnd.Complete
        assertEquals(0, done.remaining)
        assertEquals(3, done.samples)
        assertEquals(10_000L, done.spanMillis)
        assertEquals(BulkPhase.Complete, done.phase)
    }

    @Test
    fun oneTransientZeroFollowedByWorkNeverCompletes() {
        val watch = BulkWindowWatch()
        assertNull(watch.observe(20_000, state(BulkPhase.Complete)))
        assertNull(watch.observe(25_000, state(BulkPhase.Complete)))
        // The rows reappear: the two zero samples must not be banked.
        assertNull(watch.observe(30_000, state(BulkPhase.Running, remaining = 12_000)))
        assertNull(watch.observe(31_000, state(BulkPhase.Complete)))
        assertNull(watch.observe(36_000, state(BulkPhase.Complete)))
        assertNotNull(watch.observe(41_000, state(BulkPhase.Complete)))
    }

    @Test
    fun deviceUseAndContradictoryRunningZeroInvalidateEarlierSamples() {
        for (interruption in
            listOf(state(BulkPhase.Running), state(wait = WaitReason.DeviceInUse))) {
            val watch = BulkWindowWatch()
            assertNull(watch.observe(20_000, state(BulkPhase.Complete)))
            assertNull(watch.observe(25_000, state(BulkPhase.Complete)))
            assertNull(watch.observe(27_000, interruption))
            assertNull(watch.observe(30_000, state(BulkPhase.Complete)))
            assertNull(watch.observe(35_000, state(BulkPhase.Complete)))
            assertNotNull(watch.observe(40_000, state(BulkPhase.Complete)))
        }
    }

    @Test
    fun samplesCloserThanFiveSecondsDoNotCount() {
        val watch = BulkWindowWatch()
        assertNull(watch.observe(20_000, state(BulkPhase.Complete)))
        for (at in 21_000L..24_000L step 1_000L) {
            assertNull(watch.observe(at, state(BulkPhase.Complete)))
        }
        assertNull(watch.observe(25_000, state(BulkPhase.Complete)))
        assertNull(watch.observe(29_999, state(BulkPhase.Complete)))
        assertNotNull(watch.observe(30_000, state(BulkPhase.Complete)))
    }

    @Test
    fun anIdleZeroNeedsTheColdStartGrace() {
        val watch = BulkWindowWatch()
        // A just-bound runtime publishes Idle before it has claimed anything.
        assertNull(watch.observe(0, state(BulkPhase.Idle)))
        assertNull(watch.observe(19_000, state(BulkPhase.Idle)))
        assertNull(watch.observe(20_000, state(BulkPhase.Idle)))
        assertNull(watch.observe(25_000, state(BulkPhase.Idle)))
        assertNotNull(watch.observe(30_000, state(BulkPhase.Idle)))
    }

    @Test
    fun aPowerGateClosesTheWindowWithItsOwnReason() {
        val watch = BulkWindowWatch()
        val end = watch.observe(60_000, state(BulkPhase.Waiting, 900, WaitReason.Thermal))
        val gate = end as WindowEnd.Gate
        assertEquals(WaitReason.Thermal, gate.reason)
        assertEquals(900, gate.remaining)
    }

    @Test
    fun aDeviceInUseWindowStaysOpenForTheUser() {
        val watch = BulkWindowWatch()
        assertNull(watch.observe(600_000, state(BulkPhase.Waiting, 900, WaitReason.DeviceInUse)))
    }

    @Test
    fun aPausedOrUnconsentedDrainStops() {
        assertEquals(
            WindowEnd.Stopped(StopReason.Paused, 900),
            BulkWindowWatch().observe(1_000, state(BulkPhase.Paused, 900)),
        )
        assertEquals(
            WindowEnd.Stopped(StopReason.ConsentOff, 900),
            BulkWindowWatch().observe(1_000, state(BulkPhase.Waiting, 900, WaitReason.Consent)),
        )
        assertEquals(
            WindowEnd.Stopped(StopReason.ConsentOff, 0),
            BulkWindowWatch().observe(1_000, state(BulkPhase.Complete, understanding = false)),
        )
    }

    @Test
    fun aDeadBinderIsAFailureOnlyAfterItPersists() {
        val watch = BulkWindowWatch()
        assertNull(watch.observe(30_000, state(connected = false)))
        assertNotNull(watch.observe(45_000, state(connected = false)))
    }

    @Test
    fun aThermalPauseDoesNotMultiplyTheRetryDelay() {
        // Attempt 88 in the old linear backoff meant 30 s x 89 = 44.5 min between windows. A gate
        // delay is bounded and does not depend on how many times the phone has been hot.
        val plan =
            planWindow(WindowEnd.Gate(WaitReason.Thermal, 20_528), IndexWindowKind.Charging, 88)
        val follow = plan as WindowPlan.Follow
        assertEquals(GATE_MAX_DELAY_MILLIS, follow.delayMillis)
        assertEquals(89, follow.streak)

        assertEquals(120_000L, gateDelayMillis(0))
        assertEquals(240_000L, gateDelayMillis(1))
        assertEquals(300_000L, gateDelayMillis(2))
        assertEquals(300_000L, gateDelayMillis(500))
        assertTrue(gateDelayMillis(0) in 120_000L..300_000L)
    }

    @Test
    fun aGenuineFailureStillBacksOff() {
        assertEquals(
            WindowPlan.Retry,
            planWindow(WindowEnd.Unreachable(1_200), IndexWindowKind.Charging, gateStreak = 0),
        )
    }

    @Test
    fun aWindowLimitContinuesWithoutADelay() {
        assertEquals(
            WindowPlan.Follow(IndexWindowKind.Charging, 0L, streak = 0),
            planWindow(WindowEnd.Continue(1_200), IndexWindowKind.Charging, gateStreak = 3),
        )
        // A window that only ran out while the user held the phone waits like a gate.
        assertEquals(
            WindowPlan.Follow(IndexWindowKind.Charging, GATE_FIRST_DELAY_MILLIS, streak = 0),
            planWindow(
                WindowEnd.Continue(1_200, GATE_FIRST_DELAY_MILLIS),
                IndexWindowKind.Charging,
                gateStreak = 0,
            ),
        )
    }

    @Test
    fun aCapturePassHandsTheDrainToTheChargingChain() {
        // 16 November 2026, 09:36: a `window=fresh` gate close planned a successor and the enqueue
        // path silently refused it, because Fresh was the one kind with no successor. A capture
        // pass cannot own the drain (it is expedited, unconstrained and REPLACEable), so it must
        // name the chain that does.
        assertEquals(IndexWindowKind.Charging, IndexWindowKind.Fresh.successor)
        assertEquals(
            WindowPlan.Follow(IndexWindowKind.Charging, GATE_FIRST_DELAY_MILLIS, streak = 1),
            planWindow(
                WindowEnd.Gate(WaitReason.Thermal, 65_969),
                IndexWindowKind.Fresh,
                gateStreak = 0,
            ),
        )
        assertEquals(
            WindowPlan.Follow(IndexWindowKind.Charging, 0L, streak = 0),
            planWindow(WindowEnd.Continue(65_969), IndexWindowKind.Fresh, gateStreak = 0),
        )
        // Charging and battery chains stay on their own names: a battery window must not inherit a
        // charging constraint or vice versa.
        assertEquals(IndexWindowKind.Charging, IndexWindowKind.Charging.successor)
        assertEquals(IndexWindowKind.Battery, IndexWindowKind.Battery.successor)
    }

    @Test
    fun workFromABuildWithoutAWindowKeyIsADrainWindowNotACapture() {
        // The row that actually stalled: enqueued at 09:21 by a build whose `schedule()` put no
        // KEY_WINDOW in the input data, kept across the 09:27 install by KEEP, then run by the new
        // code. Mapping null to Fresh made it the one kind that could end the drain for good.
        assertEquals(IndexWindowKind.Charging, IndexWindowKind.of(null))
        assertEquals(IndexWindowKind.Charging, IndexWindowKind.of("not-a-kind"))
        assertEquals(IndexWindowKind.Fresh, IndexWindowKind.of(IndexWindowKind.Fresh.key))
        assertEquals(
            WindowPlan.Follow(IndexWindowKind.Charging, GATE_FIRST_DELAY_MILLIS, streak = 1),
            planWindow(
                WindowEnd.Gate(WaitReason.Thermal, 65_969),
                IndexWindowKind.of(null),
                gateStreak = 0,
            ),
        )
    }

    @Test
    fun completionAndStopsScheduleNothing() {
        assertEquals(
            WindowPlan.Finish,
            planWindow(
                WindowEnd.Complete(0, BulkPhase.Complete, 3, 10_000),
                IndexWindowKind.Charging,
                0,
            ),
        )
        assertEquals(
            WindowPlan.Finish,
            planWindow(WindowEnd.Stopped(StopReason.Paused, 900), IndexWindowKind.Charging, 0),
        )
    }

    @Test
    fun aBatteryWindowDoesNotChaseAChargerGate() {
        // "Only while charging" turned on: the app's own schedule() decides what happens next.
        assertEquals(
            WindowPlan.Finish,
            planWindow(WindowEnd.Gate(WaitReason.Charger, 900), IndexWindowKind.Battery, 0),
        )
    }

    @Test
    fun everyWindowKindOwnsOneUniqueWorkName() {
        // This is what makes a repeated trigger idempotent: schedule() enqueues with KEEP on this
        // name, and a close can only append to the name of the window it came from.
        assertEquals(
            IndexWindowKind.entries.size,
            IndexWindowKind.entries.map { it.uniqueName }.distinct().size,
        )
        assertEquals(IndexWindowKind.Charging, IndexWindowKind.of("charging"))
        assertEquals(IndexWindowKind.Battery, IndexWindowKind.of("battery"))
        // An unkeyed request is the drain's own window (see the test below), never a capture.
        assertEquals(IndexWindowKind.Charging, IndexWindowKind.of(null))
    }

    @Test
    fun theWindowEndLineNamesItsSourceAndConfidence() {
        val complete =
            WindowEnd.Complete(0, BulkPhase.Complete, 3, 10_000)
                .describe(IndexWindowKind.Charging, WindowPlan.Finish, 611_000)
        assertTrue(complete, complete.contains("source=durable-ledger"))
        assertTrue(complete, complete.contains("confidence=measured"))
        assertTrue(complete, complete.contains("samples=3"))
        assertTrue(complete, complete.contains("next=none"))

        val gate =
            WindowEnd.Gate(WaitReason.Thermal, 20_528)
                .describe(
                    IndexWindowKind.Charging,
                    WindowPlan.Follow(IndexWindowKind.Charging, 120_000, 1),
                    295_876,
                )
        assertTrue(gate, gate.contains("decision=gate reason=Thermal"))
        assertTrue(gate, gate.contains("source=durable-ledger"))
        assertTrue(
            gate,
            gate.contains("next=successor target=charging delayMs=120000 streak=1 attempt=0"),
        )
    }
}
