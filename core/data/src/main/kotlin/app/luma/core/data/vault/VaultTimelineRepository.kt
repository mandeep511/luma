package app.luma.core.data.vault

import androidx.room3.RoomRawQuery
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.TimelineAnchor
import app.luma.core.data.TimelineBlock
import app.luma.core.data.TimelineRepository
import app.luma.core.data.toItem
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.TimelineRow
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineItem
import app.luma.core.model.TimelineLayout
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The same [TimelineRepository] contract over `media.hidden & 4`, so `TimelineWindow`,
 * `TimelineGrid`, its blocks, scroll math and the date rail run unchanged inside Locked.
 *
 * The locked set is bounded by human behaviour (hundreds, not tens of thousands), so one ordered
 * read per layout is cheaper and safer than a second family of keyset SQL: the rows are already
 * sorted, and [block] slices that snapshot instead of issuing an offset walk. Search filters the
 * same set by display name; there is deliberately no semantic/OCR path.
 */
@Inject
@SingleIn(AppScope::class)
class VaultTimelineRepository(
    private val db: LumaDatabase,
    @Dispatcher(LumaDispatcher.Default) private val compute: CoroutineDispatcher,
) : TimelineRepository {
    private val dao = db.mediaDao()

    /** The title field's text. Set before a relayout; never read from a background thread. */
    @Volatile private var query: String = ""

    private class Snapshot(
        val sort: MediaSort,
        val query: String,
        val rows: List<TimelineRow>,
        val layout: TimelineLayout,
    )

    @Volatile private var snapshot: Snapshot? = null

    fun setQuery(text: String) {
        query = text
    }

    override suspend fun layout(sort: MediaSort): TimelineLayout = withContext(compute) {
        val q = query.trim()
        val rows = lockedRows(sort, q)
        val days = ArrayList<Int>(64)
        val counts = ArrayList<Int>(64)
        var i = 0
        while (i < rows.size) {
            val day = rows[i].day
            var n = 0
            while (i + n < rows.size && rows[i + n].day == day) n++
            days += day
            counts += n
            i += n
        }
        val next =
            Snapshot(
                sort,
                q,
                rows,
                TimelineLayout(sort, days.toIntArray(), counts.toIntArray(), snapshotSeq = Long.MAX_VALUE),
            )
        snapshot = next
        next.layout
    }

    override suspend fun block(
        layout: TimelineLayout,
        start: Int,
        count: Int,
        previous: TimelineItem?,
    ): TimelineBlock {
        val rows = snapshot?.takeIf { it.layout === layout }?.rows ?: emptyList()
        val from = start.coerceIn(0, rows.size)
        val to = (start + count).coerceIn(from, rows.size)
        val items = ArrayList<TimelineItem>(to - from)
        for (k in from until to) items += rows[k].toItem()
        // A snapshot taken between layout and block is impossible through the ViewModel's mutex; a
        // count disagreement is still reported so the window re-snapshots instead of drifting.
        return TimelineBlock(from, items, consistent = items.size == to - from)
    }

    override suspend fun ordinalOf(layout: TimelineLayout, anchor: TimelineAnchor): Int {
        val rows = snapshot?.rows ?: return 0
        val index =
            rows.indexOfFirst {
                it.id == anchor.mediaId || (it.day == anchor.day && it.sortKey <= anchor.sortKey)
            }
        return if (index >= 0) index else (rows.size - 1).coerceAtLeast(0)
    }

    override suspend fun anchorOf(id: MediaId, sort: MediaSort): TimelineAnchor? {
        val row = dao.byId(id.value) ?: return null
        if (row.hidden and 4 == 0) return null
        return when (sort) {
            MediaSort.Taken -> TimelineAnchor(row.id, row.dayTaken, row.sortTakenMillis)
            MediaSort.Added -> TimelineAnchor(row.id, row.dayAdded, row.dateAddedMillis)
            MediaSort.Modified -> TimelineAnchor(row.id, row.dayModified, row.dateModifiedMillis)
        }
    }

    /** One indexed scan of the locked set, newest first, optionally narrowed by display name. */
    private suspend fun lockedRows(sort: MediaSort, text: String): List<TimelineRow> {
        val dayColumn = arrayOf("day_taken", "day_added", "day_modified")[sort.ordinal]
        val keyColumn = arrayOf("sort_taken", "date_added", "date_modified")[sort.ordinal]
        val filter = if (text.isEmpty()) "" else " AND display_name LIKE ? ESCAPE '\\'"
        val sql =
            "SELECT id, uri, kind, duration_ms, revision, orientation_degrees, " +
                "$keyColumn AS sort_key, $dayColumn AS day FROM media " +
                "WHERE accessible = 1 AND (hidden & 4) = 4$filter " +
                "ORDER BY $dayColumn DESC, $keyColumn DESC, id DESC"
        val pattern = if (text.isEmpty()) null else "%" + escapeLike(text) + "%"
        return dao.timeline(
            RoomRawQuery(sql) { statement ->
                if (pattern != null) statement.bindText(1, pattern)
            }
        )
    }

    private fun escapeLike(text: String): String =
        text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}
