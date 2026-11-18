package app.luma.core.ml.scheduler

import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.scheduler.fake.FakeModels
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The lane-share simulation (19 November 2026, owner decision: time-share). The two engines
 * cannot coexist in the measured 614 MB budget, so People faces get lane time only by
 * alternation — one bounded slice per lane-share interval while the semantic drain runs. These
 * simulations pin the three properties the decision requires:
 *
 * 1. `face.embed` commits while a 20k-row drain is active, inside the stated bound;
 * 2. the drain still completes the large majority of every window;
 * 3. thermal gates stop both lanes exactly as before, and slices are bounded (no ping-pong).
 *
 * Costs mirror the device where measured: semantic load 4 s/step (declared slot), the drain at
 * ~36 items/min (measured 18 November), face embed 250 ms/item (estimate — ArcFace's on-device
 * rate is unmeasured until the phone returns), the 614 MB budget and FileSlot-shaped residency
 * bytes (Mapped is nearly free, Prepared is 3/4 of hot — the shape that makes alternation
 * possible at all).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FaceLaneShareTest {
    private val mb = 1024L * 1024L
    private val ms = 1_000_000L

    private val lines = ArrayList<String>()

    @Before
    fun captureLog() {
        MlLog.sink = { _, message, _ -> synchronized(lines) { lines += message } }
    }

    @After
    fun releaseLog() {
        MlLog.sink = null
    }

    /** FileSlot-shaped descriptor: `bytesAt = [0, 0, hot/8, hot*3/4, hot*7/8, hot]`. */
    private fun slotDescriptor(
        id: ModelId,
        hotMb: Long,
        loadMs: Long,
        priority: Int,
    ): ModelDescriptor =
        ModelDescriptor(
            id = id,
            version = "fake-1",
            bytesAt =
                longArrayOf(
                    0,
                    0,
                    hotMb * mb / 8,
                    hotMb * mb * 3 / 4,
                    hotMb * mb * 7 / 8,
                    hotMb * mb,
                ),
            climbNanos = longArrayOf(0, ms, loadMs * ms, loadMs * ms / 4, loadMs * ms / 4),
            lane = Lane.CpuBig,
            small = false,
            priority = priority,
        )

    /**
     * The device pair: `embedder.semantic` (700 MB hot, the drain's engine, priority 1) and
     * `embedder.face` (480 MB hot, ArcFace, priority 0) against the measured 614 MB budget —
     * no level pair at Prepared or above fits, Mapped is nearly free. The drain acquires
     * `Prepared` exactly as the real `EmbedImageExecutor` does.
     */
    private fun newHarness(test: TestScope): Harness =
        Harness(
                test,
                bulkNodes =
                    listOf(
                        AnalysisDag.EMBED_IMAGE to Lane.CpuBig,
                        AnalysisDag.DETECT_FACES to Lane.CpuLittle,
                        AnalysisDag.EMBED_FACES to Lane.CpuBig,
                    ),
                perItemNanos = 250 * ms,
                budgetBytes = 614 * mb,
                nodeModels =
                    mapOf(
                        AnalysisDag.EMBED_IMAGE to (FakeModels.Text to ResidencyLevel.Prepared),
                        AnalysisDag.DETECT_FACES to (FakeModels.Face to ResidencyLevel.Hot),
                        AnalysisDag.EMBED_FACES to (FakeModels.FaceEmbed to ResidencyLevel.Hot),
                    ),
                perNodeNanos =
                    mapOf(
                        AnalysisDag.EMBED_IMAGE to 1_700 * ms, // measured 36/min, 18 November
                        AnalysisDag.DETECT_FACES to 50 * ms,
                        AnalysisDag.EMBED_FACES to 250 * ms, // estimate; device proof pending
                    ),
                // Long virtual-time simulation: publishing is not what is under test here.
                publishIntervalMillis = 2_000,
            )
            .also { h ->
                h.residency.register(slotDescriptor(FakeModels.Text, 700, 4_000, priority = 1))
                h.residency.register(slotDescriptor(FakeModels.FaceEmbed, 480, 900, priority = 0))
            }

    /**
     * Seeds [ids] as real fingerprinted assets with one queued row on [node] — the same shape
     * `enqueueBulk` produces, so the claim path (which resolves asset owners) runs unchanged.
     */
    private suspend fun seedRows(h: Harness, node: String, ids: IntRange) {
        h.ledger.upsertAssets(
            ids.map { i -> app.luma.core.ml.api.BulkItem(Harness.ref(i.toLong()), i) }
        )
        for (i in ids) {
            val fp = ContentFp("$node-fp-$i")
            h.ledger.setFingerprint(app.luma.core.ml.api.AssetId(i.toLong()), 1, fp)
            h.ledger.seed(listOf(Seed(fp, node, "k$i", i)))
        }
        h.runtime.notifyWorkQueued()
    }

    @Test
    fun facesGetLaneTimeWhileTheDrainKeepsTheMajorityShare() = runTest {
        val h = newHarness(this)
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        // The 20k-row device drain.
        seedRows(h, AnalysisDag.EMBED_IMAGE, 1..20_000)

        // Window 1 opens with the drain alone in its lane; the face backlog arrives a minute
        // in, exactly as detection feeds face.embed on the device — by then the engine is
        // resident, protected and running, so the face lane must park, not race.
        val windowMillis = 9 * 60_000L
        val gapMillis = 5 * 60_000L
        val windows = 4
        val t1 = h.runtime.openBulkWindow(BulkContext.Worker)
        advanceTimeBy(60_000)
        runCurrent()
        seedRows(h, AnalysisDag.EMBED_FACES, 20_001..22_000)
        advanceTimeBy(windowMillis - 60_000)
        runCurrent()
        h.runtime.closeBulkWindow(t1)
        advanceTimeBy(gapMillis)
        runCurrent()
        repeat(windows - 1) {
            val token = h.runtime.openBulkWindow(BulkContext.Worker)
            advanceTimeBy(windowMillis)
            runCurrent()
            h.runtime.closeBulkWindow(token)
            advanceTimeBy(gapMillis)
            runCurrent()
        }

        val drain = h.bulk[0].processed.size
        val faces = h.bulk[2].processed.size
        val yields = synchronized(lines) { lines.count { it.startsWith("drain yields lane") } }
        val holderParks =
            synchronized(lines) {
                lines.count { it.startsWith("load parked model=embedder.semantic") }
            }
        val drainPriorityParks =
            synchronized(lines) {
                lines.count { it.contains("reason=drain-priority(embedder.semantic)") }
            }

        // 1. The face lane lived: commits happened, inside leases, more than once.
        assertTrue("face.embed committed nothing", faces > 0)
        assertTrue("face commits did not recur past one batch", faces > FaceBatch)
        // 2. Slices are bounded by the interval: grants need a claim, claims need an open
        // window, so at most one per window — never a per-claim alternation.
        assertTrue("yields=$yields windows=$windows", yields in 2..windows)

        // 3. The drain still owns the window: its lane time stays the large majority.
        val windowNanos = windows * windowMillis * 1_000_000L
        val drainLaneNanos = drain * 1_700 * ms
        assertTrue(
            "drain share ${drainLaneNanos * 100 / windowNanos}% (items=$drain, faces=$faces)",
            drainLaneNanos * 100 >= windowNanos * 65,
        )

        // 4. Both sides of the trade are visible in the log, with reasons.
        assertTrue("no drain-yield line", yields > 0)
        assertTrue("the holder never parked for its own slice", holderParks > 0)
        assertTrue("no honest drain-priority park line", drainPriorityParks > 0)
        synchronized(lines) {
            assertTrue(
                "no committed face climb",
                lines.any { it.startsWith("load committed model=embedder.face") },
            )
            assertTrue(
                "the face's between-slice park never appeared",
                lines.any { it.startsWith("load parked model=embedder.face") },
            )
        }
    }

    @Test
    fun thermalGatesStopBothLanesAndNoSliceIsSpent() = runTest {
        val h = newHarness(this)
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        seedRows(h, AnalysisDag.EMBED_IMAGE, 1..2_000)
        val token = h.runtime.openBulkWindow(BulkContext.Worker)
        advanceTimeBy(30_000)
        runCurrent()
        // Detection feeds the face lane mid-drain: by now the engine is resident, protected
        // and running, so the face parks behind it instead of racing its own climb in.
        seedRows(h, AnalysisDag.EMBED_FACES, 2_001..2_500)
        advanceTimeBy(10_000)
        runCurrent()
        val drainBefore = h.bulk[0].processed.size
        val faceBefore = h.bulk[2].processed.size
        assertTrue("the drain should be running before the gate", drainBefore > 0)
        assertEquals("the face lane is parked behind the drain, not running", 0, faceBefore)

        // The unchanged thermal gate (forecast > 0.85): neither lane gets lane time. The
        // forecast expires after 15 s, so re-sample it like the device's ~1 Hz monitor does,
        // and let the batch that was already in flight finish first (an invoke is never
        // interrupted — that is the contract the gate keeps).
        h.runtime.onSystem(SystemSignal.Thermal(headroom = 0.9f, severe = false))
        advanceTimeBy(20_000)
        runCurrent()
        val gated = h.bulk[0].processed.size
        repeat(10) {
            h.runtime.onSystem(SystemSignal.Thermal(headroom = 0.9f, severe = false))
            advanceTimeBy(10_000)
            runCurrent()
        }
        assertEquals("the gate stops the drain too", gated, h.bulk[0].processed.size)
        assertEquals("no face lane time while gated", faceBefore, h.bulk[2].processed.size)
        assertEquals(
            "no slice was granted while gated",
            0,
            synchronized(lines) { lines.count { it.startsWith("drain yields lane") } },
        )

        h.runtime.onSystem(SystemSignal.Thermal(headroom = 0.4f, severe = false))
        advanceTimeBy(30_000)
        runCurrent()
        assertTrue("the drain resumes when the gate lifts", h.bulk[0].processed.size > drainBefore)
        h.runtime.closeBulkWindow(token)
    }

    private companion object {
        /** One face claim at the 15 s background cap: 16 items x 250 ms. */
        const val FaceBatch = 16
    }
}
