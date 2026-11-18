package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/** A person: user-named or an unnamed group. Names are user-provided only. */
@Entity(tableName = "persons", indices = [Index("is_me")])
data class PersonEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String?,
    @ColumnInfo(name = "cover_face_id") val coverFaceId: Long?,
    @ColumnInfo(name = "cover_pinned") val coverPinned: Boolean,
    @ColumnInfo(name = "photo_count") val photoCount: Int,
    @ColumnInfo(name = "is_me") val isMe: Boolean,
    val hidden: Boolean,
    @ColumnInfo(name = "pending_review") val pendingReview: Int,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
)

/**
 * One face observation. [sortKey] mirrors `media.sort_taken` (trigger) so a person's photos page by
 * index. [embedding] is the identity vector (int8) when the ML runtime supplied one; manual tags
 * have none. Box columns avoid the SQL keywords `left`/`right`.
 */
@Entity(
    tableName = "faces",
    indices =
        [
            Index("media_id"),
            Index("person_id", "sort_key", "media_id"),
            Index("cluster_id"),
        ],
)
data class FaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "box_l") val boxLeft: Float,
    @ColumnInfo(name = "box_t") val boxTop: Float,
    @ColumnInfo(name = "box_r") val boxRight: Float,
    @ColumnInfo(name = "box_b") val boxBottom: Float,
    /** Null for manual tags (no detector quality). */
    val quality: Float?,
    @ColumnInfo(name = "size_px") val sizePx: Int,
    val frontal: Boolean,
    val sharp: Boolean,
    val occluded: Boolean,
    @ColumnInfo(name = "person_id") val personId: Long?,
    @ColumnInfo(name = "cluster_id") val clusterId: Long?,
    /** `FaceAssignment` ordinal. */
    val assignment: Int,
    /** Clustering was unsure: queue for one-at-a-time review. */
    val ambiguous: Boolean,
    @ColumnInfo(name = "sort_key") val sortKey: Long,
    val embedding: ByteArray?,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
    /** Null marks legacy evidence whose model/preprocessing provenance is unknown. */
    @ColumnInfo(name = "embedding_producer") val embeddingProducer: String? = null,
    @ColumnInfo(name = "embedding_revision") val embeddingRevision: Long? = null,
)

@Entity(tableName = "face_clusters", indices = [Index("person_id")])
data class FaceClusterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "person_id") val personId: Long?,
    @ColumnInfo(name = "face_count") val faceCount: Int,
    /** Comma-separated face ids, best first (at most 8). */
    val representatives: String,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
)

/**
 * User decisions as clustering constraints: [kind] 0 = must-link (face belongs to person), 1 =
 * cannot-link (face is not this person). They survive every re-analysis and model upgrade.
 */
@Entity(tableName = "face_constraints", indices = [Index("face_id"), Index("person_id")])
data class FaceConstraintEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "face_id") val faceId: Long,
    @ColumnInfo(name = "person_id") val personId: Long,
    val kind: Int,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
) {
    companion object {
        const val MUST_LINK: Int = 0
        const val CANNOT_LINK: Int = 1
    }
}
