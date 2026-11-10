package app.luma.core.data.wardrobe

import androidx.room3.withWriteTransaction
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.WardrobeFilter
import app.luma.core.data.api.WardrobeRepository
import app.luma.core.data.api.WardrobeScope
import app.luma.core.data.library.PageSql
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.people.PeopleConsent
import app.luma.core.data.toItem
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.guarded
import app.luma.core.data.util.throttleLatest
import app.luma.core.data.wardrobe.CutoutStore.Companion.toRef
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.CutoutEntity
import app.luma.core.database.model.GarmentObservationEntity
import app.luma.core.database.model.OutfitEntity
import app.luma.core.database.model.OutfitPieceEntity
import app.luma.core.database.model.OutfitPreviewEntity
import app.luma.core.database.model.WardrobeItemEntity
import app.luma.core.database.model.WardrobeScanEntity
import app.luma.core.database.model.WardrobeViewEntity
import app.luma.core.model.CandidateDecision
import app.luma.core.model.CutoutRef
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.GarmentCategory
import app.luma.core.model.GarmentObservation
import app.luma.core.model.ImageQuery
import app.luma.core.model.ItemView
import app.luma.core.model.ItemViewKind
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.NormRect
import app.luma.core.model.ObservationId
import app.luma.core.model.ObservationStatus
import app.luma.core.model.Outfit
import app.luma.core.model.OutfitId
import app.luma.core.model.OutfitPiece
import app.luma.core.model.Ownership
import app.luma.core.model.PersonId
import app.luma.core.model.RenderKey
import app.luma.core.model.TimelineItem
import app.luma.core.model.UndoToken
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Wardrobe inventory, candidate tray and outfits. Observations (one garment in one photo) stay
 * separate from confirmed items; only user decisions create or link items. Candidate scanning runs
 * in the application scope at Bulk priority, one photo per step, and is idempotent per photo
 * (`wardrobe_scans`). Exact outfit boards are plain rows; nothing here depends on generation.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogWardrobeRepository(
    private val db: LumaDatabase,
    private val ml: MlGateway,
    private val cutouts: CutoutStore,
    private val undo: UndoRegistry,
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    @Dispatcher(LumaDispatcher.Default) private val compute: CoroutineDispatcher,
) : WardrobeRepository {
    private val dao = db.wardrobeDao()
    private val mediaDao = db.mediaDao()
    private val scanLock = Mutex()
    private var scanJob: Job? = null

    override fun observeItems(filter: WardrobeFilter): Flow<List<WardrobeItem>> =
        combine(dao.observeItems(), dao.observeAllViews(), dao.observeCutouts()) {
                items,
                views,
                cuts ->
                val byKey = cuts.associateBy { it.key }
                val viewsByItem = views.groupBy { it.itemId }
                val text = filter.text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                items
                    .asSequence()
                    .map { it.toModel(byKey, viewsByItem[it.id].orEmpty()) }
                    .filter { filter.categories.isEmpty() || it.category in filter.categories }
                    .filter { filter.ownership.isEmpty() || it.ownership in filter.ownership }
                    .filter {
                        text == null ||
                            it.name.lowercase().contains(text) ||
                            it.customCategoryLabel?.lowercase()?.contains(text) == true ||
                            it.notes?.lowercase()?.contains(text) == true
                    }
                    .toList()
            }
            .distinctUntilChanged()
            .flowOn(compute)

    override fun observeItem(id: WardrobeItemId): Flow<WardrobeItem?> =
        combine(dao.observeItem(id.value), dao.observeAllViews(), dao.observeCutouts()) {
                item,
                views,
                cuts ->
                item?.toModel(cuts.associateBy { it.key }, views.filter { it.itemId == item.id })
            }
            .distinctUntilChanged()
            .flowOn(compute)

    override fun observeObservations(item: WardrobeItemId): Flow<List<GarmentObservation>> =
        combine(dao.observeObservations(item.value), dao.observeCutouts()) { obs, cuts ->
                val byKey = cuts.associateBy { it.key }
                obs.map { it.toModel(byKey) }
            }
            .distinctUntilChanged()
            .flowOn(compute)

    override fun observeCandidates(): Flow<List<GarmentObservation>> =
        combine(dao.observeCandidates(TRAY_LIMIT), dao.observeCutouts()) { obs, cuts ->
                val byKey = cuts.associateBy { it.key }
                obs.map { it.toModel(byKey) }
            }
            .distinctUntilChanged()
            .throttleLatest(TRAY_PERIOD_MS)
            .flowOn(compute)

    override suspend fun scan(scope: WardrobeScope): Outcome<Unit> =
        withContext(io) {
            val ids: List<Long> =
                when (scope) {
                    is WardrobeScope.Photos -> scope.items.map { it.value }
                    is WardrobeScope.PersonGroup -> {
                        if (
                            PeopleConsent.parse(db.searchDao().kv(PeopleConsent.KEY)) !=
                                FaceGroupingConsent.Granted
                        ) {
                            return@withContext Outcome.Failure(LumaError.AccessRevoked)
                        }
                        personMedia(scope.person.value)
                    }
                }
            scanLock.withLock {
                val previous = scanJob
                scanJob =
                    this@CatalogWardrobeRepository.scope.launch(io) {
                        previous?.join()
                        scanPhotos(ids, scope as? WardrobeScope.PersonGroup)
                    }
            }
            Outcome.Success(Unit)
        }

    private suspend fun personMedia(person: Long): List<Long> {
        val out = ArrayList<Long>()
        var after: TimelineItem? = null
        while (out.size < MAX_SCAN) {
            val page = db.peopleDao().page(PageSql.person(person, after, 500))
            if (page.isEmpty()) break
            page.mapTo(out) { it.id }
            val last = page.last()
            after = last.toItem()
        }
        return out
    }

    private suspend fun scanPhotos(ids: List<Long>, group: WardrobeScope.PersonGroup?) {
        for (chunk in ids.chunked(SCAN_CHUNK)) {
            val done = dao.scanned(chunk).toHashSet()
            for (id in chunk) {
                if (id in done) continue
                yield()
                val media = mediaDao.byId(id) ?: continue
                if (media.accessible != 1 || media.hidden != 0 || media.kind != 0) continue
                val detections =
                    ml.detectGarments(MediaId(id), visible = false) ?: return // runtime unavailable
                val now = clock.now()
                val rows = detections.map { d ->
                    val cut = cutouts.create(id, media.uri, d.box)
                    GarmentObservationEntity(
                        mediaId = id,
                        boxLeft = d.box.left,
                        boxTop = d.box.top,
                        boxRight = d.box.right,
                        boxBottom = d.box.bottom,
                        category =
                            d.category?.takeIf { c ->
                                GarmentCategory.entries.any { it.name == c }
                            },
                        personId = group?.person?.value,
                        status = ObservationStatus.Candidate.ordinal,
                        itemId = null,
                        suggestedItemId = d.vector?.let { v -> bestMatch(v, d.category)?.first },
                        cutoutKey = cut?.key,
                        score = d.score,
                        vector = d.vector?.let(::quantize),
                        createdAtMillis = now,
                    )
                }
                db.withWriteTransaction {
                    if (rows.isNotEmpty()) dao.insertObservations(rows)
                    dao.markScanned(listOf(WardrobeScanEntity(id, now)))
                }
            }
        }
    }

    override suspend fun decide(
        observation: ObservationId,
        decision: CandidateDecision,
    ): Outcome<UndoToken> =
        withContext(io) {
            val obs =
                dao.observation(observation.value)
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val now = clock.now()
                when (decision) {
                    is CandidateDecision.Add -> {
                        val itemId = db.withWriteTransaction {
                            val id =
                                dao.insertItem(
                                    newItem(
                                        decision.name,
                                        decision.category,
                                        obs.cutoutKey,
                                        obs.vector,
                                        now,
                                    )
                                )
                            obs.cutoutKey?.let {
                                dao.insertView(
                                    WardrobeViewEntity(
                                        itemId = id,
                                        kind = ItemViewKind.Worn.ordinal,
                                        cutoutKey = it,
                                        observationId = obs.id,
                                    )
                                )
                            }
                            dao.updateObservation(
                                obs.copy(status = ObservationStatus.Confirmed.ordinal, itemId = id)
                            )
                            dao.refreshSeenIn(listOf(id), now)
                            id
                        }
                        undo.register(OWNER) {
                            db.withWriteTransaction {
                                dao.deleteViews(itemId)
                                dao.deleteItem(itemId)
                                dao.updateObservation(obs)
                            }
                        }
                    }
                    is CandidateDecision.SameAs -> {
                        if (dao.item(decision.item.value) == null)
                            throw IllegalStateException("item gone")
                        db.withWriteTransaction {
                            dao.updateObservation(
                                obs.copy(
                                    status = ObservationStatus.Confirmed.ordinal,
                                    itemId = decision.item.value,
                                )
                            )
                            dao.refreshSeenIn(listOf(decision.item.value), now)
                        }
                        undo.register(OWNER) {
                            db.withWriteTransaction {
                                dao.updateObservation(obs)
                                dao.refreshSeenIn(listOf(decision.item.value), clock.now())
                            }
                        }
                    }
                    CandidateDecision.NotMine,
                    CandidateDecision.NotClothing -> {
                        val status =
                            if (decision == CandidateDecision.NotMine) ObservationStatus.NotMine
                            else ObservationStatus.NotClothing
                        dao.updateObservation(obs.copy(status = status.ordinal))
                        undo.register(OWNER) { dao.updateObservation(obs) }
                    }
                }
            }
        }

    override suspend fun addFromPhoto(
        mediaId: MediaId,
        box: NormBox,
        category: GarmentCategory,
        name: String?,
    ): Outcome<WardrobeItemId> =
        withContext(io) {
            val media =
                mediaDao.byId(mediaId.value)
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            val cut =
                cutouts.create(media.id, media.uri, box)
                    ?: return@withContext Outcome.Failure(LumaError.Io("could not read the photo"))
            val vector = ml.embedGarment(mediaId, box)?.let(::quantize)
            guarded {
                val now = clock.now()
                db.withWriteTransaction {
                    val id = dao.insertItem(newItem(name, category, cut.key, vector, now))
                    val obsId =
                        dao.insertObservations(
                                listOf(
                                    GarmentObservationEntity(
                                        mediaId = media.id,
                                        boxLeft = box.left,
                                        boxTop = box.top,
                                        boxRight = box.right,
                                        boxBottom = box.bottom,
                                        category = category.name,
                                        personId = null,
                                        status = ObservationStatus.Confirmed.ordinal,
                                        itemId = id,
                                        suggestedItemId = null,
                                        cutoutKey = cut.key,
                                        score = 1f,
                                        vector = vector,
                                        createdAtMillis = now,
                                    )
                                )
                            )
                            .first()
                    dao.insertView(
                        WardrobeViewEntity(
                            itemId = id,
                            kind = ItemViewKind.Worn.ordinal,
                            cutoutKey = cut.key,
                            observationId = obsId,
                        )
                    )
                    dao.refreshSeenIn(listOf(id), now)
                    WardrobeItemId(id)
                }
            }
        }

    override suspend fun update(
        id: WardrobeItemId,
        name: String?,
        category: GarmentCategory?,
        customCategoryLabel: String?,
        ownership: Ownership?,
        notes: String?,
    ): Outcome<Unit> =
        withContext(io) {
            val item = dao.item(id.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                dao.updateItem(
                    item.copy(
                        name = name?.trim()?.takeIf { it.isNotEmpty() } ?: item.name,
                        category = category?.name ?: item.category,
                        customCategoryLabel = customCategoryLabel ?: item.customCategoryLabel,
                        ownership = ownership?.name ?: item.ownership,
                        notes = notes ?: item.notes,
                        updatedAtMillis = clock.now(),
                    )
                )
            }
        }

    override suspend fun setCover(id: WardrobeItemId, cover: CutoutRef): Outcome<Unit> =
        withContext(io) {
            val item = dao.item(id.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            if (dao.cutout(cover.key) == null)
                return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                dao.updateItem(item.copy(coverKey = cover.key, updatedAtMillis = clock.now()))
            }
        }

    override suspend fun addView(
        id: WardrobeItemId,
        observation: ObservationId,
        kind: ItemViewKind,
    ): Outcome<Unit> =
        withContext(io) {
            val obs =
                dao.observation(observation.value)
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            val key = obs.cutoutKey ?: return@withContext Outcome.Failure(LumaError.NotFound)
            if (dao.item(id.value) == null) return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                dao.insertView(
                    WardrobeViewEntity(
                        itemId = id.value,
                        kind = kind.ordinal,
                        cutoutKey = key,
                        observationId = obs.id,
                    )
                )
                Unit
            }
        }

    override suspend fun merge(from: WardrobeItemId, into: WardrobeItemId): Outcome<UndoToken> =
        withContext(io) {
            if (from == into) return@withContext Outcome.Failure(LumaError.NotFound)
            val source =
                dao.item(from.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            if (dao.item(into.value) == null) return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val snapshot = snapshot(source)
                db.withWriteTransaction {
                    dao.moveObservations(from.value, into.value)
                    dao.moveViews(from.value, into.value)
                    for (p in dao.piecesWithItem(from.value)) {
                        val outfitPieces = dao.pieces(p.outfitId)
                        dao.deletePieces(p.outfitId)
                        val keepInto = outfitPieces.any { it.itemId == into.value }
                        dao.insertPieces(
                            outfitPieces.mapNotNull {
                                when {
                                    it.itemId != from.value -> it
                                    keepInto -> null
                                    else -> it.copy(itemId = into.value)
                                }
                            }
                        )
                    }
                    dao.clearSuggestions(from.value)
                    dao.deleteItem(from.value)
                    dao.refreshSeenIn(listOf(into.value), clock.now())
                }
                undo.register(OWNER) { restore(snapshot, alsoRefresh = into.value) }
            }
        }

    override suspend fun delete(id: WardrobeItemId): Outcome<UndoToken> =
        withContext(io) {
            val item = dao.item(id.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val snapshot = snapshot(item)
                db.withWriteTransaction {
                    dao.upsertObservations(
                        snapshot.observations.map {
                            it.copy(itemId = null, status = ObservationStatus.NotMine.ordinal)
                        }
                    )
                    dao.deleteViews(id.value)
                    dao.deletePiecesWithItem(id.value)
                    dao.clearSuggestions(id.value)
                    dao.deleteItem(id.value)
                }
                undo.register(OWNER) { restore(snapshot, alsoRefresh = null) }
            }
        }

    private class ItemSnapshot(
        val item: WardrobeItemEntity,
        val views: List<WardrobeViewEntity>,
        val observations: List<GarmentObservationEntity>,
        val pieces: Map<Long, List<OutfitPieceEntity>>,
    )

    private suspend fun snapshot(item: WardrobeItemEntity): ItemSnapshot {
        val pieces =
            dao.piecesWithItem(item.id)
                .map { it.outfitId }
                .distinct()
                .associateWith { dao.pieces(it) }
        return ItemSnapshot(item, dao.views(item.id), dao.observationsOf(item.id), pieces)
    }

    private suspend fun restore(s: ItemSnapshot, alsoRefresh: Long?) {
        db.withWriteTransaction {
            dao.upsertItem(s.item)
            dao.deleteViews(s.item.id)
            dao.insertViews(s.views)
            dao.upsertObservations(s.observations)
            for ((outfitId, pieces) in s.pieces) {
                dao.deletePieces(outfitId)
                dao.insertPieces(pieces)
            }
            dao.refreshSeenIn(listOfNotNull(s.item.id, alsoRefresh), clock.now())
        }
    }

    override suspend fun findMyVersion(
        query: ImageQuery,
        category: GarmentCategory?,
    ): Outcome<List<WardrobeItemId>> =
        withContext(io) {
            val vector =
                ml.embedGarment(query.mediaId, query.region ?: NormBox.Full)
                    ?: return@withContext Outcome.Success(emptyList())
            Outcome.Success(
                rank(vector, category?.name)
                    .filter { it.second >= MATCH_FLOOR }
                    .take(10)
                    .map { WardrobeItemId(it.first) }
            )
        }

    /** Best existing item for a detection, for the "Same as" suggestion. */
    private suspend fun bestMatch(vector: FloatArray, category: String?): Pair<Long, Float>? =
        rank(vector, category).firstOrNull()?.takeIf { it.second >= SUGGEST_FLOOR }

    /** Cosine ranking over confirmed items in the same slot (category-constrained). */
    private suspend fun rank(vector: FloatArray, category: String?): List<Pair<Long, Float>> {
        val slot = category?.let { c -> GarmentCategory.entries.firstOrNull { it.name == c }?.slot }
        val q = normalize(vector)
        val items = dao.itemsWithVectors()
        return withContext(compute) {
            items
                .filter {
                    slot == null ||
                        GarmentCategory.entries.firstOrNull { c -> c.name == it.category }?.slot ==
                            slot
                }
                .mapNotNull { item ->
                    val v = item.vector ?: return@mapNotNull null
                    var dot = 0f
                    var norm = 0f
                    for (d in 0 until minOf(v.size, q.size)) {
                        val x = v[d].toFloat()
                        dot += x * q[d]
                        norm += x * x
                    }
                    if (norm <= 0f) null else item.id to dot / sqrt(norm)
                }
                .sortedByDescending { it.second }
        }
    }

    override fun observeOutfits(): Flow<List<Outfit>> =
        combine(dao.observeOutfits(), dao.observeAllPieces(), dao.observeAllPreviews()) {
                outfits,
                pieces,
                previews ->
                val p = pieces.groupBy { it.outfitId }
                val r = previews.groupBy { it.outfitId }
                outfits.map { it.toModel(p[it.id].orEmpty(), r[it.id].orEmpty()) }
            }
            .distinctUntilChanged()
            .flowOn(compute)

    override fun observeOutfit(id: OutfitId): Flow<Outfit?> =
        combine(
                dao.observeOutfit(id.value),
                dao.observePieces(id.value),
                dao.observePreviews(id.value),
            ) { o, pieces, previews ->
                o?.toModel(pieces, previews)
            }
            .distinctUntilChanged()
            .flowOn(compute)

    override suspend fun saveOutfit(
        id: OutfitId?,
        name: String,
        pieces: List<OutfitPiece>,
    ): Outcome<OutfitId> =
        withContext(io) {
            guarded {
                val now = clock.now()
                db.withWriteTransaction {
                    val existing = id?.let { dao.outfit(it.value) }
                    val outfitId =
                        if (existing != null) {
                            dao.upsertOutfit(
                                existing.copy(name = name.trim(), updatedAtMillis = now)
                            )
                            existing.id
                        } else {
                            dao.insertOutfit(
                                OutfitEntity(
                                    name = name.trim(),
                                    createdAtMillis = now,
                                    updatedAtMillis = now,
                                )
                            )
                        }
                    dao.deletePieces(outfitId)
                    dao.insertPieces(
                        pieces
                            .distinctBy { it.itemId }
                            .map {
                                OutfitPieceEntity(
                                    outfitId,
                                    it.itemId.value,
                                    it.placement.cx,
                                    it.placement.cy,
                                    it.placement.w,
                                    it.placement.h,
                                    it.z,
                                    it.pinned,
                                )
                            }
                    )
                    OutfitId(outfitId)
                }
            }
        }

    override suspend fun deleteOutfit(id: OutfitId): Outcome<UndoToken> =
        withContext(io) {
            val outfit =
                dao.outfit(id.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val pieces = dao.pieces(id.value)
                val previews = dao.previews(id.value)
                db.withWriteTransaction {
                    dao.deletePieces(id.value)
                    dao.deletePreviews(id.value)
                    dao.deleteOutfit(id.value)
                }
                undo.register(OWNER) {
                    db.withWriteTransaction {
                        dao.upsertOutfit(outfit)
                        dao.insertPieces(pieces)
                        dao.insertPreviews(previews)
                    }
                }
            }
        }

    override suspend fun undo(token: UndoToken): Outcome<Unit> =
        withContext(io) { undo.undo(OWNER, token) }

    private fun newItem(
        name: String?,
        category: GarmentCategory,
        coverKey: String?,
        vector: ByteArray?,
        now: Long,
    ) =
        WardrobeItemEntity(
            name = name?.trim()?.takeIf { it.isNotEmpty() } ?: defaultName(category),
            category = category.name,
            customCategoryLabel = null,
            ownership = Ownership.Owned.name,
            coverKey = coverKey,
            colorArgb = null,
            notes = null,
            seenInPhotos = 0,
            vector = vector,
            createdAtMillis = now,
            updatedAtMillis = now,
        )

    private fun defaultName(c: GarmentCategory): String =
        c.name.replace(Regex("([a-z])([A-Z])"), "$1 $2").let {
            if (c == GarmentCategory.TShirt) "T-shirt" else it
        }

    private fun WardrobeItemEntity.toModel(
        cuts: Map<String, CutoutEntity>,
        views: List<WardrobeViewEntity>,
    ) =
        WardrobeItem(
            id = WardrobeItemId(id),
            name = name,
            category =
                GarmentCategory.entries.firstOrNull { it.name == category }
                    ?: GarmentCategory.Other,
            customCategoryLabel = customCategoryLabel,
            ownership = Ownership.entries.firstOrNull { it.name == ownership } ?: Ownership.Owned,
            cover = coverKey?.let(cuts::get)?.toRef(),
            views =
                views.mapNotNull { v ->
                    val cut = cuts[v.cutoutKey] ?: return@mapNotNull null
                    ItemView(
                        ItemViewKind.entries.getOrElse(v.kind) { ItemViewKind.Worn },
                        cut.toRef(),
                    )
                },
            colorArgb = colorArgb,
            notes = notes,
            seenInPhotos = seenInPhotos,
            createdAtMillis = createdAtMillis,
            updatedAtMillis = updatedAtMillis,
        )

    private fun GarmentObservationEntity.toModel(cuts: Map<String, CutoutEntity>) =
        GarmentObservation(
            id = ObservationId(id),
            mediaId = MediaId(mediaId),
            box = NormBox(boxLeft, boxTop, boxRight, boxBottom),
            category = category?.let { c -> GarmentCategory.entries.firstOrNull { it.name == c } },
            personId = personId?.let(::PersonId),
            status = ObservationStatus.entries.getOrElse(status) { ObservationStatus.Candidate },
            itemId = itemId?.let(::WardrobeItemId),
            suggestedItemId = suggestedItemId?.let(::WardrobeItemId),
            cutout = cutoutKey?.let(cuts::get)?.toRef(),
        )

    private fun OutfitEntity.toModel(
        pieces: List<OutfitPieceEntity>,
        previews: List<OutfitPreviewEntity>,
    ) =
        Outfit(
            id = OutfitId(id),
            name = name,
            pieces =
                pieces.map {
                    OutfitPiece(
                        WardrobeItemId(it.itemId),
                        NormRect(it.cx, it.cy, it.w, it.h),
                        it.z,
                        it.pinned,
                    )
                },
            previews = previews.map { RenderKey(it.renderKey) },
            createdAtMillis = createdAtMillis,
            updatedAtMillis = updatedAtMillis,
        )

    private companion object {
        const val OWNER = "wardrobe"
        const val TRAY_LIMIT = 200
        const val TRAY_PERIOD_MS = 1_000L
        const val SCAN_CHUNK = 200
        const val MAX_SCAN = 5_000
        const val MATCH_FLOOR = 0.35f
        const val SUGGEST_FLOOR = 0.6f

        fun normalize(v: FloatArray): FloatArray {
            var n = 0f
            for (x in v) n += x * x
            val inv = if (n > 0f) 1f / sqrt(n) else 0f
            return FloatArray(v.size) { v[it] * inv }
        }

        /** Unit vector to int8 (×127); cosine is recovered by renormalizing. */
        fun quantize(v: FloatArray): ByteArray {
            val u = normalize(v)
            return ByteArray(u.size) { (u[it] * 127f).roundToInt().coerceIn(-127, 127).toByte() }
        }
    }
}
