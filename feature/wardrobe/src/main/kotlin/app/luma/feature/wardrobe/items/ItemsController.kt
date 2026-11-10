package app.luma.feature.wardrobe.items

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.data.api.WardrobeFilter
import app.luma.core.model.GarmentCategory
import app.luma.core.model.GarmentSlot
import app.luma.core.model.Outfit
import app.luma.core.model.OutfitId
import app.luma.core.model.Ownership
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.ui.WardrobeMessages
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

enum class WardrobeTab {
    Items,
    Outfits,
}

/**
 * Wardrobe home (screen 14): Items and Outfits are the only local destinations. Filters narrow the
 * grid (category group, Owned / Borrowed / Retired, text); selection opens a temporary outfit tray
 * and leaves when the tray is used or cleared. In Outfits, selection picks outfits for a trip
 * capsule.
 */
@Stable
@OptIn(ExperimentalCoroutinesApi::class)
class ItemsController(private val env: WardrobeEnvironment, private val scope: CoroutineScope) {
    val messages = WardrobeMessages()

    var tab: WardrobeTab by mutableStateOf(WardrobeTab.Items)
        private set

    var slots: ImmutableSet<GarmentSlot> by mutableStateOf(persistentSetOf())
        private set

    var ownership: ImmutableSet<Ownership> by mutableStateOf(DefaultOwnership)
        private set

    var query: String by mutableStateOf("")
        private set

    var searchOpen: Boolean by mutableStateOf(false)
        private set

    var filtersOpen: Boolean by mutableStateOf(false)

    /** Null until the first emission (skeleton), then the filtered grid. */
    var items: ImmutableList<WardrobeItem>? by mutableStateOf(null)
        private set

    var outfits: ImmutableList<Outfit>? by mutableStateOf(null)
        private set

    /** Every item incl. retired, for outfit collages. */
    var allItems: ImmutableMap<WardrobeItemId, WardrobeItem> by mutableStateOf(persistentMapOf())
        private set

    var candidateCount: Int by mutableStateOf(0)
        private set

    /** Selection tray (Items) in tap order. Non-null while selecting. */
    var selection: ImmutableList<WardrobeItemId>? by mutableStateOf(null)
        private set

    /** Outfits chosen for a trip capsule. Non-null while selecting. */
    var outfitSelection: ImmutableList<OutfitId>? by mutableStateOf(null)
        private set

    private val filter = MutableStateFlow(WardrobeFilter())

    val filtered: Boolean
        get() = slots.isNotEmpty() || ownership != DefaultOwnership || query.isNotBlank()

    init {
        scope.launch {
            filter
                .flatMapLatest { env.wardrobe.observeItems(it) }
                .collect { items = it.toImmutableList() }
        }
        scope.launch {
            env.wardrobe.observeItems(WardrobeFilter(ownership = emptySet())).collect { list ->
                allItems = list.associateBy { it.id }.toImmutableMap()
            }
        }
        scope.launch { env.wardrobe.observeOutfits().collect { outfits = it.toImmutableList() } }
        scope.launch { env.wardrobe.observeCandidates().collect { candidateCount = it.size } }
    }

    private fun refilter() {
        val categories: Set<GarmentCategory> =
            if (slots.isEmpty()) emptySet()
            else GarmentCategory.entries.filterTo(HashSet()) { it.slot in slots }
        filter.value =
            WardrobeFilter(
                categories = categories,
                ownership = ownership,
                text = query.takeIf { it.isNotBlank() },
            )
    }

    fun selectTab(t: WardrobeTab) {
        if (t == tab) return
        tab = t
        selection = null
        outfitSelection = null
    }

    /** Quick category choice from "All items ⌄": one group, or all (null). */
    fun showOnly(slot: GarmentSlot?) {
        slots = if (slot == null) persistentSetOf() else persistentSetOf(slot)
        refilter()
    }

    fun toggleSlot(slot: GarmentSlot) {
        slots = (if (slot in slots) slots - slot else slots + slot).toImmutableSet()
        refilter()
    }

    fun toggleOwnership(o: Ownership) {
        val next = if (o in ownership) ownership - o else ownership + o
        ownership = next.ifEmpty { DefaultOwnership }.toImmutableSet()
        refilter()
    }

    fun clearFilters() {
        slots = persistentSetOf()
        ownership = DefaultOwnership
        query = ""
        refilter()
    }

    fun openSearch(open: Boolean) {
        searchOpen = open
        if (!open && query.isNotEmpty()) {
            query = ""
            refilter()
        }
    }

    fun updateQuery(q: String) {
        query = q
        refilter()
    }

    /** "Create outfit": opens the tray empty; tapping items fills it. */
    fun startSelection(first: WardrobeItemId? = null) {
        selection = if (first == null) persistentListOf() else persistentListOf(first)
    }

    fun toggle(id: WardrobeItemId) {
        val s = selection ?: return
        selection = (if (id in s) s - id else s + id).toImmutableList()
    }

    fun endSelection() {
        selection = null
    }

    fun startOutfitSelection(first: OutfitId? = null) {
        outfitSelection = if (first == null) persistentListOf() else persistentListOf(first)
    }

    fun toggleOutfit(id: OutfitId) {
        val s = outfitSelection ?: return
        outfitSelection = (if (id in s) s - id else s + id).toImmutableList()
    }

    fun endOutfitSelection() {
        outfitSelection = null
    }

    companion object {
        val DefaultOwnership: ImmutableSet<Ownership> =
            persistentSetOf(Ownership.Owned, Ownership.Borrowed)

        /** Groups offered by the category filter, in wardrobe order. */
        val FilterSlots: ImmutableList<GarmentSlot> =
            persistentListOf(
                GarmentSlot.Top,
                GarmentSlot.Bottom,
                GarmentSlot.OnePiece,
                GarmentSlot.Outerwear,
                GarmentSlot.Drape,
                GarmentSlot.Footwear,
                GarmentSlot.Bag,
                GarmentSlot.Jewellery,
                GarmentSlot.Headwear,
                GarmentSlot.Accessory,
            )
    }
}
