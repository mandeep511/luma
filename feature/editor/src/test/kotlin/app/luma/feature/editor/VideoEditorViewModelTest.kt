package app.luma.feature.editor

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.ExportEvent
import app.luma.core.model.ExportedCopy
import app.luma.core.model.MediaId
import app.luma.core.model.Progress
import app.luma.feature.editor.video.VideoContainer
import app.luma.feature.editor.video.VideoEditDraft
import app.luma.feature.editor.video.VideoEditorDraftStore
import app.luma.feature.editor.video.VideoEditorSource
import app.luma.feature.editor.video.VideoExportRequest
import app.luma.feature.editor.video.VideoExporter
import app.luma.feature.editor.video.VideoMomentAnalyzer
import app.luma.feature.editor.video.VideoMomentResult
import app.luma.feature.editor.video.VideoMomentSuggestion
import app.luma.feature.editor.video.VideoSourceInfo
import app.luma.feature.editor.video.VideoTrimPlan
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoEditorViewModelTest {
    private val info =
        VideoSourceInfo(
            id = MediaId(1),
            uri = "content://test/1",
            displayName = "clip.mp4",
            mimeType = "video/mp4",
            durationMs = 30_000L,
            widthPx = 1920,
            heightPx = 1080,
            rotationDegrees = 0,
            frameStepMs = 33L,
            hasAudio = true,
            relativePath = "DCIM/Camera/",
            dateTakenMillis = null,
            fingerprint = "fp:1",
        )
    private val drafts = FakeVideoDrafts()
    private val exporter = FakeVideoExporter()
    private val analyzer = FakeMomentAnalyzer()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(
        sourceInfo: VideoSourceInfo = info,
        frameExport: app.luma.feature.editor.video.VideoFrameExport =
            object : app.luma.feature.editor.video.VideoFrameExport {
                override suspend fun save(
                    id: MediaId,
                    positionMs: Long,
                    rotationDelta: Int,
                ) = app.luma.core.common.Outcome.Failure(app.luma.core.common.LumaError.NotFound)
            },
    ) =
        VideoEditorViewModel(
            source = FakeVideoSource(sourceInfo),
            drafts = drafts,
            exporter = exporter,
            frameExport = frameExport,
            analyzer = analyzer,
        )

    @Test
    fun silentMainClipDoesNotUnmuteImportedSoundOnRestore() = runTest {
        val clip = app.luma.feature.editor.video.ReelClip("content://second", "Second", 3000L, true)
        val treatment =
            app.luma.feature.editor.video.VideoTreatment(
                reel = app.luma.feature.editor.video.Reel(clips = listOf(clip))
            )
        drafts.saved[1L] =
            VideoEditDraft(
                fingerprint = info.fingerprint,
                startMs = 0,
                endMs = 5000,
                muted = true,
                treatment = treatment,
            )
        val vm = vm(sourceInfo = info.copy(hasAudio = false))
        vm.open(info.id)
        advanceUntilIdle()
        val edit = (vm.ui as VideoEditorUi.Ready).session.edit
        assertTrue(edit.muted)
        assertFalse(edit.treatment.reel.clipAudio(false, edit.muted))
    }

    @Test
    fun openRestoresAValidDraftAndExposesIt() = runTest {
        drafts.saved[1L] =
            VideoEditDraft(fingerprint = "fp:1", startMs = 4_000L, endMs = 12_000L, muted = true)
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        val ready = vm.ui as VideoEditorUi.Ready
        assertTrue(ready.restoredDraft)
        assertEquals(4_000L, ready.session.edit.startMs)
        assertEquals(12_000L, ready.session.edit.endMs)
        assertTrue(ready.session.edit.muted)
    }

    @Test
    fun aDraftFromDifferentBytesIsIgnored() = runTest {
        drafts.saved[1L] =
            VideoEditDraft(fingerprint = "other", startMs = 4_000L, endMs = 12_000L, muted = true)
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        val ready = vm.ui as VideoEditorUi.Ready
        assertFalse(ready.restoredDraft)
        assertTrue(ready.session.edit.isFullClip)
    }

    @Test
    fun muteCommitIsPersistedOffTheGesturePath() = runTest {
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        val ready = vm.ui as VideoEditorUi.Ready
        ready.session.setMuted(true)
        advanceTimeBy(300)
        runCurrent()
        assertEquals(true, drafts.saved[1L]?.muted)
    }

    @Test
    fun cancelExportStopsTheCollectorAndReturnsToIdle() = runTest {
        exporter.exportFlow = flow {
            emit(ExportEvent.Running(Progress(10, 100)))
            awaitCancellation()
        }
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        vm.exportCopy()
        runCurrent()
        assertTrue(vm.export is VideoExportUi.Running)
        vm.cancelExport()
        advanceUntilIdle()
        assertEquals(VideoExportUi.Idle, vm.export)
        assertTrue(exporter.cancelled)
    }

    @Test
    fun retryWaitsForCancelledCodecCleanup() = runTest {
        val released = kotlinx.coroutines.CompletableDeferred<Unit>()
        var attempts = 0
        exporter.exportFlow = flow {
            attempts++
            try {
                awaitCancellation()
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    released.await()
                }
            }
        }
        val vm = vm()
        vm.open(info.id)
        advanceUntilIdle()
        vm.exportCopy()
        vm.cancelExport()
        vm.exportCopy()
        runCurrent()
        assertEquals(1, attempts)
        released.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, attempts)
        vm.cancelExport()
    }

    @Test
    fun repeatedBackWhileRemovingDraftOnlyExitsOnceAndFailureCanRetry() = runTest {
        val vm = vm()
        vm.open(info.id)
        advanceUntilIdle()
        val session = (vm.ui as VideoEditorUi.Ready).session
        session.setMuted(true)
        advanceUntilIdle()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        drafts.beforeClear = { gate.await() }
        var exits = 0
        repeat(2) { vm.discard { exits++ } }
        assertEquals(0, exits)
        gate.completeExceptionally(java.io.IOException("storage unavailable"))
        advanceUntilIdle()
        assertEquals(0, exits)
        assertTrue(vm.hasUnsavedChanges)
        drafts.beforeClear = {}
        vm.discard { exits++ }
        advanceUntilIdle()
        assertEquals(1, exits)
        assertTrue(drafts.saved.isEmpty())
    }

    @Test
    fun dismissingReceiptDuringCleanupDoesNotReopenIt() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        drafts.beforeClear = { gate.await() }
        exporter.exportFlow = flow {
            emit(
                ExportEvent.Done(
                    ExportedCopy(info.id, "content://test/2", "saved.mp4", 320, 240, 1000L)
                )
            )
        }
        val vm = vm()
        vm.open(info.id)
        advanceUntilIdle()
        val session = (vm.ui as VideoEditorUi.Ready).session
        session.setMuted(true)
        vm.exportCopy()
        runCurrent()
        assertTrue(vm.export is VideoExportUi.Done)
        vm.clearExportResult()
        session.rotateBy(90)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(VideoExportUi.Idle, vm.export)
        assertEquals(90, drafts.saved[1L]?.rotationDelta)
    }

    @Test
    fun exportFailureIsAnHonestTerminalState() = runTest {
        exporter.exportFlow = flow { emit(ExportEvent.Failed(LumaError.NoSpace)) }
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        vm.exportCopy()
        advanceUntilIdle()
        val failed = vm.export as VideoExportUi.Failed
        assertEquals("There isn't enough space on the device.", failed.reason)
    }

    @Test
    fun exportSuccessReportsTheWrittenCopy() = runTest {
        exporter.exportFlow = flow {
            emit(ExportEvent.Running(Progress(50, 100)))
            emit(
                ExportEvent.Done(
                    ExportedCopy(
                        sourceMediaId = MediaId(1),
                        uri = "content://test/out",
                        displayName = "clip-trim.mp4",
                        widthPx = 1920,
                        heightPx = 1080,
                        sizeBytes = 1_000L,
                    )
                )
            )
        }
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        val session = (vm.ui as VideoEditorUi.Ready).session
        session.setMuted(true)
        assertTrue(vm.hasUnsavedChanges)
        vm.exportCopy()
        advanceUntilIdle()
        assertEquals("clip-trim.mp4", (vm.export as VideoExportUi.Done).displayName)
        assertEquals("content://test/out", (vm.export as VideoExportUi.Done).uri)
        assertFalse(vm.hasUnsavedChanges)
        assertFalse(drafts.saved.containsKey(1L))
        vm.cancelExport()
        assertTrue(vm.export is VideoExportUi.Done)
        session.rotateBy(90)
        assertTrue(vm.hasUnsavedChanges)
        advanceUntilIdle()
        assertEquals(90, drafts.saved[1L]?.rotationDelta)
        session.undo()
        advanceUntilIdle()
        assertFalse(vm.hasUnsavedChanges)
        assertFalse(drafts.saved.containsKey(1L))
    }

    @Test
    fun emptyExportFlowReportsFailureInsteadOfRemainingBusy() = runTest {
        exporter.exportFlow = flow {}
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        vm.exportCopy()
        advanceUntilIdle()
        assertTrue(vm.export is VideoExportUi.Failed)
    }

    @Test
    fun planShowsTheMeasuredKeyframeFacts() = runTest {
        exporter.planResult = Outcome.Success(plan())
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        vm.requestPlan()
        advanceUntilIdle()
        assertNotNull(vm.plan)
        assertEquals(600L, vm.plan!!.keyframeShiftMs)
    }

    @Test
    fun aSavedFrameBecomesAReceiptWithItsRealUri() = runTest {
        val saved =
            app.luma.feature.editor.video.SavedFrame(
                uri = android.net.Uri.parse("content://test/frame"),
                displayName = "clip-frame.jpg",
                widthPx = 1920,
                heightPx = 1080,
            )
        val vm =
            vm(
                frameExport =
                    object : app.luma.feature.editor.video.VideoFrameExport {
                        override suspend fun save(
                            id: MediaId,
                            positionMs: Long,
                            rotationDelta: Int,
                        ) = Outcome.Success(saved)
                    }
            )
        vm.open(MediaId(1))
        advanceUntilIdle()
        vm.saveFrame(1_500L)
        advanceUntilIdle()
        assertEquals(saved, vm.frameSaved)
        assertNull(vm.frameError)
        vm.dismissFrameReceipt()
        assertNull(vm.frameSaved)
    }

    @Test
    fun aFailedFrameSaveStaysInTheFrameToolWithARetryableError() = runTest {
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        vm.saveFrame(1_500L)
        advanceUntilIdle()
        assertNull(vm.frameSaved)
        assertTrue(vm.frameError!!.contains("no longer there"))
    }

    @Test
    fun frameSaveWaitsForCancelledAnalysisToReleaseTheDecoder() = runTest {
        val release = CompletableDeferred<Unit>()
        analyzer.beforeResult = { withContext(NonCancellable) { release.await() } }
        val vm = vm()
        vm.open(MediaId(1))
        vm.requestSuggestion()
        runCurrent()
        vm.saveFrame(500L)
        runCurrent()
        assertTrue(vm.frameSaving)
        assertNull(vm.frameError)
        release.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.frameSaving)
        assertNotNull(vm.frameError)
        assertNull(vm.suggestion)
    }

    @Test
    fun previousClipFrameFailureCannotReplaceNewClipState() = runTest {
        val release = CompletableDeferred<Unit>()
        val vm = vm(
            frameExport = object : app.luma.feature.editor.video.VideoFrameExport {
                override suspend fun save(id: MediaId, positionMs: Long, rotationDelta: Int) =
                    withContext(NonCancellable) {
                        release.await()
                        Outcome.Failure(LumaError.NotFound)
                    }
            }
        )
        vm.open(MediaId(1))
        vm.saveFrame(500L)
        runCurrent()
        vm.open(MediaId(2))
        release.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.frameSaving)
        assertNull(vm.frameError)
        assertNull(vm.frameSaved)
    }

    @Test
    fun suggestionIsOnlyReportedWhenTheAnalyzerFindsOne() = runTest {
        analyzer.result =
            VideoMomentResult.Found(
                VideoMomentSuggestion(6_000L, 12_000L, motionScore = 0.2f, sampledFrames = 20)
            )
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        vm.requestSuggestion()
        advanceUntilIdle()
        assertTrue(vm.suggestion is VideoMomentResult.Found)
    }

    @Test
    fun discardClearsTheDraftAndLeaves() = runTest {
        drafts.saved[1L] =
            VideoEditDraft(fingerprint = "fp:1", startMs = 4_000L, endMs = 12_000L, muted = true)
        val vm = vm()
        vm.open(MediaId(1))
        advanceUntilIdle()
        var exited = false
        vm.discard { exited = true }
        advanceUntilIdle()
        assertTrue(exited)
        assertFalse(drafts.saved.containsKey(1L))
    }

    private fun plan() =
        VideoTrimPlan(
            sourceId = MediaId(1),
            requestedStartMs = 10_000L,
            requestedEndMs = 20_000L,
            actualStartMs = 9_400L,
            endMs = 20_000L,
            container = VideoContainer.Mp4,
            displayName = "clip-trim.mp4",
            hasAudio = true,
            audioIncluded = true,
            estimatedBytes = 1_000_000L,
            rotationDegrees = 0,
            widthPx = 1920,
            heightPx = 1080,
        )
}

