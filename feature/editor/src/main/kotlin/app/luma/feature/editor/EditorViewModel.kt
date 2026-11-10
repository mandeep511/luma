package app.luma.feature.editor

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.EditRepository
import app.luma.core.data.api.ExportEvent
import app.luma.core.model.ExportOptions
import app.luma.core.model.MediaId
import app.luma.feature.editor.data.EditorDraft
import app.luma.feature.editor.data.EditorDraftStore
import app.luma.feature.editor.data.EditorSource
import app.luma.feature.editor.data.EditorSourceInfo
import app.luma.feature.editor.data.FrameSuggester
import app.luma.feature.editor.data.FrameSuggestion
import app.luma.feature.editor.export.EditorExport
import app.luma.feature.editor.export.ExportMath
import app.luma.feature.editor.recipe.CoreRecipeMapping
import app.luma.feature.editor.recipe.EditHistory
import app.luma.feature.editor.recipe.EditStep
import app.luma.feature.editor.recipe.IntSize2
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class EditorMode(val label: String) {
    Frame("Frame"),
    Adjust("Adjust"),
    Markup("Markup"),
}

@Immutable
sealed interface EditorUi {
    data object Loading : EditorUi

    data class Failed(val message: String) : EditorUi

    class Ready(
        val info: EditorSourceInfo,
        val preview: Bitmap,
        val session: EditorSession,
        /** The source carries an Ultra HDR gain map (export can keep it). */
        val hasHdr: Boolean,
        /** An unsaved draft from an earlier, interrupted session was restored. */
        val restoredDraft: Boolean,
        /** The saved edit was made against a different version of the file; it is paused. */
        val sourceChanged: Boolean,
    ) : EditorUi
}

@Immutable
sealed interface ExportUi {
    data object Idle : ExportUi

    /** [fraction] 0..1; [stage] in plain words. */
    data class Running(val stage: String, val fraction: Float) : ExportUi

    data class Done(val displayName: String) : ExportUi

    data class Failed(val reason: String) : ExportUi
}

