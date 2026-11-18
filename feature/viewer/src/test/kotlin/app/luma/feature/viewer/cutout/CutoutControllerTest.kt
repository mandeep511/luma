package app.luma.feature.viewer.cutout

import app.luma.core.data.ml.CutoutAvailability
import app.luma.core.data.ml.SubjectCutoutFailure
import app.luma.core.data.ml.SubjectCutoutResult
import app.luma.core.data.ml.SubjectCutoutSource
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
import app.luma.feature.viewer.fake.SampleMedia
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CutoutControllerTest {
    private fun alphaMask(side: Int = 40): ByteArray =
        ByteArray(side * side) { i ->
            val x = i % side
            val y = i / side
            if (x in 8 until 32 && y in 8 until 32) 255.toByte() else 0
        }

    private fun ok(
        item: MediaItem,
        calibrated: Boolean = false,
        score: Float = 0.4f,
        source: SubjectCutoutSource = SubjectCutoutSource.Point,
    ): SubjectCutoutResult.Ok =
        SubjectCutoutResult.Ok(
            mediaId = item.id,
            revision = item.revision,
            width = 40,
            height = 40,
            alpha = alphaMask(),
            bbox = NormBox(0.2f, 0.2f, 0.8f, 0.8f),
            contour = floatArrayOf(0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f),
            coverage = 0.36f,
            score = score,
            calibrated = calibrated,
            source = source,
        )

    private fun automaticCutout(item: MediaItem): Cutout =
        Cutout(
            mediaId = item.id,
            revision = item.revision,
            alpha = alphaMask(),
            maskWidth = 40,
            maskHeight = 40,
            bbox = NormBox(0.2f, 0.2f, 0.8f, 0.8f),
            coverage = 0.36f,
            score = 0f,
            calibrated = false,
            source = SubjectCutoutSource.Automatic,
            contour = floatArrayOf(0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f),
        )

    private class FakeGateway : UnavailableMlGateway() {
        var pointCalls = 0
        var allCalls = 0
        var next: SubjectCutoutResult = SubjectCutoutResult.Failure(SubjectCutoutFailure.NoSubject)
        var lastPoint: NormPoint? = null
        var availability: CutoutAvailability = CutoutAvailability.Ready
        var pointDelayMs = 0L

        override suspend fun cutoutAvailability(): CutoutAvailability = availability

        override suspend fun segmentSubject(
            mediaId: MediaId,
            point: NormPoint?,
            supersedeKey: String?,
        ): SubjectCutoutResult {
            pointCalls++
            lastPoint = point
            if (pointDelayMs > 0) kotlinx.coroutines.delay(pointDelayMs)
            return next
        }

        override suspend fun segmentAll(mediaId: MediaId): SubjectCutoutResult {
            allCalls++
            return next
        }
    }

    @Test
    fun pointRequestLandsReadyAndTicksOnce() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        gateway.next = ok(item)
        val controller = CutoutController(gateway, backgroundScope)
        var ticks = 0
        controller.onDetected = { ticks++ }

        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()

        assertEquals(CutoutPhase.Ready, controller.state.value.phase)
        assertEquals(1, ticks)
        assertEquals(NormPoint(0.5f, 0.5f), gateway.lastPoint)
        assertTrue(controller.state.value.cutout!!.contour.isNotEmpty())
    }

    @Test
    fun cachedMaskAnswersASecondTapAtTheSamePointWithoutInference() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        gateway.next = ok(item)
        val controller = CutoutController(gateway, backgroundScope)

        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()
        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()

        assertEquals(1, gateway.pointCalls)
        assertEquals(CutoutPhase.Ready, controller.state.value.phase)
    }

    @Test
    fun theHintMaskIsReusedByAPressWithZeroInference() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        val controller = CutoutController(gateway, backgroundScope)
        controller.seed(automaticCutout(item))

        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()

        assertEquals(0, gateway.pointCalls)
        assertEquals(0, gateway.allCalls)
        assertEquals(CutoutPhase.Ready, controller.state.value.phase)
        assertEquals(SubjectCutoutSource.Automatic, controller.state.value.cutout!!.source)
    }

    @Test
    fun aPressOutsideTheSeededMaskFallsThroughToThePointPath() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        gateway.next = ok(item)
        val controller = CutoutController(gateway, backgroundScope)
        controller.seed(automaticCutout(item))

        controller.request(item, NormPoint(0.02f, 0.02f))
        runCurrent()

        assertEquals(1, gateway.pointCalls)
        assertEquals(CutoutPhase.Ready, controller.state.value.phase)
    }

    @Test
    fun aMaskFromAnotherPhotoIsNeverReused() = runTest {
        val gateway = FakeGateway()
        val first = SampleMedia.photo(1)
        val second = SampleMedia.photo(2)
        gateway.next = ok(first)
        val controller = CutoutController(gateway, backgroundScope)
        controller.request(first, NormPoint(0.5f, 0.5f))
        runCurrent()

        gateway.next = ok(second)
        controller.request(second, NormPoint(0.5f, 0.5f))
        runCurrent()

        assertEquals(2, gateway.pointCalls)
        assertEquals(second.id, controller.state.value.cutout!!.mediaId)
    }

    @Test
    fun failureIsTypedAndDismissClears() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        gateway.next = SubjectCutoutResult.Failure(SubjectCutoutFailure.ModelMissing)
        val controller = CutoutController(gateway, backgroundScope)

        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()
        assertEquals(CutoutPhase.Failed, controller.state.value.phase)
        assertEquals(SubjectCutoutFailure.ModelMissing, controller.state.value.failure)

        controller.dismiss()
        assertEquals(CutoutPhase.Idle, controller.state.value.phase)
    }

    @Test
    fun videoFailsWithoutCallingTheRuntime() = runTest {
        val gateway = FakeGateway()
        val controller = CutoutController(gateway, backgroundScope)
        controller.request(SampleMedia.video(3), NormPoint(0.5f, 0.5f))
        runCurrent()
        assertEquals(SubjectCutoutFailure.Video, controller.state.value.failure)
        assertEquals(0, gateway.pointCalls)
    }

    @Test
    fun aWarmPhoneIsRefusedBeforeAnyWorkIsQueued() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        gateway.availability = CutoutAvailability.TooWarm
        val controller = CutoutController(gateway, backgroundScope)

        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()

        assertEquals(CutoutPhase.Waiting, controller.state.value.phase)
        assertEquals(CutoutAvailability.TooWarm, controller.state.value.availability)
        assertEquals("nothing was inferred", 0, gateway.pointCalls)
        assertTrue(controller.state.value.cutout == null)
    }

    @Test
    fun aLowBatteryIsRefusedWithItsOwnCalmReason() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        gateway.availability = CutoutAvailability.BatteryLow(percent = 18, floorPercent = 50)
        val controller = CutoutController(gateway, backgroundScope)

        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()

        assertEquals(CutoutPhase.Waiting, controller.state.value.phase)
        assertEquals(
            CutoutAvailability.BatteryLow(18, 50),
            controller.state.value.availability,
        )
        assertEquals(0, gateway.pointCalls)
    }

    @Test
    fun aRuntimeThrottleIsACalmWaitNotAFailure() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        gateway.next = SubjectCutoutResult.Failure(SubjectCutoutFailure.Throttled)
        val controller = CutoutController(gateway, backgroundScope)

        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()

        assertEquals(CutoutPhase.Waiting, controller.state.value.phase)
        assertEquals(CutoutAvailability.Busy, controller.state.value.availability)
        assertTrue(controller.state.value.failure == null)
    }

    @Test
    fun aMissingModelIsTheNamedFailureBeforeAnyRuntimeRoundtrip() = runTest {
        // The ormbg incident: with the pack absent, the gesture must say *that* — before a slow
        // runtime can mislabel it as contention or a cancelled job.
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        gateway.availability = CutoutAvailability.ModelMissing
        val controller = CutoutController(gateway, backgroundScope)

        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()

        assertEquals(CutoutPhase.Failed, controller.state.value.phase)
        assertEquals(SubjectCutoutFailure.ModelMissing, controller.state.value.failure)
        assertEquals("nothing was inferred", 0, gateway.pointCalls)
        assertTrue(controller.state.value.cutout == null)
    }

    @Test
    fun releasingBeforeTheRevealCommitsDropsTheRequest() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        gateway.pointDelayMs = 1_000
        val controller = CutoutController(gateway, backgroundScope)

        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()
        assertEquals(CutoutPhase.Working, controller.state.value.phase)

        controller.cancelWorking()
        assertEquals(CutoutPhase.Idle, controller.state.value.phase)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(CutoutPhase.Idle, controller.state.value.phase)
    }

    @Test
    fun aSeededMaskAnswersTheHintPreflight() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        val controller = CutoutController(gateway, backgroundScope)
        controller.seed(automaticCutout(item))

        assertTrue(controller.pressWouldProduce(item.id, item.revision, NormPoint(0.5f, 0.5f)))
        assertTrue(!controller.pressWouldProduce(item.id, item.revision, NormPoint(0.02f, 0.02f)))
    }
}
