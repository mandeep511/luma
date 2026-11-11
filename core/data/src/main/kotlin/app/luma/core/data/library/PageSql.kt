package app.luma.core.data.library

import androidx.room3.RoomRawQuery
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineItem

/**
 * Keyset page statements for folder, collection, favorite and person views. Row values (`(key, id)
 * < (?, ?)`) keep each page a single index range on the view's `(owner, key, id)` index, so cost
 * does not grow with depth. Statements are built once per shape.
 */
internal object PageSql {
    private const val CELL = "m.id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees"

    private val folderKey = arrayOf("sort_taken", "date_added", "date_modified")
    private val folderDay = arrayOf("day_taken", "day_added", "day_modified")

    private val folderFirst =
        Array(3) {
            "SELECT $CELL, m.${folderKey[it]} AS sort_key, m.${folderDay[it]} AS day FROM media m " +
                "WHERE m.folder_id = ? AND m.accessible = 1 AND (m.hidden & 1) = 0 " +
                "ORDER BY m.${folderKey[it]} DESC, m.id DESC LIMIT ?"
        }

    private val folderAfter =
        Array(3) {
            "SELECT $CELL, m.${folderKey[it]} AS sort_key, m.${folderDay[it]} AS day FROM media m " +
                "WHERE m.folder_id = ? AND m.accessible = 1 AND (m.hidden & 1) = 0 " +
                "AND (m.${folderKey[it]}, m.id) < (?, ?) " +
                "ORDER BY m.${folderKey[it]} DESC, m.id DESC LIMIT ?"
        }

    /**
     * A folder's items (excluded folders included: the folder view is where they stay reachable).
     * Taken order is an index range on `(folder_id, accessible, sort_taken, id)`; Added/Modified
     * sort the folder's rows (bounded by the folder size, not the library).
     */
    fun folder(folderId: Long, sort: MediaSort, after: TimelineItem?, limit: Int): RoomRawQuery {
        val s = sort.ordinal
        return if (after == null) {
            RoomRawQuery(folderFirst[s]) {
                it.bindLong(1, folderId)
                it.bindLong(2, limit.toLong())
            }
        } else {
            RoomRawQuery(folderAfter[s]) {
                it.bindLong(1, folderId)
                it.bindLong(2, after.sortKey)
                it.bindLong(3, after.id.value)
                it.bindLong(4, limit.toLong())
            }
        }
    }

    private const val MEMBERS =
        "SELECT $CELL, cm.sort_key AS sort_key, m.day_taken AS day FROM collection_members cm " +
            "JOIN media m ON m.id = cm.media_id " +
            "WHERE cm.collection_id = ? AND m.accessible = 1 AND m.hidden = 0"

    fun members(collectionId: Long, after: TimelineItem?, limit: Int): RoomRawQuery =
        if (after == null) {
            RoomRawQuery("$MEMBERS ORDER BY cm.sort_key DESC, cm.media_id DESC LIMIT ?") {
                it.bindLong(1, collectionId)
                it.bindLong(2, limit.toLong())
            }
        } else {
            RoomRawQuery(
                "$MEMBERS AND (cm.sort_key, cm.media_id) < (?, ?) ORDER BY cm.sort_key DESC, cm.media_id DESC LIMIT ?"
            ) {
                it.bindLong(1, collectionId)
                it.bindLong(2, after.sortKey)
                it.bindLong(3, after.id.value)
                it.bindLong(4, limit.toLong())
            }
        }

    private const val FAVORITES =
        "SELECT f.media_id, f.favorited_at FROM favorites f JOIN media m ON m.id = f.media_id " +
            "WHERE m.accessible = 1 AND m.hidden = 0"

    fun favorites(afterAt: Long?, afterId: Long?, limit: Int): RoomRawQuery =
        if (afterAt == null || afterId == null) {
            RoomRawQuery("$FAVORITES ORDER BY f.favorited_at DESC, f.media_id DESC LIMIT ?") {
                it.bindLong(1, limit.toLong())
            }
        } else {
            RoomRawQuery(
                "$FAVORITES AND (f.favorited_at, f.media_id) < (?, ?) " +
                    "ORDER BY f.favorited_at DESC, f.media_id DESC LIMIT ?"
            ) {
                it.bindLong(1, afterAt)
                it.bindLong(2, afterId)
                it.bindLong(3, limit.toLong())
            }
        }

    /** Faces assigned by clustering, confirmed or tagged (FaceAssignment 1, 2, 3). */
    private const val PERSON =
        "SELECT DISTINCT $CELL, f.sort_key AS sort_key, m.day_taken AS day FROM faces f " +
            "JOIN media m ON m.id = f.media_id " +
            "WHERE f.person_id = ? AND f.assignment IN (1, 2, 3) AND m.accessible = 1 AND m.hidden = 0"

    fun person(personId: Long, after: TimelineItem?, limit: Int): RoomRawQuery =
        if (after == null) {
            RoomRawQuery("$PERSON ORDER BY f.sort_key DESC, m.id DESC LIMIT ?") {
                it.bindLong(1, personId)
                it.bindLong(2, limit.toLong())
            }
        } else {
            RoomRawQuery(
                "$PERSON AND (f.sort_key, f.media_id) < (?, ?) ORDER BY f.sort_key DESC, m.id DESC LIMIT ?"
            ) {
                it.bindLong(1, personId)
                it.bindLong(2, after.sortKey)
                it.bindLong(3, after.id.value)
                it.bindLong(4, limit.toLong())
            }
        }
}