/**
 * The editor screen's state holder. Owns loading, the draft writer (process-death safety), Done
 * (save the recipe through [EditRepository]), Cancel, Suggest frame and Export copy. Live editing
 * state lives in [EditorSession]; this class only reacts to commits.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class EditorViewModel(
    private val source: EditorSource,
    private val edits: EditRepository,
    private val drafts: EditorDraftStore,
    private val exporter: EditorExport,
    private val suggester: FrameSuggester,
) : ViewModel() {
    var ui: EditorUi by mutableStateOf(EditorUi.Loading)
        private set

    var mode: EditorMode by mutableStateOf(EditorMode.Frame)
        private set

    var export: ExportUi by mutableStateOf(ExportUi.Idle)
        private set

    /** Null while computing; empty when nothing is useful enough to offer. */
    var suggestions: List<FrameSuggestion>? by mutableStateOf(null)
        private set

    /** A one-shot message for the snackbar (save failures); cleared by [messageShown]. */
    var message: String? by mutableStateOf(null)
        private set

    /** Memory one export may use; fetched once off the main thread when the photo opens. */
    private var budgetBytes: Long = 256L * 1024 * 1024

    private var mediaId: MediaId? = null
    private val draftQueue = Channel<EditorDraft>(Channel.CONFLATED)
    private var exportJob: Job? = null
    private var busy = false

    init {
        // One writer, latest draft wins, at most every 250 ms: commits never wait for storage. The
        // store encodes and writes off the main thread.
        viewModelScope.launch {
            draftQueue.consumeAsFlow().collect { d ->
                val id = mediaId ?: return@collect
                drafts.saveDraft(id, d)
                delay(250)
            }
        }
    }

    /** Idempotent: the screen calls it for every new id. */
    fun open(id: MediaId, previewMaxEdge: Int) {
        if (mediaId == id) return
        mediaId = id
        ui = EditorUi.Loading
        viewModelScope.launch {
            val info = source.info(id)
            val preview = info?.let { source.preview(id, previewMaxEdge) }
            if (info == null || preview == null) {
                ui = EditorUi.Failed("This photo can't be opened for editing.")
                return@launch
            }
            budgetBytes = exporter.memoryBudgetBytes()
            val draft = drafts.loadDraft(id)?.takeIf { it.fingerprint == info.fingerprint }
            var sourceChanged = false
            val history: EditHistory =
                if (draft != null) {
                    draft.history
                } else {
                    val active = withTimeoutOrNull(2_000) { edits.observeActiveRecipe(id).first() }
                    when {
                        active == null -> EditHistory()
                        active.sourceFingerprint != info.fingerprint -> {
                            sourceChanged = true
                            EditHistory()
                        }
                        else -> {
                            val markup =
                                drafts.loadMarkup(id, CoreRecipeMapping.signature(active)).orEmpty()
                            when (val d = CoreRecipeMapping.fromCore(active, markup)) {
                                is CoreRecipeMapping.Decoded.Ok ->
                                    EditHistory.startingAt(EditStep(d.recipe))
                                is CoreRecipeMapping.Decoded.Unsupported -> {
                                    ui =
                                        EditorUi.Failed(
                                            "This photo was edited with a newer version of Gallery. " +
                                                "Update the app to change the edit."
                                        )
                                    return@launch
                                }
                            }
                        }
                    }
                }
            draft?.let { d ->
                EditorMode.entries.firstOrNull { it.name == d.mode }?.let { mode = it }
            }
            val session =
                EditorSession(info.width, info.height, history) { h ->
                    draftQueue.trySend(EditorDraft(info.fingerprint, h, mode.name))
                }
            ui =
                EditorUi.Ready(
                    info = info,
                    preview = preview.bitmap,
                    session = session,
                    hasHdr = preview.hasHdr,
                    restoredDraft = draft != null && history.canUndo,
                    sourceChanged = sourceChanged,
                )
        }
    }

    fun selectMode(m: EditorMode) {
        if (m == mode) return
        mode = m
        val ready = ui as? EditorUi.Ready ?: return
        if (ready.session.hasChanges) {
            draftQueue.trySend(EditorDraft(ready.info.fingerprint, ready.session.history, m.name))
        }
    }

    /**
     * Done: saves the original-preserving recipe (the source file is untouched), then the markup
     * sidecar, then clears the draft. Nothing changed: just leaves. A failed save keeps the editor
     * open with the draft intact.
     */
    fun done(onSaved: () -> Unit) {
        val ready = ui as? EditorUi.Ready ?: return onSaved()
        val id = mediaId ?: return onSaved()
        if (busy) return
        val session = ready.session
        if (!session.hasChanges) {
            viewModelScope.launch {
                drafts.clearDraft(id)
                onSaved()
            }
            return
        }
        busy = true
        viewModelScope.launch {
            try {
                val recipe = session.currentRecipe()
                val core = CoreRecipeMapping.toCore(recipe, ready.info.fingerprint)
                when (val r = edits.save(id, core)) {
                    is Outcome.Success -> {
                        drafts.saveMarkup(id, CoreRecipeMapping.signature(core), recipe.markup)
                        drafts.clearDraft(id)
                        onSaved()
                    }
                    is Outcome.Failure -> message = "Couldn't save the edit. ${describe(r.error)}"
                }
            } finally {
                busy = false
            }
        }
    }

    /** Cancel: drops the draft; the saved recipe (if any) and the original stay as they were. */
    fun discard(onDiscarded: () -> Unit) {
        val id = mediaId ?: return onDiscarded()
        exportJob?.cancel()
        viewModelScope.launch {
            drafts.clearDraft(id)
            onDiscarded()
        }
    }

    fun messageShown() {
        message = null
    }

    fun requestSuggestions() {
        val ready = ui as? EditorUi.Ready ?: return
        val id = mediaId ?: return
        suggestions = null
        val s = ready.session
        viewModelScope.launch {
            suggestions =
                suggester.suggest(id, s.srcW, s.srcH, s.currentRecipe().geometry, s.lockedRatio())
        }
    }

    /** The size Export copy will write for [requested] (crop pixels): long-edge and memory caps. */
    fun exportSize(requested: IntSize2, maxLongEdge: Int?, hdr: Boolean): IntSize2 =
        ExportMath.capForMemory(ExportMath.capLongEdge(requested, maxLongEdge), budgetBytes, hdr)

    fun exportCopy(options: ExportOptions) {
        val ready = ui as? EditorUi.Ready ?: return
        val id = mediaId ?: return
        if (export is ExportUi.Running) return
        val recipe = ready.session.currentRecipe()
        export = ExportUi.Running("Preparing", 0f)
        exportJob = viewModelScope.launch {
            exporter.export(id, recipe, options).collect { e ->
                export =
                    when (e) {
                        is ExportEvent.Running -> {
                            val f = e.progress.fraction ?: 0f
                            ExportUi.Running(stageFor(f), f)
                        }
                        is ExportEvent.Done -> ExportUi.Done(e.copy.displayName)
                        is ExportEvent.Failed -> ExportUi.Failed(describe(e.error))
                    }
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
        exportJob = null
        export = ExportUi.Idle
    }

    fun clearExportResult() {
        if (export !is ExportUi.Running) export = ExportUi.Idle
    }

    private fun stageFor(f: Float): String =
        when {
            f < 0.05f -> "Reading original"
            f < 0.8f -> "Rendering"
            f < 0.95f -> "Saving copy"
            else -> "Checking copy"
        }

    private fun describe(e: LumaError): String =
        when (e) {
            LumaError.AccessRevoked -> "Gallery no longer has access to this photo."
            LumaError.SourceUnavailable -> "The photo's storage isn't available."
            LumaError.NotFound -> "The photo is no longer there."
            LumaError.NoSpace -> "There isn't enough space on the device."
            is LumaError.Io -> e.message ?: "Something went wrong while writing."
        }
}
