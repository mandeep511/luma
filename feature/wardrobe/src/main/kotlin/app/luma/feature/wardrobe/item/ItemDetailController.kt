package app.luma.feature.wardrobe.item

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.common.Outcome
import app.luma.core.data.api.WardrobeFilter
import app.luma.core.model.GarmentCategory
import app.luma.core.model.GarmentObservation
import app.luma.core.model.ImageQuery
import app.luma.core.model.Ownership
import app.luma.core.model.UndoToken
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.generation.GenSubject
import app.luma.feature.wardrobe.generation.GenerationController
import app.luma.feature.wardrobe.ui.WardrobeMessages
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Source, Cutout and Studio are distinct representations; Cutout is the default (spec 15). */
enum class Representation {
    Source,
    Cutout,
    Studio,
}

/**
 * Item detail (screen 15): the real evidence beside an optional, labelled studio preview. "Seen in
 * N photos" counts confirmed observations, never inferred wears. Removing the item keeps its photos
 * and offers Undo in place.
 */
@Stable
class ItemDetailController(
    private val env: WardrobeEnvironment,
    private val scope: CoroutineScope,
    val id: WardrobeItemId,
) {
    val messages = WardrobeMessages()

    var item: WardrobeItem? by mutableStateOf(null)
        private set

    var loaded: Boolean by mutableStateOf(false)
        private set

    var observations: ImmutableList<GarmentObservation> by mutableStateOf(persistentListOf())
        private set

    var representation: Representation by mutableStateOf(Representation.Cutout)
        private set

    /** Which observation the Source view shows. */
    var sourceIndex: Int by mutableStateOf(0)
        private set

    /** Find similar results; null until asked. */
    var similar: ImmutableList<WardrobeItem>? by mutableStateOf(null)
        private set

    var generationEnabled: Boolean by mutableStateOf(false)
        private set

    /** Created with the first emission of the item; the studio preview runs through it. */
    var generation: GenerationController? by mutableStateOf(null)
        private set

    /** Set after Remove; the screen shows the removed state with Undo. */
    var removed: UndoToken? by mutableStateOf(null)
        private set

    var renaming: Boolean by mutableStateOf(false)
    var ownershipOpen: Boolean by mutableStateOf(false)
    var categoryOpen: Boolean by mutableStateOf(false)

    init {
        scope.launch {
            env.wardrobe.observeItem(id).collect { value ->
                item = value
                loaded = true
                if (value != null) {
                    val g = generation
                    if (g == null)
                        generation =
                            GenerationController(env, scope, GenSubject.Item(value), messages)
                    else g.updateSubject(GenSubject.Item(value))
                }
            }
        }
        scope.launch {
            env.wardrobe.observeObservations(id).collect { list ->
                observations = list.toImmutableList()
                if (sourceIndex >= list.size) sourceIndex = 0
            }
        }
        scope.launch { env.prefs.generationEnabled.collect { generationEnabled = it } }
    }

    fun show(r: Representation) {
        representation = r
    }

    fun showSource(index: Int) {
        sourceIndex = index.coerceIn(0, (observations.size - 1).coerceAtLeast(0))
        representation = Representation.Source
    }

    fun rename(name: String) {
        val n = name.trim()
        renaming = false
        if (n.isEmpty() || n == item?.name) return
        scope.launch { env.wardrobe.update(id, name = n) }
    }

    fun setOwnership(o: Ownership) {
        ownershipOpen = false
        scope.launch { env.wardrobe.update(id, ownership = o) }
    }

    fun setCategory(c: GarmentCategory) {
        categoryOpen = false
        scope.launch { env.wardrobe.update(id, category = c) }
    }

    /** "Find similar": confirmed items close to this one, same category group. */
    fun findSimilar() {
        val i = item ?: return
        val cover = i.cover ?: return
        scope.launch {
            when (
                val r =
                    env.wardrobe.findMyVersion(
                        ImageQuery(cover.sourceMediaId, cover.sourceBox),
                        i.category,
                    )
            ) {
                is Outcome.Success -> {
                    val all =
                        env.wardrobe
                            .observeItems(WardrobeFilter(ownership = emptySet()))
                            .first()
                            .associateBy { it.id }
                    similar = r.value.filter { it != id }.mapNotNull { all[it] }.toImmutableList()
                }
                is Outcome.Failure -> messages.post("Couldn't look for similar items.")
            }
        }
    }

    fun remove() {
        scope.launch {
            when (val r = env.wardrobe.delete(id)) {
                is Outcome.Success -> removed = r.value
                is Outcome.Failure -> messages.post("Couldn't remove it.")
            }
        }
    }

    fun undoRemove() {
        val token = removed ?: return
        scope.launch { if (env.wardrobe.undo(token) is Outcome.Success) removed = null }
    }
}
