package app.luma.core.ml.scheduler

import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.GovernorMode
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.api.UiSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stage trace and the batch-cap policy behind the CPU baseline. Percentiles are pinned to the
 * host harness definition (`ml/acceleration/bakeoff/logcat.py`), so the app's summary and the
 * device report cannot disagree about what p95 means.
 */
class StageTimingTest {
    @Test
    fun percentilesMatchTheHostHarness() {
        // 1..20 ms: nearest-rank p95 = the 19th value, p50 = the 11th (host: sorted[n/2]).
        val sorted = LongArray(20) { (it + 1L) * MS }
        assertEquals(11 * MS, Percentiles.p50(sorted))
        assertEquals(19 * MS, Percentiles.p95(sorted))
        assertEquals(7 * MS, Percentiles.p95(LongArray(7) { (it + 1L) * MS }))
        assertEquals(1 * MS, Percentiles.p95(longArrayOf(MS)))
        assertEquals(1 * MS, Percentiles.p50(longArrayOf(MS)))
    }

    @Test
    fun timerReportsPerStageDistributions() {
        val timer = StageTimer(capacity = 16)
        for (i in 1..10) timer.record("embed.image.invoke", i * MS)
        timer.record("embed.image.decode", 4 * MS)

        val stages = timer.snapshot().associateBy { it.name }
        val invoke = stages.getValue("embed.image.invoke")
        assertEquals(10, invoke.samples)
        // Host definition: p50 = sorted[n / 2] -> the 6th of 1..10 ms.
        assertEquals(6 * MS, invoke.p50Nanos)
        assertEquals(10 * MS, invoke.p95Nanos)
        assertEquals(10 * MS, invoke.maxNanos)
        assertEquals(55 * MS, invoke.sumNanos)
        assertFalse(invoke.capped)
        assertEquals(1, stages.getValue("embed.image.decode").samples)
    }

    @Test
    fun aCappedRingSaysSoInsteadOfInventingAPercentile() {
        val timer = StageTimer(capacity = 4)
        for (i in 1..12) timer.record("s", i * MS)
        val s = timer.snapshot().single()
        assertEquals(4, s.samples)
        assertTrue("the report must be able to say the window overflowed", s.capped)
        // The ring keeps the newest 4 (9..12 ms), p50 = sorted[2] = 11 ms.
        assertEquals(11 * MS, s.p50Nanos)
        assertEquals(12 * MS, s.p95Nanos)
    }

    @Test
    fun lineIsParseableAndDrainClearsTheWindow() {
        val timer = StageTimer()
        timer.record("ocr.latin.engine", 120 * MS)
        val line = timer.snapshot().single().line()
        assertTrue(line, line.startsWith("stage=ocr.latin.engine n=1 p50=120 p95=120 max=120"))
        timer.reset()
        assertTrue(timer.snapshot().isEmpty())
    }

    @Test
    fun backgroundClaimsAFullBatchAndForegroundDoesNot() {
        val clock = MonoClock { 1_000 * SEC }
        val g = Governor(clock)
        g.setPolicy(app.luma.core.ml.api.IndexPolicy(understandingEnabled = true))
        g.onSystem(
            SystemSignal.Power(
                charging = true,
                batteryPercent = 100,
                powerSave = false,
                deviceIdle = false,
            )
        )
        // Real embed.image prior: a single CPU vision invoke is already past the interactive cap.
        val perItem = 175 * MS
        val predicted: (Int) -> Long = { b -> perItem * b }

        // App visible and still: unchanged, the interactive cap still holds bulk to one item.
        g.openWindow(app.luma.core.ml.api.BulkContext.Worker)
        val still = g.mode(clock.nanos())
        assertEquals(
            1,
            g.bulkBatch(
                StreamId(AnalysisDag.EMBED_IMAGE),
                g.bulkBatchCapNanos(Lane.CpuLittle, still, clock.nanos()),
                predicted,
            ),
        )

        // Background: the batch amortises claim/commit/fsync/lease over a window of lane time.
        g.onUi(UiSignal.AppVisible(false))
        val background = g.mode(clock.nanos())
        val batch =
            g.bulkBatch(
                StreamId(AnalysisDag.EMBED_IMAGE),
                g.bulkBatchCapNanos(Lane.CpuLittle, background, clock.nanos()),
                predicted,
            )
        assertTrue("background batch was $batch", batch >= 8)
        // Every item is still admitted separately: the cap never becomes a licence to skip
        // admission.
        assertTrue(g.admits(JobClass.C3, Lane.CpuLittle, perItem, 0, clock.nanos()))
    }

    @Test
    fun screenOffBehavesLikeBackground() {
        val clock = MonoClock { SEC }
        val g = Governor(clock)
        g.setPolicy(app.luma.core.ml.api.IndexPolicy(understandingEnabled = true))
        g.onSystem(
            SystemSignal.Power(
                charging = true,
                batteryPercent = 80,
                powerSave = false,
                deviceIdle = false,
            )
        )
        g.onUi(UiSignal.ScreenOn(false))
        assertEquals(
            g.config.backgroundBatchNanos,
            g.bulkBatchCapNanos(Lane.CpuLittle, g.mode(clock.nanos()), clock.nanos()),
        )
    }

    @Test
    fun aGestureKeepsTheInteractiveBatchSize() {
        val clock = MonoClock { 10 * SEC }
        val g = Governor(clock)
        g.onUi(UiSignal.TouchDown(clock.nanos()))
        assertEquals(
            GovernorMode.Still.let { g.quantumCapNanos(it) },
            g.bulkBatchCapNanos(Lane.CpuLittle, g.mode(clock.nanos()), clock.nanos()),
        )
    }
}
