package app.luma.feature.wardrobe.outfit

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.common.Outcome
import app.luma.core.data.api.WardrobeFilter
import app.luma.core.model.GarmentSlot
import app.luma.core.model.NormRect
import app.luma.core.model.OutfitId
import app.luma.core.model.OutfitPiece
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.generation.GenSubject
import app.luma.feature.wardrobe.generation.GenerationController
import app.luma.feature.wardrobe.ui.WardrobeMessages
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Outfit builder (screen 16): exact cutouts on a canvas, a local tray, one-tap placement, Pin and
 * Swap selected, Pin rest. Useful immediately with generation off; Save never waits for (or is
 * blocked by) a preview, and a cancelled or failed preview leaves the collage and selection as is.
 *
 * Pure editing logic lives in [OutfitEdits] so it is unit-tested without coroutines.
 */
@Stable
class BuilderController(
    private val env: WardrobeEnvironment,
    private val scope: CoroutineScope,
    outfitId: OutfitId?,
    seed: List<WardrobeItemId>,
) {
    val messages = WardrobeMessages()

    var outfitId: OutfitId? by mutableStateOf(outfitId)
        private set

    private var outfitName: String by mutableStateOf("New outfit")

    var name: String
        get() = outfitName
        set(value) {
            if (outfitName == value) return
            outfitName = value
            dirty = true
            syncSubject()
        }

    var pieces: ImmutableList<OutfitPiece> by mutableStateOf(persistentListOf())
        private set

    var items: ImmutableMap<WardrobeItemId, WardrobeItem> by mutableStateOf(persistentMapOf())
        private set

    var selected: WardrobeItemId? by mutableStateOf(null)
        private set

    var saving: Boolean by mutableStateOf(false)
        private set

    /** Unsaved edits exist (Back asks before discarding). */
    var dirty: Boolean by mutableStateOf(false)
        private set

    var generationEnabled: Boolean by mutableStateOf(false)
        private set

    var referenceSkipped: Boolean by mutableStateOf(false)
        private set

    /** Tray-local pickers: Add item (any slot) and Swap selected (same slot, plus one-pieces). */
    var addOpen: Boolean by mutableStateOf(false)
    var swapOpen: Boolean by mutableStateOf(false)
    var nameOpen: Boolean by mutableStateOf(false)

    val generation: GenerationController =
        GenerationController(
            env,
            scope,
            GenSubject.Outfit(outfitId, "New outfit", emptyList()),
            messages,
        )

    private var loaded = false

    init {
        scope.launch {
            env.wardrobe.observeItems(WardrobeFilter(ownership = emptySet())).collect { list ->
                items = list.associateBy { it.id }.toImmutableMap()
                if (!loaded) {
                    loaded = true
                    val existing = outfitId?.let { env.wardrobe.observeOutfit(it).first() }
                    if (existing != null) {
                        name = existing.name
                        pieces = existing.pieces.toImmutableList()
                        dirty = false
                    } else {
                        pieces =
                            OutfitEdits.addAll(persistentListOf(), seed, ::slotOf).toImmutableList()
                        dirty = seed.isNotEmpty()
                    }
                }
                // Items removed elsewhere leave the canvas.
                if (pieces.any { it.itemId !in items })
                    pieces = pieces.filter { it.itemId in items }.toImmutableList()
                syncSubject()
            }
        }
        scope.launch { env.prefs.generationEnabled.collect { generationEnabled = it } }
        scope.launch { env.prefs.referenceSetupSkipped.collect { referenceSkipped = it } }
    }

    private fun slotOf(id: WardrobeItemId): GarmentSlot? = items[id]?.category?.slot

    val pieceItems: List<WardrobeItem>
        get() = pieces.mapNotNull { items[it.itemId] }

    val selectedItem: WardrobeItem?
        get() = selected?.let { items[it] }

    private fun edit(next: List<OutfitPiece>) {
        if (next == pieces) return
        pieces = next.toImmutableList()
        dirty = true
        syncSubject()
    }

    private fun syncSubject() {
        generation.updateSubject(GenSubject.Outfit(outfitId, name, pieceItems))
    }

    /** Tap a piece: select it (reveals Pin and Swap); tap again to clear. */
    fun select(id: WardrobeItemId) {
        selected = if (selected == id) null else id
    }

    fun add(id: WardrobeItemId) {
        addOpen = false
        edit(OutfitEdits.addAll(pieces, listOf(id), ::slotOf))
    }

    fun remove(id: WardrobeItemId) {
        if (selected == id) selected = null
        edit(OutfitEdits.remove(pieces, id, ::slotOf))
    }

    fun togglePin(id: WardrobeItemId) = edit(OutfitEdits.togglePin(pieces, id))

    /** Pins everything except the selected piece. */
    fun pinRest() {
        val s = selected ?: return
        edit(OutfitEdits.pinRest(pieces, s))
    }

    /**
     * Candidates for Swap: same slot; tops and bottoms also offer one-pieces (Pin rest
     * alternatives).
     */
    fun swapCandidates(): List<WardrobeItem> {
        val sel = selectedItem ?: return emptyList()
        val inOutfit = pieces.mapTo(HashSet()) { it.itemId }
        val slots = OutfitEdits.swapSlots(sel.category.slot)
        return items.values.filter { it.id !in inOutfit && it.category.slot in slots }
    }

    fun swap(to: WardrobeItemId) {
        val from = selected ?: return
        swapOpen = false
        edit(OutfitEdits.swap(pieces, from, to, ::slotOf))
        selected = to
    }

    /** Save is always available, including while a preview is being made. */
    fun save(onSaved: (OutfitId) -> Unit = {}) {
        if (pieces.isEmpty() || saving) return
        val savedName = name.trim().ifEmpty { "Outfit" }
        val savedPieces = pieces
        saving = true
        scope.launch {
            try {
                when (val r = env.wardrobe.saveOutfit(outfitId, savedName, savedPieces)) {
                    is Outcome.Success -> {
                        outfitId = r.value
                        dirty = pieces != savedPieces || name.trim().ifEmpty { "Outfit" } != savedName
                        syncSubject()
                        messages.post(if (dirty) "Saved $savedName. Your new edits aren't saved yet." else "Saved $savedName")
                        if (!dirty) onSaved(r.value)
                    }
                    is Outcome.Failure -> messages.post("Couldn't save. Your outfit is still here.")
                }
            } finally {
                saving = false
            }
        }
    }
}

