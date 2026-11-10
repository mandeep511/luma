package app.luma.feature.wardrobe.data.fake

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.WardrobeFilter
import app.luma.core.data.api.WardrobeRepository
import app.luma.core.data.api.WardrobeScope
import app.luma.core.model.CandidateDecision
import app.luma.core.model.CutoutRef
import app.luma.core.model.GarmentCategory
import app.luma.core.model.GarmentObservation
import app.luma.core.model.ImageQuery
import app.luma.core.model.ItemView
import app.luma.core.model.ItemViewKind
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.ObservationId
import app.luma.core.model.ObservationStatus
import app.luma.core.model.Outfit
import app.luma.core.model.OutfitId
import app.luma.core.model.OutfitPiece
import app.luma.core.model.Ownership
import app.luma.core.model.UndoToken
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [WardrobeRepository]: whole-snapshot emissions, fresh lists per change (the model
 * immutability contract), and real undo for every reversible command. Main-safe because it never
 * blocks. Not a performance reference; the real one is Room-backed in :core:data.
 */
class FakeWardrobeRepository(
    items: List<WardrobeItem> = WardrobeSamples.items,
    observations: List<GarmentObservation> = WardrobeSamples.observations,
    candidates: List<GarmentObservation> = emptyList(),
    outfits: List<Outfit> = WardrobeSamples.outfits,
    private val now: () -> Long = { WardrobeSamples.GOA_DAY },
) : WardrobeRepository {
    private data class State(
        val items: List<WardrobeItem>,
        val observations: List<GarmentObservation>,
        val outfits: List<Outfit>,
    )

    private val state = MutableStateFlow(State(items, observations + candidates, outfits))
    private val ids = AtomicLong(10_000)
    private val undos = HashMap<Long, State>()

    /** Observations a [scan] adds (the "scanner" output). Tests may replace it. */
    var scanResult: List<GarmentObservation> = WardrobeSamples.candidates

    /** Puts [list] straight into the candidate tray (as if a scan had finished). */
    fun seedCandidates(list: List<GarmentObservation>) {
        state.update { s ->
            val known = s.observations.mapTo(HashSet()) { it.id }
            s.copy(observations = s.observations + list.filter { it.id !in known })
        }
    }

    /** Scopes passed to [scan], newest last. */
    val scans = ArrayList<WardrobeScope>()

    private fun snapshot(before: State): UndoToken {
        val token = ids.incrementAndGet()
        synchronized(undos) { undos[token] = before }
        return UndoToken(token)
    }

    private inline fun change(block: (State) -> State): UndoToken {
        var before: State? = null
        state.update { s ->
            before = s
            block(s)
        }
        return snapshot(before!!)
    }

    override fun observeItems(filter: WardrobeFilter): Flow<List<WardrobeItem>> =
        state
            .map { s -> s.items.filter { it.matches(filter) }.sortedBy { it.createdAtMillis } }
            .distinctUntilChanged()

    private fun WardrobeItem.matches(f: WardrobeFilter): Boolean =
        (f.categories.isEmpty() || category in f.categories) &&
            (f.ownership.isEmpty() || ownership in f.ownership) &&
            (f.text.isNullOrBlank() ||
                name.contains(f.text!!, ignoreCase = true) ||
                (customCategoryLabel?.contains(f.text!!, ignoreCase = true) == true))

    override fun observeItem(id: WardrobeItemId): Flow<WardrobeItem?> =
        state.map { s -> s.items.firstOrNull { it.id == id } }.distinctUntilChanged()

    override fun observeObservations(item: WardrobeItemId): Flow<List<GarmentObservation>> =
        state
            .map { s ->
                s.observations.filter {
                    it.itemId == item && it.status == ObservationStatus.Confirmed
                }
            }
            .distinctUntilChanged()

    override fun observeCandidates(): Flow<List<GarmentObservation>> =
        state
            .map { s -> s.observations.filter { it.status == ObservationStatus.Candidate } }
            .distinctUntilChanged()

    override suspend fun scan(scope: WardrobeScope): Outcome<Unit> {
        scans += scope
        state.update { s ->
            val known = s.observations.mapTo(HashSet()) { it.id }
            s.copy(observations = s.observations + scanResult.filter { it.id !in known })
        }
        return Outcome.Success(Unit)
    }

    override suspend fun decide(
        observation: ObservationId,
        decision: CandidateDecision,
    ): Outcome<UndoToken> {
        val obs =
            state.value.observations.firstOrNull { it.id == observation }
                ?: return Outcome.Failure(LumaError.NotFound)
        val token = change { s ->
            when (decision) {
                is CandidateDecision.Add -> {
                    val id = WardrobeItemId(ids.incrementAndGet())
                    val item = newItem(id, obs, decision.category, decision.name)
                    s.copy(
                        items = s.items + item,
                        observations =
                            s.observations.replace(observation) {
                                it.copy(status = ObservationStatus.Confirmed, itemId = id)
                            },
                    )
                }
                is CandidateDecision.SameAs ->
                    s.copy(
                        items =
                            s.items.map {
                                if (it.id == decision.item)
                                    it.copy(seenInPhotos = it.seenInPhotos + 1)
                                else it
                            },
                        observations =
                            s.observations.replace(observation) {
                                it.copy(
                                    status = ObservationStatus.Confirmed,
                                    itemId = decision.item,
                                )
                            },
                    )
                CandidateDecision.NotMine ->
                    s.copy(
                        observations =
                            s.observations.replace(observation) {
                                it.copy(status = ObservationStatus.NotMine)
                            }
                    )
                CandidateDecision.NotClothing ->
                    s.copy(
                        observations =
                            s.observations.replace(observation) {
                                it.copy(status = ObservationStatus.NotClothing)
                            }
                    )
            }
        }
        return Outcome.Success(token)
    }

    private fun newItem(
        id: WardrobeItemId,
        obs: GarmentObservation,
        category: GarmentCategory,
        name: String?,
    ): WardrobeItem {
        val t = now()
        val cover = obs.cutout
        return WardrobeItem(
            id = id,
            name = name?.takeIf { it.isNotBlank() } ?: defaultName(category),
            category = category,
            customCategoryLabel = null,
            ownership = Ownership.Owned,
            cover = cover,
            views = listOfNotNull(cover?.let { ItemView(ItemViewKind.Worn, it) }),
            colorArgb = null,
            notes = null,
            seenInPhotos = 1,
            createdAtMillis = t,
            updatedAtMillis = t,
        )
    }

    private fun defaultName(category: GarmentCategory): String =
        category.name.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase().replaceFirstChar {
            it.uppercase()
        }

    override suspend fun addFromPhoto(
        mediaId: MediaId,
        box: NormBox,
        category: GarmentCategory,
        name: String?,
    ): Outcome<WardrobeItemId> {
        val id = WardrobeItemId(ids.incrementAndGet())
        val cutout = CutoutRef("photo/${id.value}", 1, 800, 800, mediaId, box)
        val obs =
            GarmentObservation(
                ObservationId(ids.incrementAndGet()),
                mediaId,
                box,
                category,
                null,
                ObservationStatus.Confirmed,
                id,
                null,
                cutout,
            )
        state.update { s ->
            s.copy(
                items = s.items + newItem(id, obs, category, name),
                observations = s.observations + obs,
            )
        }
        return Outcome.Success(id)
    }

    override suspend fun update(
        id: WardrobeItemId,
        name: String?,
        category: GarmentCategory?,
        customCategoryLabel: String?,
        ownership: Ownership?,
        notes: String?,
    ): Outcome<Unit> {
        if (state.value.items.none { it.id == id }) return Outcome.Failure(LumaError.NotFound)
        state.update { s ->
            s.copy(
                items =
                    s.items.map {
                        if (it.id != id) it
                        else
                            it.copy(
                                name = name ?: it.name,
                                category = category ?: it.category,
                                customCategoryLabel = customCategoryLabel ?: it.customCategoryLabel,
                                ownership = ownership ?: it.ownership,
                                notes = notes ?: it.notes,
                                updatedAtMillis = now(),
                            )
                    }
            )
        }
        return Outcome.Success(Unit)
    }

    override suspend fun setCover(id: WardrobeItemId, cover: CutoutRef): Outcome<Unit> {
        state.update { s ->
            s.copy(items = s.items.map { if (it.id == id) it.copy(cover = cover) else it })
        }
        return Outcome.Success(Unit)
    }

    override suspend fun addView(
        id: WardrobeItemId,
        observation: ObservationId,
        kind: ItemViewKind,
    ): Outcome<Unit> {
        val cutout =
            state.value.observations.firstOrNull { it.id == observation }?.cutout
                ?: return Outcome.Failure(LumaError.NotFound)
        state.update { s ->
            s.copy(
                items =
                    s.items.map {
                        if (it.id == id) it.copy(views = it.views + ItemView(kind, cutout)) else it
                    }
            )
        }
        return Outcome.Success(Unit)
    }

    override suspend fun merge(from: WardrobeItemId, into: WardrobeItemId): Outcome<UndoToken> {
        val s0 = state.value
        val a = s0.items.firstOrNull { it.id == from } ?: return Outcome.Failure(LumaError.NotFound)
        if (s0.items.none { it.id == into }) return Outcome.Failure(LumaError.NotFound)
        val token = change { s ->
            s.copy(
                items =
                    s.items
                        .filter { it.id != from }
                        .map {
                            if (it.id == into)
                                it.copy(
                                    seenInPhotos = it.seenInPhotos + a.seenInPhotos,
                                    views = it.views + a.views,
                                )
                            else it
                        },
                observations =
                    s.observations.map { if (it.itemId == from) it.copy(itemId = into) else it },
                outfits =
                    s.outfits.map { o ->
                        o.copy(
                            pieces =
                                o.pieces.map { p ->
                                    if (p.itemId == from) p.copy(itemId = into) else p
                                }
                        )
                    },
            )
        }
        return Outcome.Success(token)
    }

    override suspend fun delete(id: WardrobeItemId): Outcome<UndoToken> {
        if (state.value.items.none { it.id == id }) return Outcome.Failure(LumaError.NotFound)
        val token = change { s ->
            s.copy(
                items = s.items.filter { it.id != id },
                outfits =
                    s.outfits.map { o -> o.copy(pieces = o.pieces.filter { it.itemId != id }) },
            )
        }
        return Outcome.Success(token)
    }

    override suspend fun findMyVersion(
        query: ImageQuery,
        category: GarmentCategory?,
    ): Outcome<List<WardrobeItemId>> {
        val slot = category?.slot
        return Outcome.Success(
            state.value.items
                .filter { slot == null || it.category.slot == slot }
                .filter { it.cover?.sourceMediaId != query.mediaId }
                .take(6)
                .map { it.id }
        )
    }

    override fun observeOutfits(): Flow<List<Outfit>> =
        state
            .map { s -> s.outfits.sortedByDescending { it.updatedAtMillis } }
            .distinctUntilChanged()

    override fun observeOutfit(id: OutfitId): Flow<Outfit?> =
        state.map { s -> s.outfits.firstOrNull { it.id == id } }.distinctUntilChanged()

    override suspend fun saveOutfit(
        id: OutfitId?,
        name: String,
        pieces: List<OutfitPiece>,
    ): Outcome<OutfitId> {
        val t = now()
        val outId = id ?: OutfitId(ids.incrementAndGet())
        state.update { s ->
            val existing = s.outfits.firstOrNull { it.id == outId }
            val next =
                existing?.copy(name = name, pieces = pieces.toList(), updatedAtMillis = t)
                    ?: Outfit(outId, name, pieces.toList(), emptyList(), t, t)
            s.copy(outfits = s.outfits.filter { it.id != outId } + next)
        }
        return Outcome.Success(outId)
    }

    /** Links a finished render to its outfit (the real store does this inside generation). */
    fun linkPreview(id: OutfitId, render: app.luma.core.model.RenderKey) {
        state.update { s ->
            s.copy(
                outfits =
                    s.outfits.map {
                        if (it.id == id) it.copy(previews = listOf(render) + it.previews) else it
                    }
            )
        }
    }

    override suspend fun deleteOutfit(id: OutfitId): Outcome<UndoToken> {
        if (state.value.outfits.none { it.id == id }) return Outcome.Failure(LumaError.NotFound)
        return Outcome.Success(change { s -> s.copy(outfits = s.outfits.filter { it.id != id }) })
    }

    override suspend fun undo(token: UndoToken): Outcome<Unit> {
        val before =
            synchronized(undos) { undos.remove(token.value) }
                ?: return Outcome.Failure(LumaError.NotFound)
        state.value = before
        return Outcome.Success(Unit)
    }

    private inline fun List<GarmentObservation>.replace(
        id: ObservationId,
        f: (GarmentObservation) -> GarmentObservation,
    ): List<GarmentObservation> = map { if (it.id == id) f(it) else it }
}
