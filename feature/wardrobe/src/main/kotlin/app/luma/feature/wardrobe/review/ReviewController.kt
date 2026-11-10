package app.luma.feature.wardrobe.review

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.common.Outcome
import app.luma.core.data.api.WardrobeFilter
import app.luma.core.model.CandidateDecision
import app.luma.core.model.GarmentCategory
import app.luma.core.model.GarmentObservation
import app.luma.core.model.ObservationId
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId
import app.luma.feature.wardrobe.WardrobeFormat
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.ui.WardrobeMessage
import app.luma.feature.wardrobe.ui.WardrobeMessages
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The candidate tray, one at a time (screen 13). Add is a deliberate ownership confirmation; Same
 * item links to an existing item; Not mine and Not clothing are separate reasons, and none deletes
 * a photo. Every decision has Undo. The tray keeps growing while scanning runs (about 1 Hz).
 */
@Stable
class ReviewController(private val env: WardrobeEnvironment, private val scope: CoroutineScope) {
    val messages = WardrobeMessages()

    /** Null until loaded. */
    var candidates: ImmutableList<GarmentObservation>? by mutableStateOf(null)
        private set

    var items: ImmutableList<WardrobeItem> by mutableStateOf(persistentListOf())
        private set

    private var decided by mutableIntStateOf(0)

    /** Editable name and category for the current candidate. */
    var name: String by mutableStateOf("")
        private set

    var category: GarmentCategory? by mutableStateOf(null)
        private set

    var caption: String? by mutableStateOf(null)
        private set

    var sameAsOpen: Boolean by mutableStateOf(false)
    var categoryOpen: Boolean by mutableStateOf(false)
    var editingName: Boolean by mutableStateOf(false)

    var busy: Boolean by mutableStateOf(false)
        private set

    private var shownId: ObservationId? = null
    private var captionJob: Job? = null

    val current: GarmentObservation?
        get() = candidates?.firstOrNull()

    /** 1-based position and total for "1 of 8". */
    val position: Int
        get() = decided + 1

    val total: Int
        get() = decided + (candidates?.size ?: 0)

    /** The suggestion for Same item, if retrieval found one. */
    val suggested: WardrobeItem?
        get() = current?.suggestedItemId?.let { id -> items.firstOrNull { it.id == id } }

    init {
        scope.launch {
            env.wardrobe.observeCandidates().collect { list ->
                candidates = list.toImmutableList()
                onCurrentChanged(list.firstOrNull())
            }
        }
        scope.launch {
            env.wardrobe.observeItems(WardrobeFilter(ownership = emptySet())).collect {
                items = it.toImmutableList()
            }
        }
    }

    private fun onCurrentChanged(obs: GarmentObservation?) {
        if (obs?.id == shownId) return
        shownId = obs?.id
        category = obs?.category
        name = obs?.category?.let { WardrobeFormat.category(it) } ?: ""
        editingName = false
        caption = null
        captionJob?.cancel()
        if (obs != null) captionJob = scope.launch { caption = env.media.caption(obs.mediaId) }
    }

    fun rename(value: String) {
        name = value
    }

    fun chooseCategory(c: GarmentCategory) {
        val wasDefault = category?.let { WardrobeFormat.category(it) } == name || name.isBlank()
        category = c
        if (wasDefault) name = WardrobeFormat.category(c)
        categoryOpen = false
    }

    /** Add item: needs a category (the picker opens when the detector abstained). */
    fun add() {
        val c = category
        if (c == null) {
            categoryOpen = true
            return
        }
        val label = name.trim().ifEmpty { WardrobeFormat.category(c) }
        decide(CandidateDecision.Add(c, label), "Added $label")
    }

    fun sameAs(item: WardrobeItemId) {
        sameAsOpen = false
        val target = items.firstOrNull { it.id == item }?.name ?: "item"
        decide(CandidateDecision.SameAs(item), "Linked to $target")
    }

    fun notMine() = decide(CandidateDecision.NotMine, "Marked not yours")

    fun notClothing() = decide(CandidateDecision.NotClothing, "Marked not clothing")

    private fun decide(decision: CandidateDecision, done: String) {
        val obs = current ?: return
        if (busy) return
        busy = true
        scope.launch {
            when (val r = env.wardrobe.decide(obs.id, decision)) {
                is Outcome.Success -> {
                    decided++
                    messages.post(
                        WardrobeMessage(
                            text = done,
                            actionLabel = "Undo",
                            undo = {
                                if (env.wardrobe.undo(r.value) is Outcome.Success)
                                    decided = (decided - 1).coerceAtLeast(0)
                            },
                        )
                    )
                }
                is Outcome.Failure -> messages.post("Couldn't save that. Try again.")
            }
            busy = false
        }
    }
}
