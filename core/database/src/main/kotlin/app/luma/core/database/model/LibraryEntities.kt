package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * A virtual collection. [itemCount] counts *visible* members and is maintained by triggers (member
 * insert/delete and media visibility changes), so the Collections list reads one small table.
 * [coverMediaId] is only stored when the user pinned a cover; otherwise the newest visible member
 * is resolved with one index probe at read time.
 */
@Entity(tableName = "collections", indices = [Index("pinned", "updated_at")])
data class CollectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** `CollectionKind` ordinal. */
    val kind: Int,
    val name: String,
    @ColumnInfo(name = "item_count") val itemCount: Int,
    @ColumnInfo(name = "cover_media_id") val coverMediaId: Long?,
    @ColumnInfo(name = "cover_pinned") val coverPinned: Boolean,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
    /** Live collections only: the saved query (JSON, see the data layer's SearchQueryCodec). */
    @ColumnInfo(name = "query_json") val queryJson: String?,
    val pinned: Boolean,
)

/**
 * Manual collection membership. [sortKey] mirrors `media.sort_taken` (kept in step by trigger) so a
 * page of members is one index range on `(collection_id, sort_key, media_id)`.
 */
@Entity(
    tableName = "collection_members",
    primaryKeys = ["collection_id", "media_id"],
    indices = [Index("media_id"), Index("collection_id", "sort_key", "media_id")],
)
data class CollectionMemberEntity(
    @ColumnInfo(name = "collection_id") val collectionId: Long,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "added_at") val addedAtMillis: Long,
    @ColumnInfo(name = "sort_key") val sortKey: Long,
)

@Entity(tableName = "favorites", indices = [Index("favorited_at", "media_id")])
data class FavoriteEntity(
    @PrimaryKey @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "favorited_at") val favoritedAtMillis: Long,
)

/**
 * Trash mirror. [system] = 1 when the item sits in MediaStore's own trash (`IS_TRASHED`), so the
 * platform purges it; 0 for the Gallery-managed trash. [confirmed] = 1 once the provider accepted
 * the change (consent granted or a direct write), so a sync pass during the consent dialog never
 * mistakes a still-visible item for an external restore.
 */
@Entity(tableName = "trash", indices = [Index("trashed_at", "media_id"), Index("expires_at")])
data class TrashEntity(
    @PrimaryKey @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "original_relative_path") val originalRelativePath: String?,
    @ColumnInfo(name = "trashed_at") val trashedAtMillis: Long,
    @ColumnInfo(name = "expires_at") val expiresAtMillis: Long,
    val system: Boolean,
    val confirmed: Boolean,
)

/**
 * Durable move/copy journal: one op plus one row per item. Item states advance only after the
 * effect they describe is durable, so recovery after process death never deletes a source whose
 * copy was not verified (see the data layer's MoveEngine).
 */
@Entity(tableName = "move_ops", indices = [Index("state")])
data class MoveOpEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
    @ColumnInfo(name = "dest_source_id") val destSourceId: Long,
    @ColumnInfo(name = "dest_path") val destPath: String,
    val copy: Boolean,
    /** 0 = running, 1 = finished. */
    val state: Int,
    @ColumnInfo(name = "finished_at") val finishedAtMillis: Long?,
)

@Entity(tableName = "move_items", primaryKeys = ["op_id", "media_id"], indices = [Index("state")])
data class MoveItemEntity(
    @ColumnInfo(name = "op_id") val opId: Long,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    /** See `MoveItemState` constants in the data layer. */
    val state: Int,
    @ColumnInfo(name = "source_uri") val sourceUri: String,
    @ColumnInfo(name = "source_path") val sourcePath: String?,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    val video: Boolean,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    /** Pending/published copy, recorded *before* any byte is written. */
    @ColumnInfo(name = "dest_uri") val destUri: String?,
    @ColumnInfo(name = "dest_name") val destName: String?,
    val error: String?,
)