/** Pure outfit edits. Placements are recomputed by [CollageLayout] after every change. */
object OutfitEdits {
    fun addAll(
        pieces: List<OutfitPiece>,
        ids: List<WardrobeItemId>,
        slotOf: (WardrobeItemId) -> GarmentSlot?,
    ): List<OutfitPiece> {
        val have = pieces.mapTo(HashSet()) { it.itemId }
        val added =
            ids.distinct()
                .filter { it !in have }
                .map { OutfitPiece(it, NormRect.Full, 0, pinned = false) }
        if (added.isEmpty()) return pieces
        return CollageLayout.relayout(pieces + added, slotOf)
    }

    fun remove(
        pieces: List<OutfitPiece>,
        id: WardrobeItemId,
        slotOf: (WardrobeItemId) -> GarmentSlot?,
    ): List<OutfitPiece> = CollageLayout.relayout(pieces.filter { it.itemId != id }, slotOf)

    fun togglePin(pieces: List<OutfitPiece>, id: WardrobeItemId): List<OutfitPiece> = pieces.map {
        if (it.itemId == id) it.copy(pinned = !it.pinned) else it
    }

    fun pinRest(pieces: List<OutfitPiece>, selected: WardrobeItemId): List<OutfitPiece> =
        pieces.map {
            it.copy(pinned = it.itemId != selected)
        }

    fun swapSlots(slot: GarmentSlot): Set<GarmentSlot> =
        when (slot) {
            GarmentSlot.Top,
            GarmentSlot.Bottom -> setOf(slot, GarmentSlot.OnePiece)
            GarmentSlot.OnePiece -> setOf(GarmentSlot.OnePiece, GarmentSlot.Top, GarmentSlot.Bottom)
            else -> setOf(slot)
        }

    /**
     * Replaces [from] with [to]. Swapping a top or bottom for a one-piece also removes the other
     * unpinned top/bottom (the one-piece takes both places); pinned pieces always stay.
     */
    fun swap(
        pieces: List<OutfitPiece>,
        from: WardrobeItemId,
        to: WardrobeItemId,
        slotOf: (WardrobeItemId) -> GarmentSlot?,
    ): List<OutfitPiece> {
        val target = slotOf(to)
        val kept = pieces.filter { p ->
            if (p.itemId == from) return@filter false
            if (target == GarmentSlot.OnePiece && !p.pinned) {
                val s = slotOf(p.itemId)
                s != GarmentSlot.Top && s != GarmentSlot.Bottom && s != GarmentSlot.OnePiece
            } else true
        }
        val index =
            pieces.indexOfFirst { it.itemId == from }.coerceAtLeast(0).coerceAtMost(kept.size)
        val next =
            kept.toMutableList().apply {
                add(index, OutfitPiece(to, NormRect.Full, 0, pinned = false))
            }
        return CollageLayout.relayout(next, slotOf)
    }
}