private class FakeVideoSource(private val info: VideoSourceInfo) : VideoEditorSource {
    override suspend fun info(id: MediaId): VideoSourceInfo? = info.takeIf { it.id == id }

    override suspend fun filmstrip(
        info: VideoSourceInfo,
        count: Int,
        widthPx: Int,
        heightPx: Int,
    ) = emptyList<android.graphics.Bitmap?>()
}

private class FakeVideoDrafts : VideoEditorDraftStore {
    var beforeClear: suspend () -> Unit = {}
    val saved = HashMap<Long, VideoEditDraft>()

    override suspend fun load(id: MediaId): VideoEditDraft? = saved[id.value]

    override suspend fun save(id: MediaId, draft: VideoEditDraft) {
        saved[id.value] = draft
    }

    override suspend fun clear(id: MediaId) {
        beforeClear()
        saved.remove(id.value)
    }
}

private class FakeVideoExporter : VideoExporter {
    var planResult: Outcome<VideoTrimPlan> = Outcome.Failure(LumaError.Io("not configured"))
    var exportFlow: Flow<ExportEvent> = flow { awaitCancellation() }
    var cancelled = false

    override suspend fun plan(id: MediaId, request: VideoExportRequest): Outcome<VideoTrimPlan> =
        planResult

    override fun export(id: MediaId, request: VideoExportRequest): Flow<ExportEvent> = flow {
        try {
            exportFlow.collect { emit(it) }
        } finally {
            cancelled = true
        }
    }

    override suspend fun cleanupStalePending() = Unit
}

private class FakeMomentAnalyzer : VideoMomentAnalyzer {
    var result: VideoMomentResult = VideoMomentResult.None

    var beforeResult: suspend () -> Unit = {}

    override suspend fun analyze(info: VideoSourceInfo): VideoMomentResult {
        beforeResult()
        return result
    }
}
