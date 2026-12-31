package app.luma.feature.editor

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.ExportEvent
import app.luma.core.model.MediaId
import app.luma.feature.editor.video.SavedFrame
import app.luma.feature.editor.video.VideoEdit
import app.luma.feature.editor.video.VideoEditDraft
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.VideoEditorDraftStore
import app.luma.feature.editor.video.VideoEditorSource
import app.luma.feature.editor.video.VideoExportRequest
import app.luma.feature.editor.video.VideoExporter
import app.luma.feature.editor.video.VideoFrameExport
import app.luma.feature.editor.video.VideoMomentAnalyzer
import app.luma.feature.editor.video.VideoMomentResult
import app.luma.feature.editor.video.VideoSourceInfo
import app.luma.feature.editor.video.VideoTrimPlan
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch

@Immutable
sealed interface VideoEditorUi {
    data object Loading : VideoEditorUi

    data class Failed(val message: String) : VideoEditorUi

    class Ready(
        val info: VideoSourceInfo,
        val session: VideoEditSession,
        /** A trim from an interrupted session was restored. */
        val restoredDraft: Boolean,
    ) : VideoEditorUi
}

@Immutable
sealed interface VideoExportUi {
    data object Idle : VideoExportUi

    data class Running(val stage: String, val fraction: Float) : VideoExportUi

    data class Done(val displayName: String, val uri: String = "") : VideoExportUi

    data class Failed(val reason: String) : VideoExportUi
}

