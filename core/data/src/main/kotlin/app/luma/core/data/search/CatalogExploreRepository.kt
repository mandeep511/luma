package app.luma.core.data.search

import androidx.room3.RoomRawQuery
import androidx.room3.withWriteTransaction
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.ExploreRepository
import app.luma.core.data.people.PeopleConsent
import app.luma.core.data.util.Clock
import app.luma.core.data.util.guarded
import app.luma.core.data.util.throttleLatest
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.ExploreSpaceEntity
import app.luma.core.database.model.KvEntity
import app.luma.core.model.CollectionId
import app.luma.core.model.ExploreSpace
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.core.model.SpaceId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withContext

/**
 * Explore's task spaces: configuration in `explore_spaces`, live counts and previews from the
 * owning tables. The list is rebuilt only when one of those tables changes (Room invalidation),
 * throttled to ~1 Hz, never per media write burst. Spaces whose data does not exist yet (no OCR
 * text, no people, no consent) are omitted rather than shown empty. Their setup entry stays in Add
 * a space, even when a hidden default row was already seeded.
 *
 * Things is available once `media_objects` holds current-revision labels (the object index has
 * run). Cleanup still needs duplicate detection results the catalog does not hold; it is never
 * available.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogExploreRepository(
    private val db: LumaDatabase,
    private val clock: Clock,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    @ApplicationScope private val scope: CoroutineScope,
) : ExploreRepository {
    private val dao = db.searchDao()
    private val mediaDao = db.mediaDao()

    private class Availability(
        val people: List<Long>,
        val peopleCovers: List<Long>,
        val personCount: Int,
        val wardrobeItems: Int,
        val outfits: Int,
        val wardrobePreview: List<Long>,
        val documents: Int,
        val documentPreview: List<Long>,
        val things: Int,
        val thingsPreview: List<Long>,
        val collections: Int,
        val collectionPreview: List<Long>,
        val places: Int,
        val placePreview: List<Long>,
    )

    private data class ExploreSnapshot(
        val spaces: List<ExploreSpace>,
        val addable: List<ExploreSpaceKind>,
    )

    // Both consumers use the same completed query pass. A busy catalog must not cancel a slow
    // first pass forever; new invalidations request one trailing pass while the current one ends.
    private val snapshots =
        changes().retainedExploreSnapshots(scope, io) {
            seedIfNeeded()
            val a = availability()
            val configured = dao.spaces()
            val names = collectionNames(configured)
            val added = configured.map { it.kind }.toSet()
            ExploreSnapshot(
                spaces = configured.mapNotNull { e -> toSpace(e, a, names) },
                addable =
                    ExploreSpaceKind.entries.filter { k ->
                        // Empty setup-capable spaces remain reachable even when a default row
                        // exists.
                        k != ExploreSpaceKind.LiveCollection &&
                            ((k.name !in added && available(k, a)) ||
                                (k in DEFAULTS && !available(k, a)))
                    },
            )
        }

    override fun observeSpaces(): Flow<List<ExploreSpace>> =
        snapshots.map { it.spaces }.distinctUntilChanged()

    override fun observeAddableKinds(): Flow<List<ExploreSpaceKind>> =
        snapshots.map { it.addable }.distinctUntilChanged()

    override suspend fun addSpace(kind: ExploreSpaceKind): Outcome<SpaceId> =
        withContext(io) {
            // A live collection space needs its collection; it is pinned from Collections instead.
            if (kind == ExploreSpaceKind.LiveCollection)
                return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val id = kind.name.lowercase()
                val order = (dao.spaces().maxOfOrNull { it.ord } ?: 0) + 1
                dao.upsertSpace(
                    ExploreSpaceEntity(
                        id,
                        kind.name,
                        pinned = false,
                        ord = order,
                        collectionId = null,
                        addedAtMillis = clock.now(),
                    )
                )
                SpaceId(id)
            }
        }

    override suspend fun removeSpace(id: SpaceId): Outcome<Unit> =
        withContext(io) { guarded { dao.deleteSpace(id.value) } }

    override suspend fun setPinned(id: SpaceId, pinned: Boolean): Outcome<Unit> =
        withContext(io) {
            val e =
                dao.spaces().firstOrNull { it.id == id.value }
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val order =
                    if (pinned) (dao.spaces().filter { it.pinned }.maxOfOrNull { it.ord } ?: 0) + 1
                    else e.ord
                dao.upsertSpace(e.copy(pinned = pinned, ord = order))
            }
        }

    override suspend fun reorder(ordered: List<SpaceId>): Outcome<Unit> =
        withContext(io) {
            guarded {
                db.withWriteTransaction {
                    val all = dao.spaces().associateBy { it.id }
                    val wanted = ordered.map { it.value }
                    val updates = ArrayList<ExploreSpaceEntity>()
                    wanted.forEachIndexed { i, id ->
                        all[id]?.let { updates += it.copy(pinned = true, ord = i + 1) }
                    }
                    for ((id, e) in all) if (id !in wanted && e.pinned)
                        updates += e.copy(pinned = false)
                    dao.upsertSpaces(updates)
                }
            }
        }

    private fun changes(): Flow<Unit> =
        db.invalidationTracker
            .createFlow(
                "explore_spaces",
                "persons",
                "wardrobe_items",
                "outfits",
                "collections",
                "media_text",
                "media_objects",
                "media_metadata",
                "media_documents",
                "media",
                "faces",
                "collection_members",
                "cutouts",
                "kv_state",
            )
            .map {}
            .throttleLatest(PERIOD_MS)

    /** First run: People, Wardrobe, Documents and Collections, in that order. */
    private suspend fun seedIfNeeded() {
        if (dao.kv(SEEDED_KEY) != null) return
        db.withWriteTransaction {
            if (dao.kv(SEEDED_KEY) != null) return@withWriteTransaction
            val now = clock.now()
            DEFAULTS.forEachIndexed { i, k ->
                dao.upsertSpace(
                    ExploreSpaceEntity(
                        k.name.lowercase(),
                        k.name,
                        pinned = true,
                        ord = i + 1,
                        collectionId = null,
                        addedAtMillis = now,
                    )
                )
            }
            dao.putKv(KvEntity(SEEDED_KEY, "1"))
        }
    }

    private suspend fun availability(): Availability {
        val consent = PeopleConsent.parse(dao.kv(PeopleConsent.KEY))
        val people =
            if (consent == FaceGroupingConsent.Granted) {
                ids(
                    "SELECT id FROM persons WHERE hidden = 0 AND photo_count > 0 ORDER BY (name IS NULL), photo_count DESC LIMIT 3"
                )
            } else {
                emptyList()
            }
        val peopleCovers =
            if (people.isEmpty()) emptyList()
            else
                ids(
                    "SELECT f.media_id FROM persons p JOIN faces f ON f.id = p.cover_face_id WHERE p.id IN (${people.joinToString(",")})"
                )
        return Availability(
            people = people,
            peopleCovers = peopleCovers,
            personCount =
                if (people.isEmpty()) 0
                else count("SELECT COUNT(*) FROM persons WHERE hidden = 0 AND photo_count > 0"),
            wardrobeItems = count("SELECT COUNT(*) FROM wardrobe_items"),
            outfits = count("SELECT COUNT(*) FROM outfits"),
            wardrobePreview =
                ids(
                    "SELECT c.media_id FROM wardrobe_items w JOIN cutouts c ON c.`key` = w.cover_key ORDER BY w.updated_at DESC LIMIT 4"
                ),
            documents =
                count(
                    "SELECT COUNT(*) FROM media_documents d JOIN media m ON m.id = d.media_id " +
                        "AND m.revision = d.revision WHERE m.accessible = 1 AND m.hidden = 0"
                ),
            documentPreview =
                ids(
                    "SELECT m.id FROM media_documents d JOIN media m ON m.id = d.media_id " +
                        "AND m.revision = d.revision WHERE m.accessible = 1 AND m.hidden = 0 " +
                        "ORDER BY m.sort_taken DESC, m.id DESC LIMIT 4"
                ),
            things =
                count(
                    "SELECT COUNT(DISTINCT o.media_id) FROM media_objects o " +
                        "JOIN media m ON m.id = o.media_id AND m.revision = o.revision " +
                        "WHERE m.accessible = 1 AND m.hidden = 0"
                ),
            thingsPreview =
                ids(
                    "SELECT o.media_id FROM media_objects o " +
                        "JOIN media m ON m.id = o.media_id AND m.revision = o.revision " +
                        "WHERE m.accessible = 1 AND m.hidden = 0 " +
                        "GROUP BY o.media_id " +
                        "ORDER BY MAX(o.best_score) DESC, MAX(m.sort_taken) DESC, " +
                        "o.media_id DESC LIMIT 4"
                ),
            collections = count("SELECT COUNT(*) FROM collections"),
            collectionPreview =
                ids(
                    "SELECT cover FROM (SELECT (SELECT mm.media_id FROM collection_members mm " +
                        "JOIN media m ON m.id = mm.media_id WHERE mm.collection_id = c.id AND m.accessible = 1 " +
                        "AND m.hidden = 0 ORDER BY mm.sort_key DESC LIMIT 1) AS cover, c.updated_at AS u " +
                        "FROM collections c) WHERE cover IS NOT NULL ORDER BY u DESC LIMIT 4"
                ),
            places =
                count(
                    "SELECT COUNT(DISTINCT place_name) FROM media_metadata WHERE place_name IS NOT NULL"
                ),
            placePreview =
                ids(
                    "SELECT x.media_id FROM media_metadata x JOIN media m ON m.id = x.media_id WHERE x.place_name IS NOT NULL " +
                        "AND m.accessible = 1 AND m.hidden = 0 ORDER BY m.sort_taken DESC LIMIT 4"
                ),
        )
    }

    private fun available(kind: ExploreSpaceKind, a: Availability): Boolean =
        when (kind) {
            ExploreSpaceKind.People -> a.personCount > 0
            ExploreSpaceKind.Wardrobe -> a.wardrobeItems > 0 || a.outfits > 0
            ExploreSpaceKind.Documents -> a.documents > 0
            ExploreSpaceKind.Collections -> a.collections > 0
            ExploreSpaceKind.Places -> a.places > 0
            ExploreSpaceKind.LiveCollection -> true
            ExploreSpaceKind.Things -> a.things > 0
            ExploreSpaceKind.Cleanup -> false
        }

    private fun toSpace(
        e: ExploreSpaceEntity,
        a: Availability,
        collectionNames: Map<Long, String>,
    ): ExploreSpace? {
        val kind = ExploreSpaceKind.entries.firstOrNull { it.name == e.kind } ?: return null
        if (!available(kind, a)) return null
        fun space(
            title: String,
            subtitle: String?,
            previews: List<Long>,
            count: Int?,
            people: List<Long> = emptyList(),
        ) =
            ExploreSpace(
                id = SpaceId(e.id),
                kind = kind,
                title = title,
                subtitle = subtitle,
                pinned = e.pinned,
                order = e.ord,
                previewMediaIds = previews.take(4).map(::MediaId),
                previewPeople = people.map(::PersonId),
                count = count,
                collectionId = e.collectionId?.let(::CollectionId),
            )
        return when (kind) {
            ExploreSpaceKind.People ->
                space(
                    "People",
                    plural(a.personCount, "person", "people"),
                    a.peopleCovers,
                    a.personCount,
                    a.people,
                )
            ExploreSpaceKind.Wardrobe ->
                space("Wardrobe", "Items and outfits", a.wardrobePreview, a.wardrobeItems)
            ExploreSpaceKind.Documents ->
                space(
                    "Documents",
                    plural(a.documents, "photo", "photos"),
                    a.documentPreview,
                    a.documents,
                )
            ExploreSpaceKind.Collections ->
                space(
                    "Collections",
                    plural(a.collections, "collection", "collections"),
                    a.collectionPreview,
                    a.collections,
                )
            ExploreSpaceKind.Places ->
                space("Places", plural(a.places, "place", "places"), a.placePreview, a.places)
            ExploreSpaceKind.Things ->
                space("Things", plural(a.things, "photo", "photos"), a.thingsPreview, a.things)
            ExploreSpaceKind.LiveCollection -> {
                val id = e.collectionId ?: return null
                val name = collectionNames[id] ?: return null
                space(name, null, emptyList(), null)
            }
            ExploreSpaceKind.Cleanup -> null
        }
    }

    private suspend fun collectionNames(spaces: List<ExploreSpaceEntity>): Map<Long, String> {
        val ids = spaces.mapNotNull { it.collectionId }
        if (ids.isEmpty()) return emptyMap()
        val lib = db.libraryDao()
        return ids.mapNotNull { id -> lib.collection(id)?.let { id to it.name } }.toMap()
    }

    private suspend fun count(sql: String): Int = mediaDao.count(RoomRawQuery(sql))

    private suspend fun ids(sql: String): List<Long> =
        dao.ids(RoomRawQuery(sql)).filter { it != 0L }

    private fun plural(n: Int, one: String, many: String) =
        if (n == 1) "1 $one" else "%,d $many".format(n)

    private companion object {
        const val SEEDED_KEY = "explore.seeded"
        const val PERIOD_MS = 1_000L

        val DEFAULTS =
            listOf(
                ExploreSpaceKind.People,
                ExploreSpaceKind.Wardrobe,
                ExploreSpaceKind.Documents,
                ExploreSpaceKind.Collections,
            )
    }
}

/**
 * One bounded, replaying owner for Explore's two projections; invalidations never starve a pass.
 */
internal fun <T> Flow<Unit>.retainedExploreSnapshots(
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
    refresh: suspend () -> T,
): SharedFlow<T> =
    conflate()
        .map { refresh() }
        .flowOn(dispatcher)
        .shareIn(
            scope,
            SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000, replayExpirationMillis = 0),
            replay = 1,
        )
