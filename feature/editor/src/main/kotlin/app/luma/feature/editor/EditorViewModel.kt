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
import app.luma.feature.editor.adjust.renderAdjusted
import app.luma.feature.editor.data.CoverPlan
import app.luma.feature.editor.data.EditorDraft
import app.luma.feature.editor.data.EditorDraftStore
import app.luma.feature.editor.data.EditorSource
import app.luma.feature.editor.data.EditorSourceInfo
import app.luma.feature.editor.data.FrameSuggester
import app.luma.feature.editor.data.FrameSuggestion
import app.luma.feature.editor.export.EditorExport
import app.luma.feature.editor.export.ExportMath
import app.luma.feature.editor.look.EditLook
import app.luma.feature.editor.look.EditLooks
import app.luma.feature.editor.look.meteredAuto
import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.Adjustments
import app.luma.feature.editor.recipe.CoreRecipeMapping
import app.luma.feature.editor.recipe.EditHistory
import app.luma.feature.editor.recipe.EditStep
import app.luma.feature.editor.recipe.IntSize2
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class EditorMode(val label: String) {
    Frame("Frame"),
    Look("Look"),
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

    data class Done(val displayName: String, val uri: String = "") : ExportUi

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
    /** App-scope: a copy made in one photo is pasteable in the next. */
    val clipboard: EditClipboard,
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

    /** The measured Auto look; null until the preview statistics finish. */
    var autoLook: EditLook? by mutableStateOf(null)
        private set

    /** Real filtered previews for the Look rail, keyed by look name. */
    var lookPreviews: Map<String, Bitmap> by mutableStateOf(emptyMap())
        private set

    var looksLoading: Boolean by mutableStateOf(false)
        private set

    /** A one-shot message for the snackbar (save failures); cleared by [messageShown]. */
    var message: String? by mutableStateOf(null)
        private set

    /** Memory one export may use; fetched once off the main thread when the photo opens. */
    private var budgetBytes: Long = 256L * 1024 * 1024

    private var mediaId: MediaId? = null
    private val draftWriter =
        EditorDraftWriter<EditorDraft>(
            viewModelScope,
            drafts::saveDraft,
            drafts::clearDraft,
            {
                message =
                    "Couldn't keep a recovery draft. Keep Gallery open until you save your edit."
            },
        )
    private var draftSession: EditorDraftWriter.Session? = null
    private var openJob: Job? = null
    private var looksJob: Job? = null
    private var suggestionJob: Job? = null
    private var exportJob: Job? = null
    private var busy = false

    /** Idempotent: the screen calls it for every new id. */
    fun open(id: MediaId, previewMaxEdge: Int) {
        if (mediaId == id) return
        openJob?.cancel()
        looksJob?.cancel()
        suggestionJob?.cancel()
        exportJob?.cancel()
        mediaId = id
        val draftToken = draftWriter.begin(id)
        draftSession = draftToken
        export = ExportUi.Idle
        message = null
        suggestions = null
        mode = EditorMode.Frame
        ui = EditorUi.Loading
        clearLookPreviews()
        autoLook = null
        looksLoading = false
        openJob = viewModelScope.launch {
            try {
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
                        val active =
                            withTimeoutOrNull(2_000) { edits.observeActiveRecipe(id).first() }
                        when {
                            active == null -> EditHistory()
                            active.sourceFingerprint != info.fingerprint -> {
                                sourceChanged = true
                                EditHistory()
                            }
                            else -> {
                                val markup =
                                    drafts
                                        .loadMarkup(id, CoreRecipeMapping.signature(active))
                                        .orEmpty()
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
                if (mediaId != id) return@launch
                val session =
                    EditorSession(info.width, info.height, history) { h ->
                        draftWriter.submit(draftToken, EditorDraft(info.fingerprint, h, mode.name))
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
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (mediaId == id)
                    ui =
                        EditorUi.Failed(
                            "This photo can't be opened for editing. Return to the photo and try again."
                        )
            }
        }
    }

    fun selectMode(m: EditorMode) {
        if (m == mode) return
        mode = m
        val ready = ui as? EditorUi.Ready ?: return
        if (ready.session.hasChanges) {
            draftSession?.let {
                draftWriter.submit(
                    it,
                    EditorDraft(ready.info.fingerprint, ready.session.history, m.name),
                )
            }
        }
    }

    /**
     * Prepares the Look rail on first open: a 120 px copy of the real preview, one measured Auto
     * from its histogram, and one filtered thumbnail per fixed look. All of it runs off Main; the
     * canvas stays interactive while the tiles fill in. Re-entry is a no-op.
     */
    fun prepareLooks() {
        val ready = ui as? EditorUi.Ready ?: return
        if (looksLoading || lookPreviews.isNotEmpty()) return
        looksLoading = true
        looksJob = viewModelScope.launch {
            var source: Bitmap? = null
            val previews = HashMap<String, Bitmap>(EditLooks.fixed.size + 1)
            var published = false
            try {
                val measured =
                    withContext(Dispatchers.Default) {
                        val subjects = suggester.meteringSubjects(ready.info.id)
                        val scale =
                            minOf(
                                1.0,
                                LOOK_PREVIEW.toDouble() /
                                    maxOf(ready.preview.width, ready.preview.height),
                            )
                        val sample =
                            Bitmap.createScaledBitmap(
                                ready.preview,
                                (ready.preview.width * scale).toInt().coerceAtLeast(1),
                                (ready.preview.height * scale).toInt().coerceAtLeast(1),
                                true,
                            )
                        source = sample
                        val auto = subjects.meteredAuto(sample)
                        for (look in listOf(auto) + EditLooks.fixed) {
                            val dst =
                                Bitmap.createBitmap(
                                    sample.width,
                                    sample.height,
                                    Bitmap.Config.ARGB_8888,
                                )
                            previews[look.name] = dst
                            val params =
                                FloatArray(Adjustments.Count) {
                                    look.values[AdjustParam.entries[it]]
                                }
                            renderAdjusted(sample, dst, params)
                        }
                        auto
                    }
                if (ui !== ready) return@launch
                autoLook = measured
                lookPreviews = previews
                published = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (ui === ready)
                    message = "Look previews couldn't be prepared. Reopen Look to try again."
            } finally {
                source?.takeIf { it !== ready.preview }?.recycle()
                if (!published) previews.values.forEach { it.recycle() }
                if (ui === ready) looksLoading = false
            }
        }
    }

    /** Applies a Look as one undo step. */
    fun applyLook(look: EditLook) {
        val ready = ui as? EditorUi.Ready ?: return
        ready.session.applyAdjustments(look.values)
    }

    /**
     * Done: saves the original-preserving recipe (the source file is untouched), then the markup
     * sidecar, then clears the draft. Nothing changed: just leaves. A failed save keeps the editor
     * open with the draft intact.
     */
    fun done(onSaved: () -> Unit) {
        val ready = ui as? EditorUi.Ready ?: return onSaved()
        val id = mediaId ?: return onSaved()
        val token = draftSession ?: return
        if (busy) return
        val session = ready.session
        busy = true
        viewModelScope.launch {
            try {
                if (!session.hasChanges) {
                    draftWriter.clear(token)
                    onSaved()
                    return@launch
                }
                val recipe = session.currentRecipe()
                val core = CoreRecipeMapping.toCore(recipe, ready.info.fingerprint)
                when (val r = edits.save(id, core)) {
                    is Outcome.Success -> {
                        drafts.saveMarkup(id, CoreRecipeMapping.signature(core), recipe.markup)
                        draftWriter.clear(token)
                        onSaved()
                    }
                    is Outcome.Failure -> message = "Couldn't save the edit. ${describe(r.error)}"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Couldn't save the edit. Your changes are still here. Try again."
            } finally {
                busy = false
            }
        }
    }

    /** Cancel: drops the draft; the saved recipe (if any) and the original stay as they were. */
    fun discard(onDiscarded: () -> Unit) {
        if (busy) return
        val token = draftSession ?: return onDiscarded()
        busy = true
        val runningExport = exportJob
        runningExport?.cancel()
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
                busy = false
            }
        }
    }

    fun messageShown() {
        message = null
    }

    /**
     * Copy the live Adjust values (which include the current Look) for another photo. Crop,
     * straighten and markup stay with their photo; see [EditClipboard].
     */
    fun copyEdits() {
        val ready = ui as? EditorUi.Ready ?: return
        val values = ready.session.adjustmentsSnapshot()
        if (values.isNeutral) {
            message = "Nothing to copy yet — adjust this photo first."
            return
        }
        clipboard.copy(values, ready.info.displayName)
        message = "Edits copied."
    }

    /** Paste as one undo step (the same path a Look uses), so a paste is one Back away. */
    fun pasteEdits() {
        val ready = ui as? EditorUi.Ready ?: return
        val values = clipboard.adjustments ?: return
        ready.session.applyAdjustments(values)
        message = clipboard.sourceName?.let { "Edits pasted from $it." } ?: "Edits pasted."
    }

    internal suspend fun coverDetected(session: EditorSession, text: Boolean): String {
        val id = mediaId ?: return "Reopen the photo to try again."
        val before = session.history
        val target = if (text) "text" else "faces"
        val covers =
            try {
                val result =
                    if (text) {
                        when (val plan = suggester.textCovers(id, session.srcW, session.srcH)) {
                            is CoverPlan.Ready -> plan.covers
                            is CoverPlan.Unavailable -> return plan.reason
                        }
                    } else suggester.faceCovers(id, session.srcW, session.srcH)
                if (result.isNotEmpty()) {
                    val fingerprint = edits.sourceFingerprint(id)
                    if (
                        fingerprint !is Outcome.Success ||
                            fingerprint.value != (ui as? EditorUi.Ready)?.info?.fingerprint
                    )
                        return "Couldn’t verify this photo. Reopen it before adding covers."
                }
                result
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return "Couldn’t check $target. Try again or draw a solid cover."
            }
        if ((ui as? EditorUi.Ready)?.session !== session || mediaId != id) return ""
        if (
            busy ||
                export is ExportUi.Running ||
                session.history !== before ||
                session.isManipulating
        )
            return "The edit changed. Check $target again when ready."
        if (covers.isEmpty()) return "No indexed faces available. Draw solid covers by hand."
        return when (val count = session.addCovers(covers)) {
            0 -> "These covers are already in place. Check for missed $target."
            1 -> "Added one cover. Check for missed $target before sharing."
            else -> "Added $count covers. Check for missed $target before sharing."
        }
    }

    fun requestSuggestions() {
        val ready = ui as? EditorUi.Ready ?: return
        val id = mediaId ?: return
        suggestions = null
        suggestionJob?.cancel()
        val s = ready.session
        suggestionJob = viewModelScope.launch {
            try {
                val result =
                    suggester.suggest(
                        id,
                        s.srcW,
                        s.srcH,
                        s.currentRecipe().geometry,
                        s.lockedRatio(),
                    )
                if (ui === ready) suggestions = result
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (ui === ready) {
                    suggestions = emptyList()
                    message = "Couldn't suggest a frame. You can still crop the photo yourself."
                }
            }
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
            try {
                exporter.export(id, recipe, options).collect { e ->
                    export =
                        when (e) {
                            is ExportEvent.Running -> {
                                val f = e.progress.fraction ?: 0f
                                ExportUi.Running(stageFor(f), f)
                            }
                            is ExportEvent.Done -> ExportUi.Done(e.copy.displayName, e.copy.uri)
                            is ExportEvent.Failed -> ExportUi.Failed(describe(e.error))
                        }
                }
                if (export is ExportUi.Running)
                    export = ExportUi.Failed("The copy wasn't saved. Try again.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                export =
                    ExportUi.Failed("Couldn't save a copy. Your changes are still here. Try again.")
            }
        }
    }

    fun cancelExport() {
        if (export !is ExportUi.Running) return
        exportJob?.cancel()
        exportJob = null
        export = ExportUi.Idle
    }

    fun clearExportResult() {
        if (export !is ExportUi.Running) export = ExportUi.Idle
    }

    private fun clearLookPreviews() {
        for (bitmap in lookPreviews.values) if (!bitmap.isRecycled) bitmap.recycle()
        lookPreviews = emptyMap()
    }

    override fun onCleared() {
        clearLookPreviews()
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

    private companion object {
        const val LOOK_PREVIEW = 120
    }
}
