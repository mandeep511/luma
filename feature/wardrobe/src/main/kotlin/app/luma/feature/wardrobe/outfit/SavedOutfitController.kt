package app.luma.feature.wardrobe.outfit

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import app.luma.core.common.Outcome
import app.luma.core.data.api.WardrobeFilter
import app.luma.core.model.GenerationResult
import app.luma.core.model.Outfit
import app.luma.core.model.OutfitId
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.UndoToken
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId
import app.luma.feature.wardrobe.WardrobeFormat
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.generation.GenSubject
import app.luma.feature.wardrobe.generation.GenerationController
import app.luma.feature.wardrobe.generation.RunState
import app.luma.feature.wardrobe.ui.WardrobeMessages
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

enum class OutfitTab {
    Collage,
    AiPreview,
}

/**
 * Saved outfit (screen 17) and its generated preview (screen 20). The exact collage is the saved
 * outfit; an AI preview is an optional derivative that keeps its label and source links. Collage
 * always returns to the exact evidence.
 */
@Stable
@OptIn(ExperimentalCoroutinesApi::class)
class SavedOutfitController(
    private val env: WardrobeEnvironment,
    private val scope: CoroutineScope,
    val id: OutfitId,
    showPreview: Boolean,
) {
    val messages = WardrobeMessages()

    var outfit: Outfit? by mutableStateOf(null)
        private set

    var loaded: Boolean by mutableStateOf(false)
        private set

    var items: ImmutableMap<WardrobeItemId, WardrobeItem> by mutableStateOf(persistentMapOf())
        private set

    var tab: OutfitTab by
        mutableStateOf(if (showPreview) OutfitTab.AiPreview else OutfitTab.Collage)
        private set

    /** Newest linked preview, from the render store. */
    var latest: GenerationResult? by mutableStateOf(null)
        private set

    var generationEnabled: Boolean by mutableStateOf(false)
        private set

    var removed: UndoToken? by mutableStateOf(null)
        private set

    val generation =
        GenerationController(env, scope, GenSubject.Outfit(id, "", emptyList()), messages)

    init {
        scope.launch {
            env.wardrobe.observeItems(WardrobeFilter(ownership = emptySet())).collect {
                items = it.associateBy { i -> i.id }.toImmutableMap()
                sync()
            }
        }
        scope.launch {
            env.wardrobe.observeOutfit(id).collect {
                outfit = it
                loaded = true
                sync()
            }
        }
        scope.launch {
            env.wardrobe
                .observeOutfit(id)
                .map { it?.previews?.firstOrNull() }
                .distinctUntilChanged()
                .flatMapLatest { key ->
                    if (key == null) flowOf(null) else env.renders.observe(key)
                }
                .collect { latest = it }
        }
        scope.launch { env.prefs.generationEnabled.collect { generationEnabled = it } }
        // A finished run lands on the AI preview tab once.
        scope.launch {
            snapshotFlow { generation.run is RunState.Done }
                .distinctUntilChanged()
                .collect { done ->
                    if (done) tab = OutfitTab.AiPreview
                }
        }
    }

    private fun sync() {
        val o = outfit ?: return
        generation.updateSubject(
            GenSubject.Outfit(o.id, o.name, o.pieces.mapNotNull { items[it.itemId] })
        )
    }

    val pieceItems: List<WardrobeItem>
        get() = outfit?.pieces?.mapNotNull { items[it.itemId] }.orEmpty()

    /**
     * The preview on screen: a run that just finished (with its reveal), else the newest saved one.
     */
    val shown: GenerationResult?
        get() = (generation.run as? RunState.Done)?.result ?: latest

    val justMade: Boolean
        get() = generation.run is RunState.Done

    /** "3 items · Saved 24 Aug 2026". */
    val subtitle: String?
        get() {
            val o = outfit ?: return null
            return "${WardrobeFormat.count(o.pieces.size, "item")} · Saved ${WardrobeFormat.date(o.updatedAtMillis)}"
        }

    /**
     * Details line for an on-you preview: "On you · reference from 12 Mar 2026", or null and
     * [earlierReference] when the reference has changed since.
     */
    fun referenceLine(r: GenerationResult): String? {
        val rev = r.record.referenceRevision ?: return null
        val current = generation.references.firstOrNull { it.slot == ReferenceSlot.FullBody }
        return if (current != null && current.revision == rev)
            "On you · reference from ${WardrobeFormat.date(current.updatedAtMillis)}"
        else null
    }

    fun earlierReference(r: GenerationResult): Boolean {
        val rev = r.record.referenceRevision ?: return false
        val current = generation.references.firstOrNull { it.slot == ReferenceSlot.FullBody }
        return current == null || current.revision != rev
    }

    /** "Redo with current": the choice sheet with the current reference included. */
    fun redoWithCurrent() {
        generation.updateInclude(true)
        generation.openChoice()
    }

    fun selectTab(t: OutfitTab) {
        tab = t
    }

    fun delete() {
        scope.launch {
            when (val r = env.wardrobe.deleteOutfit(id)) {
                is Outcome.Success -> removed = r.value
                is Outcome.Failure -> messages.post("Couldn't delete this outfit.")
            }
        }
    }

    fun undoDelete() {
        val t = removed ?: return
        scope.launch { if (env.wardrobe.undo(t) is Outcome.Success) removed = null }
    }
}
