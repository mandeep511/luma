package app.luma.feature.wardrobe.capsule

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.data.api.WardrobeFilter
import app.luma.core.model.GarmentSlot
import app.luma.core.model.Outfit
import app.luma.core.model.OutfitId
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** One line of the packing list: an item and the chosen outfits that use it. */
@Immutable data class PackLine(val item: WardrobeItem, val outfits: ImmutableList<OutfitId>)

/** A group of the packing list ("Tops"). */
@Immutable data class PackGroup(val slot: GarmentSlot, val lines: ImmutableList<PackLine>)

/** Pure capsule maths: deduplicated pieces, reuse counts, grouped by slot. Unit-tested. */
object Capsule {
    fun pack(outfits: List<Outfit>, items: Map<WardrobeItemId, WardrobeItem>): List<PackGroup> {
        val uses = LinkedHashMap<WardrobeItemId, MutableList<OutfitId>>()
        for (o in outfits) for (p in o.pieces) uses
            .getOrPut(p.itemId) { ArrayList() }
            .let { if (o.id !in it) it += o.id }
        return uses.entries
            .mapNotNull { (id, os) -> items[id]?.let { PackLine(it, os.toImmutableList()) } }
            .groupBy { it.item.category.slot }
            .entries
            .sortedBy { it.key.ordinal }
            .map { (slot, lines) ->
                PackGroup(
                    slot,
                    lines
                        .sortedWith(
                            compareByDescending<PackLine> { it.outfits.size }
                                .thenBy { it.item.name }
                        )
                        .toImmutableList(),
                )
            }
    }
}

/**
 * Trip capsule and packing view (spec screen 17 "Outfit collections expose trip capsule and packing
 * views"; wardrobe-research P1). Pieces are deduplicated across the chosen outfits, most-reused
 * first; ticking a line marks it packed.
 *
 * TODO(contract): packed ticks live for this screen's lifetime; persisting a capsule needs a
 *   `WardrobeRepository` collection type.
 */
@Stable
class CapsuleController(
    private val env: WardrobeEnvironment,
    private val scope: CoroutineScope,
    val ids: List<OutfitId>,
) {
    val messages = WardrobeMessages()

    var outfits: ImmutableList<Outfit>? by mutableStateOf(null)
        private set

    var items: ImmutableMap<WardrobeItemId, WardrobeItem> by mutableStateOf(persistentMapOf())
        private set

    var groups: ImmutableList<PackGroup> by mutableStateOf(persistentListOf())
        private set

    var packed: ImmutableSet<WardrobeItemId> by mutableStateOf(persistentSetOf())
        private set

    init {
        scope.launch {
            combine(
                    env.wardrobe.observeOutfits(),
                    env.wardrobe.observeItems(WardrobeFilter(ownership = emptySet())),
                ) { o, i ->
                    o.filter { it.id in ids } to i.associateBy { it.id }
                }
                .collect { (o, i) ->
                    outfits = o.toImmutableList()
                    items = i.toImmutableMap()
                    groups = Capsule.pack(o, i).toImmutableList()
                }
        }
    }

    val pieceCount: Int
        get() = groups.sumOf { it.lines.size }

    fun togglePacked(id: WardrobeItemId) {
        packed = (if (id in packed) packed - id else packed + id).toImmutableSet()
    }
}
