package app.luma.core.database.dao

import androidx.room3.RoomRawQuery

/**
 * Timeline statements per sort mode (ordinal 0 = Taken, 1 = Added, 2 = Modified). Raw queries
 * because the column set depends on the mode and because they use SQLite row values (`(day, key,
 * id) < (?, ?, ?)`), which SQLite turns into a single index range on `(accessible, hidden, day, key, id)`
 * (asserted by `TimelineQueryPlanTest`).
 *
 * All statements also filter `id <= ?` (ids are the ingest sequence) so a timeline snapshot can
 * hold back rows that arrived after it was taken.
 */
object TimelineSql {
    private val dayColumns = arrayOf("day_taken", "day_added", "day_modified")
    private val keyColumns = arrayOf("sort_taken", "date_added", "date_modified")

    private fun select(sort: Int) =
        "SELECT id, uri, kind, duration_ms, revision, orientation_degrees, " +
            "${keyColumns[sort]} AS sort_key, ${dayColumns[sort]} AS day FROM media"

    private fun order(sort: Int) =
        "ORDER BY ${dayColumns[sort]} DESC, ${keyColumns[sort]} DESC, id DESC"

    private val seek =
        Array(3) {
            "${select(it)} WHERE accessible = 1 AND hidden = 0 AND id <= ? AND ${dayColumns[it]} <= ? " +
                "${order(it)} LIMIT ? OFFSET ?"
        }

    private val after =
        Array(3) {
            "${select(it)} WHERE accessible = 1 AND hidden = 0 AND id <= ? " +
                "AND (${dayColumns[it]}, ${keyColumns[it]}, id) < (?, ?, ?) ${order(it)} LIMIT ?"
        }

    private val rank =
        Array(3) {
            "SELECT COUNT(*) FROM media WHERE accessible = 1 AND hidden = 0 AND id <= ? " +
                "AND ${dayColumns[it]} = ? AND (${keyColumns[it]}, id) > (?, ?)"
        }

    /** Rows from the start of [day] (or the next older day), skipping [offset] rows of it. */
    fun seek(sort: Int, maxId: Long, day: Int, offset: Int, limit: Int): RoomRawQuery =
        RoomRawQuery(seek[sort]) {
            it.bindLong(1, maxId)
            it.bindLong(2, day.toLong())
            it.bindLong(3, limit.toLong())
            it.bindLong(4, offset.toLong())
        }

    /** Rows strictly after (older than) the given row, in timeline order. */
    fun after(sort: Int, maxId: Long, day: Int, key: Long, id: Long, limit: Int): RoomRawQuery =
        RoomRawQuery(after[sort]) {
            it.bindLong(1, maxId)
            it.bindLong(2, day.toLong())
            it.bindLong(3, key)
            it.bindLong(4, id)
            it.bindLong(5, limit.toLong())
        }

    /** How many rows of [day] come before the row `(key, id)`: its position within its day. */
    fun rankInDay(sort: Int, maxId: Long, day: Int, key: Long, id: Long): RoomRawQuery =
        RoomRawQuery(rank[sort]) {
            it.bindLong(1, maxId)
            it.bindLong(2, day.toLong())
            it.bindLong(3, key)
            it.bindLong(4, id)
        }

    /** For query-plan tests. */
    fun sqlFor(kind: String, sort: Int): String =
        when (kind) {
            "seek" -> seek[sort]
            "after" -> after[sort]
            "rank" -> rank[sort]
            else -> error("unknown statement $kind")
        }
}
