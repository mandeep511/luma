package app.luma.feature.viewer.cutout

import app.luma.core.data.cutout.AuditSummary
import app.luma.core.data.cutout.CachedMask
import app.luma.core.data.cutout.CutoutGate
import app.luma.core.data.cutout.CutoutHintRepository
import app.luma.core.data.cutout.CutoutHintStore
import app.luma.core.data.cutout.GateStats
import app.luma.core.data.cutout.HintFacts
import app.luma.core.data.cutout.HintRecord
import app.luma.core.data.cutout.Verdict
import app.luma.core.data.ml.SubjectCutoutFailure
import app.luma.core.data.ml.SubjectCutoutResult
import app.luma.core.data.ml.SubjectCutoutSource
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import app.luma.feature.viewer.fake.SampleMedia
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hint fires only when it should. These tests pin the spec's timing (150 / 1,200 / 2,000 ms),
 * the once-per-photo rule, the session caps and the residency refusal — without a device, a matte
 * model or a filesystem.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CutoutHintControllerTest {
    private val side = 40

    /** 24 x 24 centred subject: area 0.36, bbox 0.6, no border, one component. */
    private fun mask(id: MediaId = MediaId(1), revision: Long = 1, size: Int = 24): CachedMask {
        val alpha = ByteArray(side * side)
        val start = (side - size) / 2
        for (y in start until start + size) for (x in start until start + size) {
            alpha[y * side + x] = 255.toByte()
        }
        val stats = CutoutGate.statsOf(alpha, side, side)
        return CachedMask(
            id = id,
            revision = revision,
            model = "ormbg@test",
            width = side,
            height = side,
            alpha = alpha,
            contour = floatArrayOf(0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f),
            stats = stats,
            verdict = CutoutGate.evaluate(stats),
        )
    }

    private class FakeRepo : CutoutHintRepository {
        override val modelVersion: String = "ormbg@test"
        val rows = HashMap<String, HintRecord>()
        val caches = HashMap<String, CachedMask>()
        var retired = false
        var facts = HintFacts(false, false, false, 4000, 3000)
        val audits = mutableListOf<String>()

        private fun key(id: MediaId, revision: Long) = "${id.value}:$revision"

        override fun open() = Unit

        override fun onTrimMemory() = Unit

        override fun cachedMask(id: MediaId, revision: Long) = caches[key(id, revision)]

        override fun cacheMask(mask: CachedMask) {
            caches[key(mask.id, mask.revision)] = mask
        }

        override suspend fun hint(id: MediaId, revision: Long) = rows[key(id, revision)]

        override suspend fun record(
            id: MediaId,
            revision: Long,
            stats: GateStats,
            verdict: Verdict,
        ) {
            rows[key(id, revision)] =
                HintRecord(
                    glowedAt = rows[key(id, revision)]?.glowedAt,
                    verdict = CutoutHintStore.encodeVerdict(verdict),
                )
        }

        override suspend fun markGlowed(id: MediaId, revision: Long, at: Long) {
            val existing = rows[key(id, revision)] ?: HintRecord(null, "glow")
            rows[key(id, revision)] = existing.copy(glowedAt = at)
        }

        override suspend fun isRetired() = retired

        override suspend fun retire() {
            retired = true
        }

        override suspend fun facts(item: MediaItem) = facts

        override suspend fun recordAudit(
            id: MediaId,
            revision: Long,
            stats: GateStats,
            verdict: Verdict,
            computedMask: Boolean,
            gateMillis: Int,
            maskMillis: Int,
            source: String,
        ) {
            audits += "${id.value}:${CutoutHintStore.encodeVerdict(verdict)}:$source"
        }

        override fun label(mediaId: MediaId, honest: Boolean) = Unit

        override fun calibration(): AuditSummary? = null
    }

    private class FakeGateway(private val result: (Long) -> SubjectCutoutResult) :
        UnavailableMlGateway() {
        var allCalls = 0
        var delayMs = 0L
        var admits = true

        var leases = 0
        var releases = 0

        override fun holdMatteWarm(): AutoCloseable? {
            if (!admits) return null
            leases++
            return AutoCloseable { releases++ }
        }

        override suspend fun segmentAll(mediaId: MediaId): SubjectCutoutResult {
            allCalls++
            if (delayMs > 0) delay(delayMs)
            return result(mediaId.value)
        }
    }

    private fun resultFor(mask: CachedMask?, revision: Long) = { id: Long ->
        if (mask == null) SubjectCutoutResult.Failure(SubjectCutoutFailure.NoSubject)
        else
            SubjectCutoutResult.Ok(
                mediaId = MediaId(id),
                revision = revision,
                width = mask.width,
                height = mask.height,
                alpha = mask.alpha,
                bbox = NormBox(0.2f, 0.2f, 0.8f, 0.8f),
                contour = mask.contour,
                coverage = mask.stats.areaFraction,
                score = 0f,
                calibrated = false,
                source = SubjectCutoutSource.Automatic,
            )
    }

    private class Clock {
        var now = 0L
    }

    private fun settings(scope: kotlinx.coroutines.CoroutineScope, enabled: Boolean = true) =
        SourceSettingsStore(
            InMemorySettingsSource(
                mapOf(
                    SettingKeys.LabsCutoutGlow.id to enabled.toString(),
                    SettingKeys.AiObjectActions.id to "true",
                )
            ),
            scope,
        )

    private suspend fun kotlinx.coroutines.test.TestScope.controller(
        repo: FakeRepo,
        gateway: FakeGateway,
        clock: Clock,
        enabled: Boolean = true,
        selection: CutoutController = CutoutController(gateway, backgroundScope),
    ): CutoutHintController {
        val controller =
            CutoutHintController(
                ml = gateway,
                store = repo,
                settings = settings(backgroundScope, enabled),
                cutout = selection,
                scope = backgroundScope,
                glow = true,
                clock = { clock.now },
                mono = { testScheduler.currentTime },
                io = StandardTestDispatcher(testScheduler),
            )
        // Let the settings flow publish its first value before anything settles.
        runCurrent()
        return controller
    }

    @Test
    fun rejectedAutomaticMaskCannotAnswerAPress() = runTest {
        val repo = FakeRepo()
        repo.cacheMask(mask(size = side))
        val gateway = FakeGateway(resultFor(null, 1))
        val selection = CutoutController(gateway, backgroundScope)
        val hint =
            controller(repo, gateway, Clock().also { it.now = 1_000_000 }, selection = selection)
        val item = SampleMedia.photo(1, takenMillis = 0)
        hint.onViewerEnter()
        hint.onSettled(item)
        advanceTimeBy(1_250)
        runCurrent()
        assertEquals(CutoutHintPhase.Idle, hint.ui.value.phase)
        assertFalse(selection.pressWouldProduce(item.id, item.revision, NormPoint(0.5f, 0.5f)))
    }

    @Test
    fun rapidBrowsingDoesNotWarmTheModelAndMissesAreBudgeted() = runTest {
        val repo = FakeRepo()
        val gateway = FakeGateway(resultFor(null, 1))
        val hint = controller(repo, gateway, Clock())
        hint.onViewerEnter()
        for (id in 1L..8L) {
            hint.onSettled(SampleMedia.photo(id, takenMillis = 0))
            advanceTimeBy(400)
        }
        assertEquals(0, gateway.leases)
        for (id in 9L..12L) {
            hint.onSettled(SampleMedia.photo(id, takenMillis = 0))
            advanceTimeBy(1_000)
        }
        assertEquals(1, gateway.allCalls)
        for (id in 13L..16L) {
            advanceTimeBy(21_000)
            hint.onSettled(SampleMedia.photo(id, takenMillis = 0))
            advanceTimeBy(1_000)
        }
        assertEquals(3, gateway.allCalls)
        assertEquals(3, gateway.releases)
    }

    @Test
    fun aWarmCachedMaskGlowsWithZeroInference() = runTest {
        val repo = FakeRepo()
        val cached = mask()
        repo.cacheMask(cached)
        val gateway = FakeGateway(resultFor(null, 1))
        val clock = Clock().also { it.now = 1_000_000 }
        val controller = controller(repo, gateway, clock)
        controller.onViewerEnter()

        val item = SampleMedia.photo(1, takenMillis = 0)
        controller.onSettled(item)
        advanceTimeBy(1_250)
        runCurrent()

        assertEquals(0, gateway.leases)
        assertEquals(0, gateway.allCalls)
        assertEquals(CutoutHintPhase.Glowing, controller.ui.value.phase)
        assertEquals(
            "glow",
            repo.rows["${item.id.value}:${item.revision}"]?.verdict,
        )
    }

    @Test
    fun withGlowOffTheMaskIsPreparedAndNothingIsDrawn() = runTest {
        val repo = FakeRepo()
        repo.cacheMask(mask())
        val gateway = FakeGateway(resultFor(null, 1))
        val cutout = CutoutController(gateway, backgroundScope)
        val hint =
            CutoutHintController(
                ml = gateway,
                store = repo,
                settings = settings(backgroundScope, enabled = true),
                cutout = cutout,
                scope = backgroundScope,
                glow = false,
                clock = { 1_000_000L },
                mono = { testScheduler.currentTime },
                io = StandardTestDispatcher(testScheduler),
            )
        runCurrent()
        hint.onViewerEnter()
        val item = SampleMedia.photo(1, takenMillis = 0)

        hint.onSettled(item)
        advanceTimeBy(1_250)
        runCurrent()

        assertEquals("a disabled glow draws nothing", CutoutHintPhase.Idle, hint.ui.value.phase)
        // It did its real job: the mask is seeded, so the first long-press needs no inference.
        cutout.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()
        assertEquals(CutoutPhase.Ready, cutout.state.value.phase)
        assertEquals(SubjectCutoutSource.Automatic, cutout.state.value.cutout!!.source)
    }

    @Test
    fun aColdMaskIsComputedExactlyOnceAndGlowsAtTheCue() = runTest {
        val repo = FakeRepo()
        val cached = mask()
        val gateway = FakeGateway(resultFor(cached, 1))
        val clock = Clock()
        val controller = controller(repo, gateway, clock)
        controller.onViewerEnter()

        val item = SampleMedia.photo(1, takenMillis = 0)
        controller.onSettled(item)
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(
            "nothing moves before the cue",
            CutoutHintPhase.Idle,
            controller.ui.value.phase,
        )

        advanceTimeBy(200)
        runCurrent()
        assertEquals(1, gateway.allCalls)
        assertEquals(CutoutHintPhase.Glowing, controller.ui.value.phase)
        assertTrue("the mask is cached for the gesture", repo.caches.isNotEmpty())
    }

    @Test
    fun aMaskThatArrivesAfterTwoSecondsIsCachedButNeverGlows() = runTest {
        val repo = FakeRepo()
        val cached = mask()
        val gateway = FakeGateway(resultFor(cached, 1)).also { it.delayMs = 2_100 }
        val clock = Clock()
        val controller = controller(repo, gateway, clock)
        controller.onViewerEnter()

        val item = SampleMedia.photo(1, takenMillis = 0)
        controller.onSettled(item)
        advanceTimeBy(1_300)
        runCurrent()
        assertEquals(CutoutHintPhase.Idle, controller.ui.value.phase)

        advanceTimeBy(1_600)
        runCurrent()
        assertEquals(1, gateway.allCalls)
        assertTrue("a late mask is still cached", repo.caches.isNotEmpty())
        assertFalse(controller.ui.value.phase == CutoutHintPhase.Glowing)
    }

    @Test
    fun aPointerOutsideTheContourExitsImmediately() = runTest {
        val repo = FakeRepo()
        repo.cacheMask(mask())
        val gateway = FakeGateway(resultFor(null, 1))
        val controller = controller(repo, gateway, Clock())
        controller.onViewerEnter()
        val item = SampleMedia.photo(1, takenMillis = 0)
        controller.onSettled(item)
        advanceTimeBy(1_250)
        runCurrent()
        assertEquals(CutoutHintPhase.Glowing, controller.ui.value.phase)

        controller.onPointerDown(NormPoint(0.01f, 0.01f))
        assertEquals(CutoutHintPhase.Idle, controller.ui.value.phase)
    }

    @Test
    fun aLongPressInsideCrossFadesToTheReadyEdge() = runTest {
        val repo = FakeRepo()
        repo.cacheMask(mask())
        val gateway = FakeGateway(resultFor(null, 1))
        val controller = controller(repo, gateway, Clock())
        controller.onViewerEnter()
        val item = SampleMedia.photo(1, takenMillis = 0)
        controller.onSettled(item)
        advanceTimeBy(1_250)
        runCurrent()

        controller.onPointerDown(NormPoint(0.5f, 0.5f))
        assertEquals(
            "a press inside holds the glow",
            CutoutHintPhase.Glowing,
            controller.ui.value.phase,
        )
        assertTrue(controller.pressInside(NormPoint(0.5f, 0.5f)))
        assertTrue(controller.ui.value.crossFade)
    }

    @Test
    fun aPhotoThatAlreadyGlowedNeverComputesAgain() = runTest {
        val repo = FakeRepo()
        repo.rows["1:1"] = HintRecord(glowedAt = 1, verdict = "glow")
        val gateway = FakeGateway(resultFor(mask(), 1))
        val controller = controller(repo, gateway, Clock())
        controller.onViewerEnter()
        controller.onSettled(SampleMedia.photo(1, takenMillis = 0))
        advanceTimeBy(2_500)
        runCurrent()

        assertEquals(0, gateway.allCalls)
        assertEquals(CutoutHintPhase.Idle, controller.ui.value.phase)
    }

    @Test
    fun aSilentVerdictIsTerminalForThisRevision() = runTest {
        val repo = FakeRepo()
        repo.rows["1:1"] = HintRecord(glowedAt = null, verdict = "silent:BelowGlowBand")
        val gateway = FakeGateway(resultFor(mask(), 1))
        val controller = controller(repo, gateway, Clock())
        controller.onViewerEnter()
        controller.onSettled(SampleMedia.photo(1, takenMillis = 0))
        advanceTimeBy(2_500)
        runCurrent()

        assertEquals(0, gateway.allCalls)
        assertEquals(CutoutHintPhase.Idle, controller.ui.value.phase)
    }

    @Test
    fun aRetiredHintNeverComputes() = runTest {
        val repo = FakeRepo().also { it.retired = true }
        val gateway = FakeGateway(resultFor(mask(), 1))
        val controller = controller(repo, gateway, Clock())
        controller.onViewerEnter()
        controller.onSettled(SampleMedia.photo(1, takenMillis = 0))
        advanceTimeBy(2_500)
        runCurrent()

        assertEquals(0, gateway.allCalls)
    }

    @Test
    fun refusedResidencyNeverLoadsTheMatte() = runTest {
        val repo = FakeRepo()
        val gateway = FakeGateway(resultFor(mask(), 1)).also { it.admits = false }
        val controller = controller(repo, gateway, Clock())
        controller.onViewerEnter()
        controller.onSettled(SampleMedia.photo(1, takenMillis = 0))
        advanceTimeBy(2_500)
        runCurrent()

        assertEquals(0, gateway.allCalls)
        assertEquals(CutoutHintPhase.Idle, controller.ui.value.phase)
    }

    @Test
    fun theFlagIsOffByDefaultAndThenNothingHappens() = runTest {
        val repo = FakeRepo()
        val gateway = FakeGateway(resultFor(mask(), 1))
        val controller = controller(repo, gateway, Clock(), enabled = false)
        controller.onViewerEnter()
        controller.onSettled(SampleMedia.photo(1, takenMillis = 0))
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals(0, gateway.allCalls)
        assertEquals(CutoutHintPhase.Idle, controller.ui.value.phase)
        assertTrue(repo.audits.isEmpty())
    }

    @Test
    fun theSessionGlowsAtMostThreeTimesAndNeverTwiceInTwentySeconds() = runTest {
        val repo = FakeRepo()
        val clock = Clock()
        val gateway = FakeGateway(resultFor(null, 1))
        val controller = controller(repo, gateway, clock)
        controller.onViewerEnter()

        var glows = 0
        for (id in 1L..4L) {
            repo.cacheMask(mask(id = MediaId(id)))
            controller.onSettled(SampleMedia.photo(id, takenMillis = id * 60_000))
            advanceTimeBy(1_300)
            runCurrent()
            if (controller.ui.value.phase == CutoutHintPhase.Glowing) {
                glows++
                controller.onPassComplete()
            }
            // The viewer session's own pacing: twenty seconds between cues.
            clock.now += 20_000
            advanceTimeBy(20_000)
            runCurrent()
        }
        assertEquals(3, glows)
    }

    @Test
    fun threeIgnoredGlowsDemandTheTighterBand() = runTest {
        val repo = FakeRepo()
        val clock = Clock()
        val gateway = FakeGateway(resultFor(null, 1))
        val controller = controller(repo, gateway, clock)
        controller.onViewerEnter()

        // Loose-band mask (area 0.36) is ignored three times.
        for (id in 1L..3L) {
            repo.cacheMask(mask(id = MediaId(id)))
            controller.onSettled(SampleMedia.photo(id, takenMillis = id * 60_000))
            advanceTimeBy(1_300)
            runCurrent()
            assertEquals(CutoutHintPhase.Glowing, controller.ui.value.phase)
            controller.onPassComplete()
            clock.now += 20_000
            advanceTimeBy(20_000)
            runCurrent()
        }

        // A fourth loose band is refused...
        repo.cacheMask(mask(id = MediaId(4)))
        controller.onSettled(SampleMedia.photo(4, takenMillis = 240_000))
        advanceTimeBy(1_300)
        runCurrent()
        assertFalse(controller.ui.value.phase == CutoutHintPhase.Glowing)

        // ...but a tight one (area 0.16, bbox 0.4) earns the one remaining glow.
        clock.now += 20_000
        advanceTimeBy(20_000)
        runCurrent()
        repo.cacheMask(mask(id = MediaId(5), size = 16))
        controller.onSettled(SampleMedia.photo(5, takenMillis = 300_000))
        advanceTimeBy(1_300)
        runCurrent()
        assertEquals(CutoutHintPhase.Glowing, controller.ui.value.phase)
    }

    @Test
    fun aTouchDuringComputeCancelsTheCue() = runTest {
        val repo = FakeRepo()
        val gateway = FakeGateway(resultFor(mask(), 1)).also { it.delayMs = 500 }
        val controller = controller(repo, gateway, Clock())
        controller.onViewerEnter()
        val item = SampleMedia.photo(1, takenMillis = 0)
        controller.onSettled(item)
        advanceTimeBy(800)
        runCurrent()
        assertEquals(1, gateway.allCalls)
        // The mask is in flight and nothing is drawn.
        assertEquals(CutoutHintPhase.Idle, controller.ui.value.phase)

        controller.onPointerDown(NormPoint(0.01f, 0.01f))
        advanceTimeBy(2_000)
        runCurrent()
        assertFalse(controller.ui.value.phase == CutoutHintPhase.Glowing)
    }

    @Test
    fun aMaskThatLandsBeforeTwoSecondsGlowsOnArrival() = runTest {
        val repo = FakeRepo()
        val gateway = FakeGateway(resultFor(mask(), 1)).also { it.delayMs = 900 }
        val controller = controller(repo, gateway, Clock())
        controller.onViewerEnter()
        controller.onSettled(SampleMedia.photo(1, takenMillis = 0))
        advanceTimeBy(1_600)
        runCurrent()
        // Past the 1.2 s cue, before the 2.0 s cutoff: the glow appears when it has something true.
        assertEquals(CutoutHintPhase.Glowing, controller.ui.value.phase)
    }

    @Test
    fun aScreenshotIsVetoedBeforeInferenceAndRecordedSilent() = runTest {
        val repo =
            FakeRepo().also {
                it.facts = HintFacts(video = false, document = false, screenshot = true, 1080, 2400)
            }
        val gateway = FakeGateway(resultFor(mask(), 1))
        val controller = controller(repo, gateway, Clock())
        controller.onViewerEnter()
        val item = SampleMedia.photo(1, takenMillis = 0)
        controller.onSettled(item)
        advanceTimeBy(500)
        runCurrent()

        assertEquals(0, gateway.allCalls)
        assertEquals("silent:Screenshot", repo.rows["${item.id.value}:${item.revision}"]?.verdict)
        assertTrue(repo.audits.single().endsWith(":veto"))
    }
}
