package app.luma.core.ml.scheduler

import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.GovernorMode
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.api.InteractiveWork
import app.luma.core.ml.api.UiSignal
import app.luma.core.model.WaitReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GovernorTest {
    @Test
    fun keepGoingAwayOffPausesOnlyHiddenBulkAndFinishNowOverridesIt() {
        charging()
        g.openWindow(BulkContext.Worker)
        g.setPolicy(IndexPolicy(backgroundEnabled = false))
        assertFalse(g.backgroundPaused)
        assertTrue(g.admits(JobClass.C3, Lane.CpuLittle, MS, 0, now))
        g.onUi(UiSignal.AppVisible(false))
        assertTrue(g.backgroundPaused)
        assertFalse(g.admits(JobClass.C3, Lane.Gpu, MS, 0, now))
        assertFalse(g.admits(JobClass.C4, Lane.CpuLittle, MS, 0, now))
        assertFalse(g.admitsLoad(Lane.Gpu, JobClass.C3))
        assertTrue(g.admits(JobClass.C0, Lane.CpuBig, MS, 0, now))
        g.openWindow(BulkContext.FinishNow)
        assertFalse(g.backgroundPaused)
        assertTrue(g.admits(JobClass.C3, Lane.Gpu, MS, 0, now))
        g.setPolicy(IndexPolicy(backgroundEnabled = false, understandingEnabled = false))
        assertFalse(g.admits(JobClass.C3, Lane.Gpu, MS, 0, now))
    }

    @Test
    fun moderateForecastPacesBulkAndSevereStillStopsIt() {
        charging()
        g.onUi(UiSignal.AppVisible(false))
        g.openWindow(BulkContext.Worker)
        g.onSystem(SystemSignal.Thermal(0.9f, severe = false))
        assertNull(g.bulkWaitReason(now))
        assertTrue(g.admits(JobClass.C3, Lane.CpuBig, 100 * MS, 0, now))
        g.onQuantumStart(Lane.CpuBig, JobClass.C3, StreamId("faces"), now)
        g.onQuantumEnd(Lane.CpuBig, JobClass.C3, StreamId("faces"), now, now + 100 * MS)
        now += 100 * MS
        assertFalse(g.admits(JobClass.C3, Lane.CpuBig, 100 * MS, 0, now))
        assertFalse(g.admitsLoad(Lane.CpuBig, JobClass.C3))
        assertTrue(g.nextWakeAt(now) > now)
        now += 600 * MS
        assertTrue(g.admits(JobClass.C3, Lane.CpuBig, 100 * MS, 0, now))
        g.onSystem(SystemSignal.Thermal(0.9f, severe = true))
        assertEquals(WaitReason.Thermal, g.bulkWaitReason(now))
        assertFalse(g.admits(JobClass.C3, Lane.CpuBig, MS, 0, now))
        assertFalse(g.admitsLoad(Lane.CpuBig, JobClass.C3))
    }

    @Test
    fun interactiveSearchGetsAGpuQuantumWhileItsOwnLoadingAnimationRuns() {
        charging()
        g.onUi(UiSignal.TouchDown(now))
        g.onUi(UiSignal.TouchUp(now))
        now += 100 * MS
        assertEquals(GovernorMode.Animating, g.mode(now))
        assertFalse(
            "ordinary C0 GPU still uses the frame gap while Animating",
            g.admits(JobClass.C0, Lane.Gpu, 200 * MS, 200 * MS, now),
        )
        InteractiveWork.enter()
        try {
            assertTrue(
                "an active search must not be starved by its own loading animation",
                g.admits(JobClass.C0, Lane.Gpu, 200 * MS, 200 * MS, now),
            )
        } finally {
            InteractiveWork.exit()
        }
    }

    @Test
    fun interactiveWorkPausesBulkEvenWhileTheAppIsVisible() {
        charging()
        g.openWindow(BulkContext.Worker)
        assertNull(g.bulkWaitReason(now))
        assertEquals(
            WaitReason.DeviceInUse,
            g.bulkWaitReason(now, interactiveWaiting = true),
        )
    }

    @Test
    fun backgroundLoadsDoNotWarmModelsDuringAClosedOrHotWindow() {
        charging()
        g.onUi(UiSignal.AppVisible(false))
        assertFalse(g.admitsLoad(Lane.CpuBig, JobClass.C3))
        g.openWindow(BulkContext.Worker)
        g.onSystem(SystemSignal.Thermal(1.1f, severe = false))
        assertFalse(g.admitsLoad(Lane.CpuBig, JobClass.C3))
        assertTrue(g.admitsLoad(Lane.CpuBig, JobClass.C0))
        g.onSystem(SystemSignal.Thermal(0.7f, severe = false))
        assertTrue(g.admitsLoad(Lane.CpuBig, JobClass.C3))
    }

    @Test
    fun consentBlocksBulkEvenWhenChargingWithFinishNowWindow() {
        charging()
        g.openWindow(BulkContext.FinishNow)
        g.setPolicy(IndexPolicy(understandingEnabled = false))
        assertEquals(WaitReason.Consent, g.bulkWaitReason())
        assertFalse(g.admits(JobClass.C3, Lane.CpuLittle, MS, 0, now))
        assertTrue(g.admits(JobClass.C0, Lane.CpuLittle, MS, 0, now))
    }

    private var now = 10 * SEC
    private val g = Governor(MonoClock { now })

    private fun charging() =
        g.onSystem(SystemSignal.Power(true, 80, powerSave = false, deviceIdle = false))

    @Test
    fun touchIsFeedForwardAndStillNeedsHysteresis() {
        assertEquals(GovernorMode.Still, g.mode(now))
        g.onUi(UiSignal.TouchDown(now))
        assertEquals(GovernorMode.Gesture, g.mode(now))
        g.onUi(UiSignal.TouchUp(now))
        now += 100 * MS
        assertEquals(GovernorMode.Animating, g.mode(now))
        now += 60 * MS
        assertEquals(GovernorMode.Still, g.mode(now))
        g.onUi(UiSignal.FrameActivity(now))
        now += 200 * MS
        assertEquals(GovernorMode.Animating, g.mode(now))
        now += 60 * MS
        assertEquals(GovernorMode.Still, g.mode(now))
    }

    @Test
    fun quantumCapsByMode() {
        charging()
        g.onSystem(SystemSignal.FirstIndexDone(true))
        assertTrue(g.admits(JobClass.C3, Lane.CpuLittle, 25 * MS, 0, now))
        assertFalse(
            "over the 30 ms Still cap",
            g.admits(JobClass.C3, Lane.CpuLittle, 31 * MS, 0, now),
        )
        assertFalse(
            "bulk never on GPU while visible",
            g.admits(JobClass.C3, Lane.Gpu, 1 * MS, 0, now),
        )
        g.onUi(UiSignal.TouchDown(now))
        assertFalse(g.admits(JobClass.C1, Lane.CpuLittle, 1 * MS, 0, now))
        assertTrue("C0 always on CPU", g.admits(JobClass.C0, Lane.CpuBig, 500 * MS, 0, now))
    }

    @Test
    fun backgroundBulkNeedsAnExecutionWindow() {
        charging()
        g.onUi(UiSignal.AppVisible(false))
        assertFalse(g.admits(JobClass.C3, Lane.Gpu, 100 * MS, 0, now))
        g.openWindow(BulkContext.Worker)
        assertTrue(
            "background bulk may exceed the interactive cap",
            g.admits(JobClass.C3, Lane.Gpu, 200 * MS, 0, now),
        )
        assertTrue(
            "background bulk has its own generous cap",
            g.admits(JobClass.C3, Lane.Gpu, 300 * MS, 0, now),
        )
        assertFalse(
            "still bounded by the bulk cap",
            g.admits(JobClass.C3, Lane.Gpu, 20_000 * MS, 0, now),
        )
        g.closeWindow(BulkContext.Worker)
        assertFalse(g.admits(JobClass.C3, Lane.Gpu, 100 * MS, 0, now))
    }

    @Test
    fun dutyCycleFormula() {
        g.onSystem(SystemSignal.Thermal(0.4f, severe = false))
        g.onSystem(SystemSignal.Power(false, 80, powerSave = false, deviceIdle = false))
        assertEquals(0.5f, g.dutyCycle(), 1e-4f)
        charging()
        g.onSystem(SystemSignal.Thermal(0.675f, severe = false))
        assertEquals(0.5f, g.dutyCycle(), 1e-3f)
        g.onSystem(SystemSignal.Power(true, 80, powerSave = true, deviceIdle = false))
        assertEquals(0f, g.dutyCycle(), 0f)
    }

    @Test
    fun hotPhoneRunsOnlyInteractive() {
        charging()
        g.onSystem(SystemSignal.Thermal(0.9f, severe = false))
        assertFalse(g.admits(JobClass.C1, Lane.CpuLittle, 1 * MS, 0, now))
        assertFalse(g.admits(JobClass.C3, Lane.CpuLittle, 1 * MS, 0, now))
        assertTrue(g.admits(JobClass.C0, Lane.CpuLittle, 1 * MS, 0, now))
    }

    @Test
    fun overrunHalvesTheBatchAndThreeSuspectsBanTheLane() {
        val s = StreamId("embed.image")
        assertEquals(16, g.batchLimit(s))
        g.onQuantumStart(Lane.CpuLittle, JobClass.C3, s, now)
        g.onQuantumEnd(Lane.CpuLittle, JobClass.C3, s, now, now + 20 * MS)
        g.onUi(UiSignal.FrameOverrun(now + 5 * MS, now + 21 * MS))
        assertEquals(8, g.batchLimit(s))
        assertTrue(
            "cap shrinks 25%",
            g.laneCapNanos(Lane.CpuLittle, GovernorMode.Still, now) < 30 * MS,
        )
        repeat(2) { i ->
            val t = now + (i + 1) * SEC
            g.onQuantumStart(Lane.CpuLittle, JobClass.C3, s, t)
            g.onQuantumEnd(Lane.CpuLittle, JobClass.C3, s, t, t + 20 * MS)
            now = t + 25 * MS
            g.onUi(UiSignal.FrameOverrun(t + 5 * MS, t + 21 * MS))
        }
        assertTrue(g.isLaneBanned(Lane.CpuLittle))
        // Released after a Still -> Gesture -> Still cycle.
        g.onUi(UiSignal.TouchDown(now))
        g.mode(now)
        g.onUi(UiSignal.TouchUp(now))
        now += SEC
        g.mode(now)
        assertFalse(g.isLaneBanned(Lane.CpuLittle))
    }

    @Test
    fun backgroundReleasesBansWithoutAGesture() {
        val s = StreamId("embed.image")
        charging()
        g.setPolicy(IndexPolicy(understandingEnabled = true))
        repeat(3) { i ->
            val t = now + i * SEC
            g.onQuantumStart(Lane.CpuLittle, JobClass.C3, s, t)
            g.onQuantumEnd(Lane.CpuLittle, JobClass.C3, s, t, t + 20 * MS)
            now = t + 25 * MS
            g.onUi(UiSignal.FrameOverrun(t + 5 * MS, t + 21 * MS))
        }
        assertTrue(g.isLaneBanned(Lane.CpuLittle))
        assertTrue("batch collapsed", g.batchLimit(s) < 16)
        // The user leaves Gallery: no frames, so no Gesture -> Still cycle will ever occur.
        g.onUi(UiSignal.AppVisible(false))
        g.openWindow(BulkContext.Worker)
        now += SEC
        assertEquals(GovernorMode.Background, g.mode(now))
        assertFalse("background must not stay banned", g.isLaneBanned(Lane.CpuLittle))
        assertEquals("batch restored for the window", 16, g.batchLimit(s))
        assertTrue(g.admits(JobClass.C3, Lane.CpuLittle, 25 * MS, 0, now))
    }

    @Test
    fun aLaneBanExpiresWithoutAGesture() {
        val s = StreamId("embed.image")
        repeat(3) { i ->
            val t = now + i * SEC
            g.onQuantumStart(Lane.CpuBig, JobClass.C3, s, t)
            g.onQuantumEnd(Lane.CpuBig, JobClass.C3, s, t, t + 20 * MS)
            now = t + 25 * MS
            g.onUi(UiSignal.FrameOverrun(t + 5 * MS, t + 21 * MS))
        }
        assertTrue(g.isLaneBanned(Lane.CpuBig))
        // The user stops touching the screen, so the Still -> Gesture -> Still release never runs.
        // A frame penalty must still end on its own instead of blocking every load for the session.
        now += 11 * SEC
        assertFalse(g.isLaneBanned(Lane.CpuBig))
        assertEquals(
            null,
            g.loadRefusal(Lane.CpuBig, JobClass.C3, hinted = false)?.takeIf {
                it.startsWith("laneBanned")
            },
        )
    }

    @Test
    fun additiveIncreaseAfterCleanQuanta() {
        val s = StreamId("detect.obj")
        g.onQuantumStart(Lane.CpuLittle, JobClass.C3, s, now)
        g.onUi(UiSignal.FrameOverrun(now, now + MS))
        g.onQuantumEnd(Lane.CpuLittle, JobClass.C3, s, now, now + 2 * MS)
        val after = g.batchLimit(s)
        g.onQuantumStart(Lane.CpuLittle, JobClass.C3, s, now + SEC)
        g.onQuantumEnd(Lane.CpuLittle, JobClass.C3, s, now + SEC, now + SEC + MS)
        assertEquals(after + 1, g.batchLimit(s))
    }

    @Test
    fun bulkPowerPolicy() {
        val p = IndexPolicy(batteryThresholdPercent = 50)
        assertEquals(
            WaitReason.Charger,
            BulkPowerPolicy.waitReason(false, 90, false, false, firstIndexDone = false, policy = p),
        )
        assertNull(
            BulkPowerPolicy.waitReason(true, 10, false, false, firstIndexDone = false, policy = p)
        )
        assertNull(
            BulkPowerPolicy.waitReason(false, 60, false, false, firstIndexDone = true, policy = p)
        )
        assertEquals(
            WaitReason.BatteryLow,
            BulkPowerPolicy.waitReason(false, 40, false, false, true, p),
        )
        assertEquals(
            WaitReason.PowerSaver,
            BulkPowerPolicy.waitReason(true, 90, true, false, true, p),
        )
        assertEquals(WaitReason.Thermal, BulkPowerPolicy.waitReason(true, 90, false, true, true, p))
        assertEquals(
            WaitReason.Charger,
            BulkPowerPolicy.waitReason(
                false,
                90,
                false,
                false,
                true,
                p.copy(onlyWhileCharging = true),
            ),
        )
    }
}
