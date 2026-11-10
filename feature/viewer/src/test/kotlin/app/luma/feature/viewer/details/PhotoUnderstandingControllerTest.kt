package app.luma.feature.viewer.details

import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.RuntimeSnapshot
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.ml.UnderstandImageResult
import app.luma.core.model.IndexingPhase
import app.luma.core.model.MediaId
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.core.preferences.SourceSettingsStore
import app.luma.feature.viewer.NoticeKind
import app.luma.feature.viewer.ViewerNotice
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhotoUnderstandingControllerTest {
    private val a = MediaId(41)
    private val b = MediaId(42)

    @Test
    fun acceptedStaysQueuedUntilTheCatalogCommitsTheIdentity() = runTest {
        val h = harness()
        try {
            h.controller.onCurrentPhoto(a)
            h.controller.understandNow(a)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.Queued, h.status(a))
            assertEquals(listOf(a), h.ml.understandCalls)

            h.ml.runtimeState.value = RuntimeSnapshot.Idle.copy(phase = IndexingPhase.Running)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.Working, h.status(a))
            assertTrue(h.notices.isEmpty())

            h.ml.markIndexed(a)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.Done, h.status(a))
            assertEquals(listOf(NoticeKind.Understood), h.notices.map { it.kind })
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun switchingPhotoStopsTheOldObservationAndDropsItsInFlightState() = runTest {
        val h = harness()
        try {
            h.controller.onCurrentPhoto(a)
            h.controller.understandNow(a)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.Queued, h.status(a))

            h.controller.onCurrentPhoto(b)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.Idle, h.status(a))
            assertEquals(PhotoUnderstanding.Idle, h.status(b))

            h.ml.markIndexed(a)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.Idle, h.status(a))
            assertTrue(h.notices.none { it.kind == NoticeKind.Understood })
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun consentOffIsNeedsConsentAndOffersSetup() = runTest {
        val h = harness(result = UnderstandImageResult.ConsentOff)
        try {
            h.controller.onCurrentPhoto(a)
            h.controller.understandNow(a)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.NeedsConsent, h.status(a))
            assertEquals(listOf(NoticeKind.NeedsConsent), h.notices.map { it.kind })
            assertEquals(listOf(a), h.ml.understandCalls)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun missingModelIsNeedsModelAndOffersSetup() = runTest {
        val h = harness(result = UnderstandImageResult.ModelMissing)
        try {
            h.controller.onCurrentPhoto(a)
            h.controller.understandNow(a)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.NeedsModel, h.status(a))
            assertEquals(listOf(NoticeKind.NeedsModel), h.notices.map { it.kind })
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun runtimeUnavailableIsFailedNotDone() = runTest {
        val h = harness(result = UnderstandImageResult.RuntimeUnavailable)
        try {
            h.controller.onCurrentPhoto(a)
            h.controller.understandNow(a)
            advanceUntilIdle()
            assertEquals(
                PhotoUnderstanding.Failed(UnderstandFailure.RuntimeUnavailable),
                h.status(a),
            )
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun revokingConsentStopsTheQueuedObservation() = runTest {
        val h = harness()
        try {
            h.controller.onCurrentPhoto(a)
            h.controller.understandNow(a)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.Queued, h.status(a))

            h.store.set(SettingKeys.AiUnderstandEnabled, false)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.NeedsConsent, h.status(a))

            h.ml.markIndexed(a)
            advanceUntilIdle()
            assertEquals(PhotoUnderstanding.NeedsConsent, h.status(a))
            assertTrue(h.notices.none { it.kind == NoticeKind.Understood })
        } finally {
            h.scope.cancel()
        }
    }

    private fun TestScope.harness(
        enabled: Boolean = true,
        result: UnderstandImageResult = UnderstandImageResult.Accepted,
    ): Harness {
        val scope =
            CoroutineScope(
                StandardTestDispatcher(testScheduler) +
                    SupervisorJob(backgroundScope.coroutineContext[Job])
            )
        val source =
            InMemorySettingsSource(
                mapOf(SettingKeys.AiUnderstandEnabled.id to enabled.toString())
            )
        val store = SourceSettingsStore(source, scope)
        val ml = FakeMl(result)
        val notices = ArrayList<ViewerNotice>()
        val controller = PhotoUnderstandingController(ml, store, scope) { notices += it }
        return Harness(scope, store, ml, controller, notices)
    }

    private class Harness(
        val scope: CoroutineScope,
        val store: SettingsStore,
        val ml: FakeMl,
        val controller: PhotoUnderstandingController,
        val notices: List<ViewerNotice>,
    ) {
        fun status(id: MediaId): PhotoUnderstanding = controller.status(id).value
    }

    private class FakeMl(
        private val result: UnderstandImageResult,
    ) : MlGateway by UnavailableMlGateway() {
        val understandCalls = ArrayList<MediaId>()
        val runtimeState = MutableStateFlow(RuntimeSnapshot.Idle)
        private val indexed = ConcurrentHashMap<Long, MutableStateFlow<Boolean>>()

        override suspend fun understandImage(mediaId: MediaId): UnderstandImageResult {
            understandCalls += mediaId
            return result
        }

        override fun observeImageIndexed(mediaId: MediaId): Flow<Boolean> =
            indexed.getOrPut(mediaId.value) { MutableStateFlow(false) }

        override val runtime: Flow<RuntimeSnapshot> = runtimeState

        fun markIndexed(mediaId: MediaId) {
            indexed.getOrPut(mediaId.value) { MutableStateFlow(false) }.value = true
        }
    }
}