/**
 * State holder for the video trim editor. Owns loading, the draft writer (process-death safety),
 * the measured export plan, the motion suggestion and the export flow. Live in/out state lives in
 * [VideoEditSession]; this class reacts to commits.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class VideoEditorViewModel(
    private val source: VideoEditorSource,
    private val drafts: VideoEditorDraftStore,
    private val exporter: VideoExporter,
    private val frameExport: VideoFrameExport,
    private val analyzer: VideoMomentAnalyzer,
) : ViewModel() {
    var ui: VideoEditorUi by mutableStateOf(VideoEditorUi.Loading)
        private set

    var export: VideoExportUi by mutableStateOf(VideoExportUi.Idle)
        private set

    /** Measured keyframe/container facts for the current selection; null until requested. */
    var plan: VideoTrimPlan? by mutableStateOf(null)
        private set

    var planLoading: Boolean by mutableStateOf(false)
        private set

    var planError: String? by mutableStateOf(null)
        private set

    /** Null before the user asks; [suggestionLoading] says whether work is running. */
    var suggestion: VideoMomentResult? by mutableStateOf(null)
        private set

    /** Bounded filmstrip frames for the rail; decoded once per clip on IO. */
    var filmstrip: List<android.graphics.Bitmap?> by mutableStateOf(emptyList())
        private set

    var filmstripLoading: Boolean by mutableStateOf(false)
        private set

    var suggestionLoading: Boolean by mutableStateOf(false)
        private set

    var frameSaving: Boolean by mutableStateOf(false)
        private set

    /**
     * The last saved frame stays visible as a receipt until it is dismissed or a new save starts.
     */
    var frameSaved: SavedFrame? by mutableStateOf(null)
        private set

    /** A frame failure that the Frame tool presents beside its retry, not only as a snackbar. */
    var frameError: String? by mutableStateOf(null)
        private set

    /** One-shot snackbar text; cleared by [messageShown]. */
    var message: String? by mutableStateOf(null)
        private set

    private var mediaId: MediaId? = null
    private val draftWriter =
        EditorDraftWriter<VideoEditDraft>(
            viewModelScope,
            drafts::save,
            drafts::clear,
            {
                message = "Couldn't keep a recovery draft. Keep Gallery open until you save a copy."
            },
        )
    private var draftSession: EditorDraftWriter.Session? = null
    private var savedEdit: VideoEdit? by mutableStateOf(null)

    val hasUnsavedChanges: Boolean
        get() =
            (ui as? VideoEditorUi.Ready)?.session?.let {
                it.hasChanges && it.edit != savedEdit
            } ?: false

    // Native retrievers can outlive cancel(). One gate per editor also protects a rapid
    // cancel → retry → export sequence where joining only the latest job misses cleanup.
    private val codec = Mutex()
    private var frameJob: Job? = null
    private var openJob: Job? = null
    private var planJob: Job? = null
    private var suggestionJob: Job? = null
    private var exportJob: Job? = null
    private var exiting = false

    /** Idempotent: the screen calls it for every new id. */
    fun open(id: MediaId) {
        if (mediaId == id) return
        mediaId = id
        val draftToken = draftWriter.begin(id)
        draftSession = draftToken
        savedEdit = null
        frameJob?.cancel()
        openJob?.cancel()
        planJob?.cancel()
        suggestionJob?.cancel()
        exportJob?.cancel()
        planJob = null
        suggestionJob = null
        exportJob = null
        ui = VideoEditorUi.Loading
        export = VideoExportUi.Idle
        plan = null
        planError = null
        planLoading = false
        suggestion = null
        suggestionLoading = false
        frameSaving = false
        frameSaved = null
        frameError = null
        filmstrip = emptyList()
        filmstripLoading = false
        message = null
        openJob = viewModelScope.launch {
            try {
                exporter.cleanupStalePending()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // A stale pending row is not a reason to block opening the editor.
            }
            val info =
                try {
                    source.info(id)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (mediaId != id) return@launch
            if (info == null) {
                ui = VideoEditorUi.Failed("This video can't be opened for editing.")
                return@launch
            }
            val draft =
                try {
                    drafts.load(id)?.takeIf { it.fingerprint == info.fingerprint }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (mediaId != id) return@launch
            val initial =
                if (draft != null)
                    VideoEdit.clamp(
                            durationMs = info.durationMs,
                            frameStepMs = info.frameStepMs,
                            startMs = draft.startMs,
                            endMs = draft.endMs,
                            muted =
                                draft.muted && draft.treatment.reel.clipAudio(info.hasAudio, false),
                            rotationDelta = draft.rotationDelta,
                        )
                        .copy(treatment = draft.treatment)
                else VideoEdit.initial(info.durationMs, info.frameStepMs)
            val session =
                VideoEditSession(initial) { e ->
                    planJob?.cancel()
                    plan = null
                    planLoading = false
                    planError = null
                    if (!e.isEdited || e == savedEdit) {
                        draftWriter.submitRemoval(draftToken)
                    } else {
                        draftWriter.submit(
                            draftToken,
                            VideoEditDraft(
                                fingerprint = info.fingerprint,
                                startMs = e.startMs,
                                endMs = e.endMs,
                                muted = e.muted,
                                rotationDelta = e.rotationDelta,
                                treatment = e.treatment,
                            ),
                        )
                    }
                }
            ui =
                VideoEditorUi.Ready(
                    info = info,
                    session = session,
                    restoredDraft = draft != null && initial.isEdited,
                )
            filmstripLoading = true
            val frames =
                try {
                    codec.withLock {
                        source.filmstrip(info, FILMSTRIP_COUNT, FILMSTRIP_WIDTH, FILMSTRIP_HEIGHT)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (mediaId != id) return@launch
            filmstrip = frames
            filmstripLoading = false
        }
    }

    fun messageShown() {
        message = null
    }

    /** Re-runs the open path after a transient failure (storage not ready, a revoked grant). */
    fun retry() {
        val id = mediaId ?: return
        mediaId = null
        open(id)
    }

    /** Asks the platform for the real keyframe start and output facts of the current trim. */
    fun requestPlan() {
        val ready = ui as? VideoEditorUi.Ready ?: return
        val id = mediaId ?: return
        planJob?.cancel()
        planLoading = true
        planError = null
        val request = ready.session.edit.toRequest()
        plan = null
        planJob = viewModelScope.launch {
            try {
                val r = exporter.plan(id, request)
                if (mediaId != id || ready.session.edit.toRequest() != request) return@launch
                when (r) {
                    is Outcome.Success -> plan = r.value
                    is Outcome.Failure -> {
                        plan = null
                        planError = describe(r.error)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                plan = null
                planError = e.message ?: "The clip couldn't be checked."
            } finally {
                planLoading = false
            }
        }
    }

    fun cancelSuggestion() {
        suggestionJob?.cancel()
        suggestionLoading = false
    }

    /** Avoid opening a second frame retriever during filmstrip decoding or encoding. */
    fun requestSuggestion() {
        val ready = ui as? VideoEditorUi.Ready ?: return
        if (suggestionLoading || export is VideoExportUi.Running || frameSaving) return
        suggestionJob?.cancel()
        suggestion = null
        suggestionLoading = true
        val strip = openJob
        suggestionJob = viewModelScope.launch {
            strip?.join()
            val result =
                try {
                    codec.withLock { analyzer.analyze(ready.info) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    VideoMomentResult.Failed(e.message ?: "The frames couldn't be read.")
                }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (ui !== ready) return@launch
            suggestion = result
            suggestionLoading = false
        }
    }

    /** Saves the frame under the playhead as a library photo. Never changes the clip. */
    fun saveFrame(positionMs: Long) {
        val id = mediaId ?: return
        val ready = ui as? VideoEditorUi.Ready ?: return
        if (frameSaving || exiting || export is VideoExportUi.Running) return
        cancelSuggestion()
        // Capture the edit's orientation at the tap; the copy should match what the preview shows.
        val rotationDelta = ready.session.edit.rotationDelta
        frameSaving = true
        frameSaved = null
        frameError = null
        frameJob = viewModelScope.launch {
            try {
                val result = codec.withLock { frameExport.save(id, positionMs, rotationDelta) }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (ui !== ready) return@launch
                when (result) {
                    // The Frame tool owns this feedback: a receipt on success, a checked error and
                    // retry on failure. A second snackbar would duplicate the same fact.
                    is Outcome.Success -> frameSaved = result.value
                    is Outcome.Failure ->
                        frameError = "Couldn't save this frame. ${describe(result.error)}"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (ui === ready) frameError = "Couldn't save this frame. Try again."
            } finally {
                if (ui === ready) frameSaving = false
            }
        }
    }

    /** Clears the frame receipt after "Done" or leaving the Frame tool. */
    fun dismissFrameReceipt() {
        frameSaved = null
        frameError = null
    }

    fun exportCopy() {
        val ready = ui as? VideoEditorUi.Ready ?: return
        val id = mediaId ?: return
        if (export is VideoExportUi.Running || exiting) return
        val editToSave = ready.session.edit
        val request = editToSave.toRequest()
        export = VideoExportUi.Running("Checking the clip", 0f)
        val previous = exportJob
        val analysis = suggestionJob
        cancelSuggestion()
        exportJob = viewModelScope.launch {
            // A quick retry must not compete with a cancelled encoder for a hardware codec.
            previous?.join()
            analysis?.join()
            var terminal = false
            try {
                codec.withLock {
                    exporter.export(id, request).collect { e ->
                        if (terminal || ui !== ready) return@collect
                        when (e) {
                            is ExportEvent.Running -> {
                                val f = e.progress.fraction ?: 0f
                                export =
                                    VideoExportUi.Running(
                                        stageFor(f, request.treatment.requiresRender),
                                        f,
                                    )
                            }
                            is ExportEvent.Done -> {
                                terminal = true
                                savedEdit = editToSave
                                val receipt = VideoExportUi.Done(e.copy.displayName, e.copy.uri)
                                export = receipt
                                if (ready.session.edit == editToSave) {
                                    try {
                                        draftSession?.let { draftWriter.clearSaved(it) }
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        message =
                                            "The copy is saved, but the recovery draft couldn't be cleared."
                                    }
                                }
                            }
                            is ExportEvent.Failed -> {
                                terminal = true
                                export = VideoExportUi.Failed(describe(e.error))
                            }
                        }
                    }
                }
                if (!terminal && ui === ready) {
                    export = VideoExportUi.Failed("The copy wasn't saved. Try again.")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!terminal && ui === ready)
                    export = VideoExportUi.Failed(e.message ?: "The export stopped unexpectedly.")
            }
        }
    }

    fun cancelExport() {
        if (export !is VideoExportUi.Running) return
        exportJob?.cancel()
        // Keep the handle until retry or exit joins the pending-row and codec cleanup.
        export = VideoExportUi.Idle
    }

    fun clearExportResult() {
        if (export !is VideoExportUi.Running) export = VideoExportUi.Idle
    }

    /** Cancel: drops the unsaved trim; the source file is never touched. */
    fun discard(onDiscarded: () -> Unit) {
        if (exiting) return
        val token = draftSession ?: return onDiscarded()
        exiting = true
        val runningExport = exportJob
        runningExport?.cancel()
        exportJob = null
        planJob?.cancel()
        suggestionJob?.cancel()
        viewModelScope.launch {
            try {
                runningExport?.join()
                draftWriter.clear(token)
                onDiscarded()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Couldn't discard the recovery draft. Try closing again."
            } finally {
                exiting = false
            }
        }
    }

    private fun VideoEdit.toRequest() =
        VideoExportRequest(startMs, endMs, muted, rotationDelta, outputTreatment)

    private fun stageFor(f: Float, render: Boolean): String =
        when {
            f < 0.05f -> "Checking the clip"
            render && f < 0.8f -> "Rendering video"
            f < 0.12f -> "Reading tracks"
            f < 0.8f -> "Copying the selection"
            f < 0.95f -> "Checking the copy"
            else -> "Saving"
        }

    private fun describe(e: LumaError): String =
        when (e) {
            LumaError.AccessRevoked -> "Gallery no longer has access to this video."
            LumaError.SourceUnavailable -> "The video's storage isn't available."
            LumaError.NotFound -> "The video is no longer there."
            LumaError.NoSpace -> "There isn't enough space on the device."
            is LumaError.Io -> e.message ?: "Something went wrong while writing."
        }

    private companion object {
        const val FILMSTRIP_COUNT = 8
        const val FILMSTRIP_WIDTH = 160
        const val FILMSTRIP_HEIGHT = 90
    }
}
