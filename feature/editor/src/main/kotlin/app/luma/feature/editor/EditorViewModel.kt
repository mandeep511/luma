package app.luma.feature.editor

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.model.MediaId
import app.luma.feature.editor.data.EditRecipeStore
import app.luma.feature.editor.data.EditorSource
import app.luma.feature.editor.data.EditorSourceInfo
import app.luma.feature.editor.data.ExportEngine
import app.luma.feature.editor.data.ExportFormat
import app.luma.feature.editor.data.ExportMetadataPolicy
import app.luma.feature.editor.data.ExportProgress
import app.luma.feature.editor.data.ExportRequest
import app.luma.feature.editor.data.FrameSuggester
import app.luma.feature.editor.data.FrameSuggestion
import app.luma.feature.editor.recipe.EditHistory
import app.luma.feature.editor.recipe.EditStep
import app.luma.feature.editor.recipe.IntSize2
import app.luma.feature.editor.recipe.RecipeCodec
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

enum class EditorMode(val label: String) {
    Frame("Frame"),
    Adjust("Adjust"),
    Markup("Markup"),
}

/** The draft persisted on every commit so edits survive process death. */
@Serializable
internal data class EditorDraft(
    val fingerprint: String,
    val history: EditHistory,
    val mode: EditorMode = EditorMode.Frame,
)

@Immutable
sealed interface EditorUi {
    data object Loading : EditorUi

    data class Failed(val message: String) : EditorUi

    class Ready(
        val info: EditorSourceInfo,
        val preview: Bitmap,
        val session: EditorSession,
        /** True when an unsaved draft from an earlier, interrupted session was restored. */
        val restoredDraft: Boolean,
    ) : EditorUi
}

@Immutable
sealed interface ExportUi {
    data object Idle : ExportUi

    data class Running(val stage: String, val fraction: Float) : ExportUi

    data class Done(val displayName: String) : ExportUi

    data class Failed(val reason: String) : ExportUi
}

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class EditorViewModel(
    private val source: EditorSource,
    private val store: EditRecipeStore,
    private val exporter: ExportEngine,
    private val suggester: FrameSuggester,
) : ViewModel() {
    /** Null while computing; empty when nothing is confident enough to offer. */
    var suggestions: List<FrameSuggestion>? by mutableStateOf(null)
        private set

    fun requestSuggestions() {
        val ready = ui as? EditorUi.Ready ?: return
        val id = mediaId ?: return
        suggestions = null
        viewModelScope.launch {
            suggestions =
                suggester.suggest(id, ready.info.width, ready.info.height, ready.session.currentRecipe().geometry)
        }
    }

    var ui: EditorUi by mutableStateOf(EditorUi.Loading)
        private set

    var mode: EditorMode by mutableStateOf(EditorMode.Frame)
        private set

    var export: ExportUi by mutableStateOf(ExportUi.Idle)
        private set

    private var mediaId: MediaId? = null
    private val drafts = Channel<EditorDraft>(Channel.CONFLATED)
    private var exportJob: Job? = null

    init {
        // One writer, latest draft wins, at most every 250ms: commits never block a gesture.
        viewModelScope.launch {
            drafts.consumeAsFlow().collect { d ->
                val id = mediaId ?: return@collect
                store.saveDraft(id, RecipeCodec.json.encodeToString(EditorDraft.serializer(), d))
                delay(250)
            }
        }
    }

    /** Idempotent: the screen calls it on every composition of a new id. */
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
            val draft =
                store
                    .loadDraft(id)
                    ?.let { runCatching { RecipeCodec.json.decodeFromString(EditorDraft.serializer(), it) }.getOrNull() }
                    ?.takeIf { it.fingerprint == info.fingerprint }
            val history =
                draft?.history
                    ?: store
                        .loadRecipe(id)
                        ?.let(RecipeCodec::decode)
                        ?.takeIf { it.second == info.fingerprint }
                        ?.let { EditHistory.startingAt(EditStep(it.first)) }
                    ?: EditHistory()
            draft?.let { mode = it.mode }
            val session =
                EditorSession(info.width, info.height, history) { h ->
                    drafts.trySend(EditorDraft(info.fingerprint, h, mode))
                }
            ui = EditorUi.Ready(info, preview, session, restoredDraft = draft != null && history.canUndo)
        }
    }

    fun selectMode(m: EditorMode) {
        mode = m
    }

    /** Done: saves the original-preserving recipe; the source file is untouched. */
    fun done(onSaved: () -> Unit) {
        val ready = ui as? EditorUi.Ready ?: return onSaved()
        val id = mediaId ?: return onSaved()
        viewModelScope.launch {
            val recipe = ready.session.currentRecipe()
            if (recipe.isIdentity) store.deleteRecipe(id)
            else store.saveRecipe(id, RecipeCodec.encode(recipe, ready.info.fingerprint))
            store.clearDraft(id)
            onSaved()
        }
    }

    fun discard(onDiscarded: () -> Unit) {
        val id = mediaId ?: return onDiscarded()
        viewModelScope.launch {
            store.clearDraft(id)
            onDiscarded()
        }
    }

    /** Real output size for the readout: the crop in source pixels, capped by the export budget. */
    fun exportSize(requested: IntSize2): IntSize2 = exporter.maxOutput(requested)

    fun exportCopy(format: ExportFormat, keepLocation: Boolean) {
        val ready = ui as? EditorUi.Ready ?: return
        if (export is ExportUi.Running) return
        val recipe = ready.session.currentRecipe()
        val size =
            exporter.maxOutput(
                app.luma.feature.editor.recipe.CropMath.outputSize(recipe.geometry, ready.info.width, ready.info.height)
            )
        export = ExportUi.Running("Preparing", 0f)
        exportJob =
            viewModelScope.launch {
                val result =
                    exporter.export(
                        ExportRequest(
                            source = ready.info,
                            recipe = recipe,
                            format = format,
                            quality = 95,
                            metadata = ExportMetadataPolicy(keepLocation = keepLocation),
                            outputSize = size,
                        )
                    ) { p -> export = ExportUi.Running(p.stage, p.fraction) }
                export =
                    when (result) {
                        is ExportProgress.Done -> ExportUi.Done(result.displayName)
                        is ExportProgress.Failed -> ExportUi.Failed(result.reason)
                        is ExportProgress.Running -> ExportUi.Running(result.stage, result.fraction)
                    }
            }
    }

    fun cancelExport() {
        exportJob?.cancel()
        export = ExportUi.Idle
    }

    fun clearExportResult() {
        if (export !is ExportUi.Running) export = ExportUi.Idle
    }
}
