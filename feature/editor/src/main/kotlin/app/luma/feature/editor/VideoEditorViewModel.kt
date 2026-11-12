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
import app.luma.feature.editor.video.VideoEdit
import app.luma.feature.editor.video.VideoEditDraft
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.VideoEditorDraftStore
import app.luma.feature.editor.video.VideoEditorSource
import app.luma.feature.editor.video.VideoExportRequest
import app.luma.feature.editor.video.VideoExporter
import app.luma.feature.editor.video.VideoMomentAnalyzer
import app.luma.feature.editor.video.VideoMomentResult
import app.luma.feature.editor.video.VideoSourceInfo
import app.luma.feature.editor.video.VideoTrimPlan
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.consumeAsFlow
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

    data class Done(val displayName: String) : VideoExportUi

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

    /** One-shot snackbar text; cleared by [messageShown]. */
    var message: String? by mutableStateOf(null)
        private set

    private var mediaId: MediaId? = null
    private val draftQueue = Channel<VideoEditDraft>(Channel.CONFLATED)
    private var openJob: Job? = null
    private var planJob: Job? = null
    private var suggestionJob: Job? = null
    private var exportJob: Job? = null

    init {
        viewModelScope.launch {
            draftQueue.consumeAsFlow().collect { d ->
                val id = mediaId ?: return@collect
                drafts.save(id, d)
                delay(250)
            }
        }
    }

    /** Idempotent: the screen calls it for every new id. */
    fun open(id: MediaId) {
        if (mediaId == id) return
        mediaId = id
        openJob?.cancel()
        planJob?.cancel()
        suggestionJob?.cancel()
        exportJob?.cancel()
        planJob = null
        suggestionJob = null
        exportJob = null
        while (draftQueue.tryReceive().isSuccess) {
            // Drop a draft queued for the previous clip.
        }
        ui = VideoEditorUi.Loading
        export = VideoExportUi.Idle
        plan = null
        planError = null
        planLoading = false
        suggestion = null
        suggestionLoading = false
        filmstrip = emptyList()
        filmstripLoading = false
        message = null
        openJob =
            viewModelScope.launch {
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
                if (mediaId != id) return@launch
                val initial =
                    if (draft != null)
                        VideoEdit.clamp(
                            durationMs = info.durationMs,
                            frameStepMs = info.frameStepMs,
                            startMs = draft.startMs,
                            endMs = draft.endMs,
                            muted = draft.muted && info.hasAudio,
                        )
                    else VideoEdit.initial(info.durationMs, info.frameStepMs)
                val session =
                    VideoEditSession(initial) { e ->
                        draftQueue.trySend(
                            VideoEditDraft(
                                fingerprint = info.fingerprint,
                                startMs = e.startMs,
                                endMs = e.endMs,
                                muted = e.muted,
                            )
                        )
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
                        source.filmstrip(info, FILMSTRIP_COUNT, FILMSTRIP_WIDTH, FILMSTRIP_HEIGHT)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                if (mediaId != id) return@launch
                filmstrip = frames
                filmstripLoading = false
            }
    }

    fun messageShown() {
        message = null
    }

    /** Asks the platform for the real keyframe start and output facts of the current trim. */
    fun requestPlan() {
        val ready = ui as? VideoEditorUi.Ready ?: return
        val id = mediaId ?: return
        planJob?.cancel()
        planLoading = true
        planError = null
        val request = ready.session.edit.toRequest()
        planJob =
            viewModelScope.launch {
                try {
                    when (val r = exporter.plan(id, request)) {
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
                }
                planLoading = false
            }
    }

    /** Computes a suggestion from sampled frames; never fabricates one. */
    fun requestSuggestion() {
        val ready = ui as? VideoEditorUi.Ready ?: return
        if (suggestionLoading) return
        suggestionJob?.cancel()
        suggestion = null
        suggestionLoading = true
        suggestionJob =
            viewModelScope.launch {
                suggestion =
                    try {
                        analyzer.analyze(ready.info)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        VideoMomentResult.Failed(e.message ?: "The frames couldn't be read.")
                    }
                suggestionLoading = false
            }
    }

    fun exportCopy() {
        val ready = ui as? VideoEditorUi.Ready ?: return
        val id = mediaId ?: return
        if (export is VideoExportUi.Running) return
        val request = ready.session.edit.toRequest()
        export = VideoExportUi.Running("Checking the clip", 0f)
        exportJob =
            viewModelScope.launch {
                try {
                    exporter.export(id, request).collect { e ->
                        export =
                            when (e) {
                                is ExportEvent.Running -> {
                                    val f = e.progress.fraction ?: 0f
                                    VideoExportUi.Running(stageFor(f), f)
                                }
                                is ExportEvent.Done -> VideoExportUi.Done(e.copy.displayName)
                                is ExportEvent.Failed -> VideoExportUi.Failed(describe(e.error))
                            }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    export = VideoExportUi.Failed(e.message ?: "The export stopped unexpectedly.")
                }
            }
    }

    fun cancelExport() {
        exportJob?.cancel()
        exportJob = null
        export = VideoExportUi.Idle
    }

    fun clearExportResult() {
        if (export !is VideoExportUi.Running) export = VideoExportUi.Idle
    }

    /** Cancel: drops the unsaved trim; the source file is never touched. */
    fun discard(onDiscarded: () -> Unit) {
        val id = mediaId ?: return onDiscarded()
        exportJob?.cancel()
        exportJob = null
        planJob?.cancel()
        suggestionJob?.cancel()
        viewModelScope.launch {
            drafts.clear(id)
            onDiscarded()
        }
    }

    private fun VideoEdit.toRequest() = VideoExportRequest(startMs, endMs, muted)

    private fun stageFor(f: Float): String =
        when {
            f < 0.05f -> "Checking the clip"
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
