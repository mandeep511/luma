package app.luma.feature.viewer.cutout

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

    private class FakeGateway : UnavailableMlGateway() {
        var pointCalls = 0
        var allCalls = 0
        var next: SubjectCutoutResult = SubjectCutoutResult.Failure(SubjectCutoutFailure.NoSubject)
        var lastPoint: NormPoint? = null

        override suspend fun segmentSubject(
            mediaId: MediaId,
            point: NormPoint?,
            supersedeKey: String?,
        ): SubjectCutoutResult {
            pointCalls++
            lastPoint = point
            return next
        }

        override suspend fun segmentAll(mediaId: MediaId): SubjectCutoutResult {
            allCalls++
            return next
        }
    }

    private fun store(scope: kotlinx.coroutines.CoroutineScope, enabled: Boolean = true) =
        SourceSettingsStore(
            InMemorySettingsSource(mapOf(SettingKeys.AiObjectActions.id to enabled.toString())),
            scope,
        )

    @Test
    fun pointRequestLandsReadyAndTicksOnce() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        gateway.next = ok(item)
        val controller = CutoutController(gateway, store(backgroundScope), backgroundScope)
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
        val controller = CutoutController(gateway, store(backgroundScope), backgroundScope)

        controller.request(item, NormPoint(0.5f, 0.5f))
        runCurrent()
        controller.request(item, NormPoint(0.5f, 0.5f))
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
        val controller = CutoutController(gateway, store(backgroundScope), backgroundScope)
        controller.request(first, NormPoint(0.5f, 0.5f))
        runCurrent()

        controller.onSettled(second)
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
        val controller = CutoutController(gateway, store(backgroundScope), backgroundScope)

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
        val controller = CutoutController(gateway, store(backgroundScope), backgroundScope)
        controller.request(SampleMedia.video(3), NormPoint(0.5f, 0.5f))
        runCurrent()
        assertEquals(SubjectCutoutFailure.Video, controller.state.value.failure)
        assertEquals(0, gateway.pointCalls)
    }

    @Test
    fun uncalibratedOrLowScoreNeverSuggests() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        val controller = CutoutController(gateway, store(backgroundScope), backgroundScope)
        runCurrent()
        controller.suggestionsAllowed = true

        gateway.next = ok(item, calibrated = false, score = 1f)
        controller.onSettled(item)
        advanceTimeBy(1_300)
        runCurrent()
        assertEquals(CutoutPhase.Idle, controller.state.value.phase)

        val second = SampleMedia.photo(7)
        controller.onSettled(second)
        gateway.next = ok(second, calibrated = true, score = 0.5f)
        advanceTimeBy(1_300)
        runCurrent()
        assertEquals(CutoutPhase.Idle, controller.state.value.phase)
    }

    @Test
    fun calibratedHighConfidenceSuggestsOnceThenExpires() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        val controller = CutoutController(gateway, store(backgroundScope), backgroundScope)
        runCurrent()
        controller.suggestionsAllowed = true
        gateway.next =
            ok(item, calibrated = true, score = 0.94f, source = SubjectCutoutSource.Automatic)

        controller.onSettled(item)
        advanceTimeBy(1_300)
        runCurrent()
        assertEquals(CutoutPhase.Suggestion, controller.state.value.phase)
        assertEquals(1, gateway.allCalls)

        // A second settle is a no-op for this photo.
        controller.onSettled(item)
        advanceTimeBy(1_300)
        runCurrent()
        assertEquals(1, gateway.allCalls)

        // Six seconds after it appeared, the suggestion leaves without lifting anything.
        advanceTimeBy(6_100)
        runCurrent()
        assertEquals(CutoutPhase.Idle, controller.state.value.phase)
    }

    @Test
    fun liftPromotesTheOfferedMaskWithoutAnotherInference() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        val controller = CutoutController(gateway, store(backgroundScope), backgroundScope)
        runCurrent()
        controller.suggestionsAllowed = true
        gateway.next =
            ok(item, calibrated = true, score = 0.96f, source = SubjectCutoutSource.Automatic)
        controller.onSettled(item)
        advanceTimeBy(1_300)
        runCurrent()

        controller.liftSuggestion()
        assertEquals(CutoutPhase.Ready, controller.state.value.phase)
        assertEquals(1, gateway.allCalls)
    }

    @Test
    fun settingsOptOutStopsSuggestions() = runTest {
        val gateway = FakeGateway()
        val item = SampleMedia.photo(1)
        val controller =
            CutoutController(gateway, store(backgroundScope, enabled = false), backgroundScope)
        runCurrent()
        controller.suggestionsAllowed = true
        gateway.next = ok(item, calibrated = true, score = 0.99f)
        controller.onSettled(item)
        advanceTimeBy(1_300)
        runCurrent()
        assertEquals(CutoutPhase.Idle, controller.state.value.phase)
        assertEquals(0, gateway.allCalls)
    }
}
