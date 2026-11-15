package app.luma.core.data

import androidx.room3.RoomRawQuery
import androidx.room3.withReadTransaction
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.database.LumaDatabase
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.ViewerOrigin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Bidirectional bounded pages in the opening task's order, returned in display order. */
interface ViewerNeighborsRepository {
    suspend fun neighbours(
        origin: ViewerOrigin,
        anchor: MediaId,
        before: Boolean,
        count: Int,
    ): List<MediaItem>
}

@Inject
@ContributesBinding(AppScope::class)
class CatalogViewerNeighborsRepository(
    private val db: LumaDatabase,
    private val vaultSession: app.luma.core.data.api.VaultSession,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : ViewerNeighborsRepository {
    override suspend fun neighbours(
        origin: ViewerOrigin,
        anchor: MediaId,
        before: Boolean,
        count: Int,
    ): List<MediaItem> =
        withContext(io) {
            if (origin is ViewerOrigin.Locked && !vaultSession.isUnlocked) {
                return@withContext emptyList()
            }
            val shape = shape(origin) ?: return@withContext emptyList()
            val limit = count.coerceIn(0, 48)
            if (limit == 0) return@withContext emptyList()
            db.withReadTransaction {
                val dao = db.mediaDao()
                // Membership and visibility are checked in the SAME origin as the next page.
                val center =
                    dao.timeline(
                            RoomRawQuery("${shape.select} AND m.id = ? LIMIT 1") { statement ->
                                var p = 1
                                shape.owner?.let { statement.bindLong(p++, it) }
                                statement.bindLong(p, anchor.value)
                            }
                        )
                        .firstOrNull() ?: return@withReadTransaction emptyList()
                val keys =
                    if (shape.dayOrder) "(${shape.day}, ${shape.key}, m.id)"
                    else "(${shape.key}, m.id)"
                val placeholders = if (shape.dayOrder) "(?, ?, ?)" else "(?, ?)"
                val order = if (before) "ASC" else "DESC"
                val comparison = if (before) ">" else "<"
                val orderKeys =
                    if (shape.dayOrder) "${shape.day} $order, ${shape.key} $order, m.id $order"
                    else "${shape.key} $order, m.id $order"
                val rows =
                    dao.timeline(
                        RoomRawQuery(
                            "${shape.select} AND $keys $comparison $placeholders ORDER BY $orderKeys LIMIT ?"
                        ) { statement ->
                            var p = 1
                            shape.owner?.let { statement.bindLong(p++, it) }
                            if (shape.dayOrder) statement.bindLong(p++, center.day.toLong())
                            statement.bindLong(p++, center.sortKey)
                            statement.bindLong(p++, center.id)
                            statement.bindLong(p, limit.toLong())
                        }
                    )
                if (rows.isEmpty()) return@withReadTransaction emptyList()
                val ordered = if (before) rows.asReversed() else rows
                val items = dao.byIds(rows.map { it.id }).associateBy { it.id }
                ordered.mapNotNull { items[it.id]?.toModel() }
            }
        }

    private data class Shape(
        val select: String,
        val key: String,
        val day: String,
        val dayOrder: Boolean = false,
        val owner: Long? = null,
    )

    private fun shape(origin: ViewerOrigin): Shape? {
        val sort =
            when (origin) {
                is ViewerOrigin.All -> origin.sort
                is ViewerOrigin.Folder -> origin.sort
                is ViewerOrigin.Locked -> origin.sort
                else -> app.luma.core.model.MediaSort.Taken
            }
        val key = "m." + arrayOf("sort_taken", "date_added", "date_modified")[sort.ordinal]
        val day = "m." + arrayOf("day_taken", "day_added", "day_modified")[sort.ordinal]
        val cells = "m.id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees"
        return when (origin) {
            is ViewerOrigin.All ->
                Shape(
                    "SELECT $cells, $key AS sort_key, $day AS day FROM media m WHERE m.accessible = 1 AND m.hidden = 0",
                    key,
                    day,
                    true,
                )
            is ViewerOrigin.Folder ->
                Shape(
                    "SELECT $cells, $key AS sort_key, $day AS day FROM media m WHERE m.folder_id = ? AND m.accessible = 1 AND (m.hidden & 1) = 0",
                    key,
                    day,
                    owner = origin.id,
                )
            // Manual collections keep the grid's active sort: Taken uses the trigger-maintained
            // member key, Added/Modified read the media row (the same expressions as
            // PageSql.members).
            is ViewerOrigin.Collection -> {
                val memberKey =
                    arrayOf("cm.sort_key", "m.date_added", "m.date_modified")[origin.sort.ordinal]
                val memberDay =
                    arrayOf("m.day_taken", "m.day_added", "m.day_modified")[origin.sort.ordinal]
                Shape(
                    "SELECT $cells, $memberKey AS sort_key, $memberDay AS day FROM collection_members cm JOIN media m ON m.id = cm.media_id JOIN collections c ON c.id = cm.collection_id WHERE cm.collection_id = ? AND c.kind = 0 AND m.accessible = 1 AND m.hidden = 0",
                    memberKey,
                    memberDay,
                    true,
                    owner = origin.id,
                )
            }
            // A person page's photos keep the timeline's order; one photo with several faces of the
            // same person still appears once through IN, never once per face row.
            is ViewerOrigin.Person ->
                Shape(
                    "SELECT $cells, $key AS sort_key, $day AS day FROM media m WHERE m.id IN (SELECT f.media_id FROM faces f WHERE f.person_id = ? AND f.assignment IN (1, 2, 3)) AND m.accessible = 1 AND m.hidden = 0",
                    key,
                    day,
                    true,
                    owner = origin.id,
                )
            // The Documents space is a durable catalog filter (the current revision's label), not a
            // relevance list: paging it in timeline order is the same set the grid showed.
            ViewerOrigin.Documents ->
                Shape(
                    "SELECT $cells, $key AS sort_key, $day AS day FROM media m WHERE m.id IN (SELECT d.media_id FROM media_documents d WHERE d.revision = m.revision) AND m.accessible = 1 AND m.hidden = 0",
                    key,
                    day,
                    true,
                )
            // Locked pages in timeline order and never reaches a visible library row.
            is ViewerOrigin.Locked ->
                Shape(
                    "SELECT $cells, $key AS sort_key, $day AS day FROM media m WHERE m.accessible = 1 AND (m.hidden & 4) = 4",
                    key,
                    day,
                    true,
                )
            // Live/relevance search results require a durable frozen result-order context.
            ViewerOrigin.Single,
            is ViewerOrigin.Search -> null
        }
    }
}
