package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.DetectKind
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.Priority
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.ml.scheduler.fake.FakeModels
import app.luma.core.model.IndexSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Simulation tests on virtual time with the fake-model harness: the invariants of ml-runtime.md (I1
 * admission, I2 bounded preemption, I3 no lost/duplicated work).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConductorSimulationTest {
    @Test
    fun videoIsAnExplicitSkipWithoutOpeningAnImageExecutor() = runTest {
        val h = Harness(this)
        h.power(charging = true)
        h.runtime.openBulkWindow(BulkContext.Worker)
        val plan = Harness.plan(10)
        h.runtime.enqueueBulk(
            plan.copy(
                items =
                    plan.items.map {
                        it.copy(asset = it.asset.copy(mimeType = "video/mp4"))
                    }
            )
        )
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(0, h.processed())
        assertEquals(
            10,
            h.ledger
                .coverage(AnalysisDag.EMBED_IMAGE)
                .skippedByReason[SkipReasons.UNSUPPORTED_MEDIA],
        )
        assertEquals(0, h.runtime.coverage(IndexSpace.Visual).value.total)
    }

    @Test
    fun membershipPagesIncludeUnfingerprintedAssetsAndRemainStableAcrossRemoval() = runTest {
        val h = Harness(this)
        h.ledger.upsertAssets(Harness.plan(5).items)
        assertEquals(listOf(1L, 2L), h.runtime.assetIdsAfter(0, 2).map { it.value })
        h.runtime.forget(listOf(AssetId(2), AssetId(4)))
        assertEquals(listOf(3L, 5L), h.runtime.assetIdsAfter(2, 2).map { it.value })
    }

    @Test
    fun facePhotoCoverageMeasuresDetectionWhileLearningIsStillPending() = runTest {
        val h =
            Harness(
                this,
                bulkNodes =
                    listOf(
                        AnalysisDag.DETECT_FACES to Lane.CpuLittle,
                        AnalysisDag.EMBED_FACES to Lane.CpuLittle,
                    ),
            )
        h.bulk[0].facts = mapOf(AnalysisDag.FACT_FACES to 1)
        h.bulk[1].batchFailure = IllegalStateException("hold learning for coverage regression")
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(10, setOf(IndexSpace.Faces)))
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(10, h.ledger.coverage(AnalysisDag.DETECT_FACES).done)
        assertEquals(0, h.ledger.coverage(AnalysisDag.EMBED_FACES).done)
        assertEquals(
            "Finding faces must report the completed detector pass, not the learner",
            10,
            h.runtime.coverage(IndexSpace.Faces).value.done,
        )
    }

    @Test
    fun resumeAcknowledgementCannotLeaveTheServiceObservingPaused() = runTest {
        val h = Harness(this, prefs = RuntimePrefs.InMemory(bulkPaused = true))
        h.power(charging = true)
        h.runtime.enqueueBulk(Harness.plan(200))
        advanceTimeBy(500)
        runCurrent()
        assertEquals(app.luma.core.ml.api.BulkPhase.Paused, h.runtime.state.value.bulkPhase)
        h.runtime.setBulkPaused(false)
        assertFalse(
            "FinishNow must not immediately stop on a stale Paused snapshot after ACK",
            h.runtime.state.value.bulkPhase == app.luma.core.ml.api.BulkPhase.Paused,
        )
        h.runtime.setBulkPaused(true)
        assertEquals(app.luma.core.ml.api.BulkPhase.Paused, h.runtime.state.value.bulkPhase)
    }

    @Test
    fun unobservedLedgerIsNotPublishedAsConnectedAndIdle() = runTest {
        val h = Harness(this)
        assertFalse("No durable ledger sample has run yet", h.runtime.state.value.connected)
        runCurrent()
        advanceTimeBy(300)
        runCurrent()
        assertTrue(h.runtime.state.value.connected)
    }

    @Test
    fun restorePersistedPauseAndResumeEveryQueue() = runTest {
        val prefs = RuntimePrefs.InMemory(bulkPaused = true)
        val nodes =
            listOf(
                AnalysisDag.EMBED_IMAGE to Lane.CpuBig,
                AnalysisDag.DETECT_OBJECTS to Lane.CpuLittle,
                AnalysisDag.DETECT_FACES to Lane.CpuLittle,
                AnalysisDag.EMBED_FACES to Lane.CpuLittle,
                AnalysisDag.OCR_LATIN to Lane.CpuLittle,
            )
        val h = Harness(this, prefs = prefs, bulkNodes = nodes)
        h.bulk.forEach {
            it.facts = mapOf(AnalysisDag.FACT_FACES to 1, AnalysisDag.FACT_TEXTY to 1)
        }
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(
            Harness.plan(
                200,
                setOf(IndexSpace.Visual, IndexSpace.Objects, IndexSpace.Faces, IndexSpace.Text),
            )
        )
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(0, h.processed())
        h.runtime.setBulkPaused(false)
        advanceTimeBy(1_000)
        runCurrent()
        val notStarted = h.bulk.filter { it.processed.isEmpty() }.map { it.node }
        assertTrue("queues not started after resume: $notStarted", notStarted.isEmpty())
        h.runtime.setBulkPaused(true)
        assertTrue(prefs.bulkPaused)
        advanceTimeBy(100)
        runCurrent()
        val stopped = h.processed()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(stopped, h.processed())
        val perQueue = h.bulk.map { it.processed.size }
        h.runtime.setBulkPaused(false)
        advanceTimeBy(1_000)
        runCurrent()
        h.bulk.forEachIndexed { i, executor ->
            assertTrue("${executor.node} did not resume", executor.processed.size > perQueue[i])
        }
        assertFalse(prefs.bulkPaused)
    }

    @Test
    fun boundedNodePublishesOnePhotoWithoutShrinkingOtherNodes() = runTest {
        val h = Harness(this)
        h.bulk[0].maxBatch = 1
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(200))
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(h.processed() > 1)
        assertTrue(h.bulk[0].batches.all { it == 1 })
    }

    @Test
    fun batchInfrastructureFailureDoesNotBurnPhotoAttempts() = runTest {
        val h = Harness(this)
        h.bulk[0].batchFailure = IllegalStateException("synthetic model initialization failure")
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(200))
        advanceTimeBy(100_000)
        runCurrent()
        assertEquals(0, h.processed())
        assertTrue(h.ledger.pendingCount(AnalysisDag.EMBED_IMAGE) > 0)
        h.bulk[0].batchFailure = null
        advanceTimeBy(35_000)
        runCurrent()
        assertTrue("released work must recover after the model returns", h.processed() > 0)
    }

    @Test
    fun faceConsentWithdrawalStopsOnlyFaceStreams() = runTest {
        val h =
            Harness(
                this,
                bulkNodes =
                    listOf(
                        AnalysisDag.EMBED_IMAGE to Lane.CpuLittle,
                        AnalysisDag.DETECT_FACES to Lane.CpuLittle,
                        AnalysisDag.EMBED_FACES to Lane.CpuLittle,
                    ),
            )
        h.power(charging = true)
        h.runtime.enqueueBulk(Harness.plan(1000, setOf(IndexSpace.Visual, IndexSpace.Faces)))
        advanceTimeBy(2_000)
        runCurrent()
        h.runtime.setIndexPolicy(app.luma.core.ml.api.IndexPolicy(facesEnabled = false))
        advanceTimeBy(100)
        runCurrent()
        val faces = h.bulk[1].processed.size
        val visual = h.bulk[0].processed.size
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(faces, h.bulk[1].processed.size)
        assertTrue(h.bulk[0].processed.size > visual)
        assertFalse(h.prefs.indexPolicy.facesEnabled)
        h.runtime.setIndexPolicy(app.luma.core.ml.api.IndexPolicy())
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(h.bulk[1].processed.size > faces)
    }

    @Test
    fun consentWithdrawalStopsDurableBulkEvenWithAnOpenWindow() = runTest {
        val h = Harness(this)
        h.power(charging = true)
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(1000))
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(h.processed() > 0)
        h.runtime.setIndexPolicy(app.luma.core.ml.api.IndexPolicy(understandingEnabled = false))
        advanceTimeBy(100)
        runCurrent()
        val stopped = h.processed()
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(stopped, h.processed())
        h.runtime.setIndexPolicy(app.luma.core.ml.api.IndexPolicy())
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(h.processed() > stopped)
    }

    @Test
    fun keepGoingAwayOffPausesHiddenDrainAndReturnResumesWithoutClearingUserPause() = runTest {
        val h = Harness(this)
        h.power(charging = true)
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(1000))
        h.runtime.setIndexPolicy(app.luma.core.ml.api.IndexPolicy(backgroundEnabled = false))
        h.runtime.signal(UiSignal.AppVisible(false))
        advanceTimeBy(1_000)
        runCurrent()
        val stopped = h.processed()
        assertEquals(app.luma.core.ml.api.BulkPhase.Paused, h.runtime.state.value.bulkPhase)
        assertFalse(h.runtime.bulkEligibleNow())
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(stopped, h.processed())
        h.runtime.signal(UiSignal.AppVisible(true))
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(h.processed() > stopped)
        assertTrue(h.runtime.bulkEligibleNow())
        h.runtime.setBulkPaused(true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.runtime.signal(UiSignal.AppVisible(true))
        advanceTimeBy(100)
        runCurrent()
        val paused = h.processed()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(paused, h.processed())
    }

    @Test
    fun interactiveStartsWithinOneBulkQuantum() = runTest {
        val h = Harness(this)
        h.power(charging = true)
        assertTrue(h.runtime.run(MlTask.EmbedText("warm")) is MlResult.Ok)
        h.runtime.enqueueBulk(Harness.plan(500))
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue("bulk should be running", h.processed() > 0)

        val t0 = currentTime
        val r = h.runtime.run(MlTask.EmbedText("red shoes"))
        val latency = currentTime - t0
        assertTrue(r is MlResult.Ok)
        // I2: at most one Still quantum (<= 30 ms) of bulk ahead of us, then the 15 ms embed.
        assertTrue("latency $latency ms", latency <= 30 + 15 + 2)
    }

    @Test
    fun gestureStopsBulkAtTheNextBoundaryAndSettleResumesIt() = runTest {
        val h = Harness(this)
        h.power(charging = true)
        h.runtime.enqueueBulk(Harness.plan(1000))
        advanceTimeBy(2_000)
        runCurrent()

        h.runtime.signal(UiSignal.TouchDown(h.clock.nanos()))
        advanceTimeBy(40) // the in-flight quantum (<= 30 ms) finishes
        runCurrent()
        val atTouch = h.processed()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("no bulk while the finger is down", atTouch, h.processed())

        h.runtime.signal(UiSignal.TouchUp(h.clock.nanos()))
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue("bulk resumes once Still", h.processed() > atTouch)
    }

    @Test
    fun newerJobWithSameKeySupersedesOlder() = runTest {
        val h = Harness(this)
        val a = async {
            h.runtime.run(MlTask.EmbedText("a"), supersede = SupersessionKey.SearchQuery)
        }
        runCurrent()
        val b = async {
            h.runtime.run(MlTask.EmbedText("ab"), supersede = SupersessionKey.SearchQuery)
        }
        assertEquals(MlResult.Unavailable(UnavailableReason.Superseded), a.await())
        assertTrue(b.await() is MlResult.Ok)
    }

    @Test
    fun identicalTasksCoalesceAndInheritTheUrgentClass() = runTest {
        val h = Harness(this, bulkNodes = emptyList())
        h.power(charging = true)
        // Gesture: only C0 is admitted anywhere.
        h.runtime.signal(UiSignal.TouchDown(h.clock.nanos()))
        val task = MlTask.Detect(AssetId(7), DetectKind.Objects)
        val bulkRequest = async { h.runtime.run(task, Priority.Bulk) }
        advanceTimeBy(500)
        runCurrent()
        assertFalse("bulk-class request must wait during a gesture", bulkRequest.isCompleted)

        val interactive = async { h.runtime.run(task, Priority.Interactive) }
        assertTrue(interactive.await() is MlResult.Ok)
        assertTrue(bulkRequest.await() is MlResult.Ok)
        assertEquals("one execution for both waiters", 1, h.executor.executions.get())
    }

    @Test
    fun interactiveRequestStopsBulkAtTheNextItemAndWinsTheLane() = runTest {
        val h =
            Harness(
                this,
                bulkNodes = listOf(AnalysisDag.EMBED_IMAGE to Lane.CpuLittle),
                perItemNanos = 50_000_000L,
            )
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.executor.embedNanos = 500_000_000L
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(500))
        advanceTimeBy(200)
        runCurrent()
        val before = h.processed()

        val query = async { h.runtime.run(MlTask.EmbedText("query"), Priority.Interactive) }
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        val during = h.processed()
        assertFalse("the query is still encoding", query.isCompleted)
        assertTrue(
            "bulk must stop within the in-flight item, advanced=${during - before}",
            during - before <= 1,
        )

        advanceTimeBy(600)
        runCurrent()
        assertTrue("the interactive query completes", query.await() is MlResult.Ok)
        val afterQuery = h.processed()
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(
            "bulk resumes after the query (after=$afterQuery now=${h.processed()})",
            h.processed() > afterQuery,
        )
    }

    @Test
    fun bulkStreamsShareLanesByWeight() = runTest {
        val h =
            Harness(
                this,
                bulkNodes =
                    listOf(
                        AnalysisDag.EMBED_IMAGE to Lane.CpuLittle,
                        AnalysisDag.DETECT_OBJECTS to Lane.CpuLittle,
                    ),
            )
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(5_000, setOf(IndexSpace.Visual, IndexSpace.Objects)))
        advanceTimeBy(6_000)
        runCurrent()
        val e0 = h.bulk[0].processed.size
        val d0 = h.bulk[1].processed.size
        advanceTimeBy(10_000)
        runCurrent()
        val e = h.bulk[0].processed.size - e0
        val d = h.bulk[1].processed.size - d0
        assertTrue("both streams progress ($e, $d)", e > 0 && d > 0)
        val ratio = e.toDouble() / d
        // embed.image weight 2, detect.obj weight 1.
        assertTrue("ratio $ratio", ratio in 1.5..2.7)
    }

    @Test
    fun foregroundBulkOnBatteryHonoursTheDutyCycle() = runTest {
        val h = Harness(this, prefs = RuntimePrefs.InMemory(firstIndexDone = true))
        h.power(charging = false, battery = 100)
        h.runtime.enqueueBulk(Harness.plan(5_000))
        advanceTimeBy(3_000)
        runCurrent()
        val start = h.processed()
        advanceTimeBy(10_000)
        runCurrent()
        val items = h.processed() - start
        // d = 0.5 on battery: <= 500 ms of lane time per second at 5 ms/item -> <= ~1000 items.
        assertTrue("items $items", items in 700..1_100)
    }

    @Test
    fun firstFullIndexWaitsForTheCharger() = runTest {
        val h = Harness(this)
        h.power(charging = false, battery = 100)
        h.runtime.enqueueBulk(Harness.plan(200))
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(0, h.processed())
        h.power(charging = true)
        advanceTimeBy(3_000)
        runCurrent()
        assertTrue(h.processed() > 0)
    }

    @Test
    fun refusedBulkClimbDoesNotStarveAnInteractiveLoad() = runTest {
        // embed.image runs at C3 and wants the same text model a query needs. With no bulk window
        // open (visible foreground phone, thermal gate refusing C3) its climb cannot be admitted;
        // it must park outside the model's load lock, not inside it. Observed on device: the
        // encoder stayed at Mapped for a whole session and every search reported "preparing".
        val h = Harness(this, bulkModel = FakeModels.Text)
        h.power(charging = true)
        h.runtime.enqueueBulk(Harness.plan(200))
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(
            "a refused bulk climb must not load the encoder on its own",
            ResidencyLevel.OnDisk,
            h.residency.levelOf(FakeModels.Text),
        )

        val t0 = currentTime
        val r = withTimeoutOrNull(5_000) { h.runtime.run(MlTask.EmbedText("black tshirt")) }
        val latency = currentTime - t0
        assertTrue("an interactive encode queued behind a refused bulk load", r is MlResult.Ok)
        assertTrue("latency $latency ms", latency <= 500)
        assertEquals(ResidencyLevel.Hot, h.residency.levelOf(FakeModels.Text))
    }

    @Test
    fun thermalAdmissionWaitReleasesRevokedBulkModelForInteractiveWork() = runTest {
        val h =
            Harness(
                this,
                bulkModel = FakeModels.Detector,
                perItemNanos = 500 * MS,
                budgetBytes = 500L * 1024 * 1024,
            )
        h.residency.register(FakeModels.descriptor(FakeModels.Detector, 400, Lane.CpuLittle))
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(200))
        advanceTimeBy(300)
        runCurrent()
        assertEquals(ResidencyLevel.Hot, h.residency.levelOf(FakeModels.Detector))
        h.runtime.onSystem(SystemSignal.Thermal(0.9f, severe = false))
        advanceTimeBy(1_000)
        runCurrent()
        val result = withTimeoutOrNull(5_000) { h.runtime.run(MlTask.EmbedText("interactive")) }
        assertTrue(
            "a thermal-paused queued quantum retained a revoked lease",
            result is MlResult.Ok,
        )
    }

    @Test
    fun parkedSecondModelAcquisitionReleasesRevokedFirstModel() = runTest {
        val h =
            Harness(
                this,
                bulkModel = FakeModels.Detector,
                bulkSecondModel = FakeModels.Text,
                budgetBytes = 500L * 1024 * 1024,
            )
        h.residency.register(FakeModels.descriptor(FakeModels.Detector, 400, Lane.CpuLittle))
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(200))
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(ResidencyLevel.Hot, h.residency.levelOf(FakeModels.Detector))
        assertEquals(0, h.processed())
        val result =
            withTimeoutOrNull(5_000) { h.runtime.run(MlTask.EmbedText("cutout preemption")) }
        assertTrue(
            "a parked second acquire must release its revoked first lease",
            result is MlResult.Ok,
        )
    }

    @Test
    fun searchLikelyHintWarmsTheTextEncoder() = runTest {
        val h = Harness(this)
        // The harness is foreground and visible with no bulk window open: exactly the state a phone
        // sits in while the user is on Search. A load must still be admitted for a hinted warm.
        assertEquals(ResidencyLevel.OnDisk, h.residency.levelOf(FakeModels.Text))
        val lease = h.runtime.hint(Hint.SearchLikely)
        advanceTimeBy(200)
        runCurrent()
        assertEquals(ResidencyLevel.Hot, h.residency.levelOf(FakeModels.Text))
        // Hot is only ever reached by Load quanta: the hint really loaded the engine.
        assertTrue("the warm must load, not just raise P(use)", h.host.ups.get() > 0)
        val loaded = h.host.ups.get()

        // A query that arrives after the warm encodes without paying another load.
        assertTrue(h.runtime.run(MlTask.EmbedText("black tshirt")) is MlResult.Ok)
        assertEquals("a hot encoder must not reload", loaded, h.host.ups.get())
        advanceTimeBy(100)
        runCurrent()
        assertEquals(ResidencyLevel.Hot, h.residency.levelOf(FakeModels.Text))
        lease.close()
    }

    @Test
    fun killMidBulkLosesNothingAndRedoesNothingCommitted() = runTest {
        val ledger = InMemoryLedger()
        val n = 300
        val first = CoroutineScope(coroutineContext + Job())
        val h1 = Harness(this, ledger = ledger, scope = first)
        h1.power(charging = true)
        h1.runtime.enqueueBulk(Harness.plan(n))
        advanceTimeBy(1_500)
        runCurrent()
        val committedBeforeKill = ledger.coverage(AnalysisDag.EMBED_IMAGE).done
        assertTrue(committedBeforeKill in 1 until n)
        first.cancel() // process death: in-flight work is released or its lease expires
        runCurrent()

        val second = CoroutineScope(coroutineContext + Job())
        val h2 = Harness(this, ledger = ledger, scope = second)
        h2.power(charging = true)
        advanceTimeBy(120_000) // past any lease
        runCurrent()
        assertEquals(n, ledger.coverage(AnalysisDag.EMBED_IMAGE).done)
        val redone = h1.bulk[0].processed.toSet().intersect(h2.bulk[0].processed.toSet())
        // Only the batch that was in flight at the kill may run twice (it was never committed).
        assertTrue("redone ${redone.size}", redone.size <= 16)
        second.cancel()
    }
}
