package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index

/**
 * One detected object label on one photo (COCO class names, contiguous class ids 0..79). Rows are
 * replaced as a set per media item and stamped with the source [revision] and producer [version], so
 * a re-detection or a changed file never leaves a stale label searchable.
 *
 * [count] is how many instances of this label the photo has; [bestScore] is the confidence of the
 * best one (0..1). Boxes are not kept: they are a viewer-time overlay, not catalog state.
 */
@Entity(
    tableName = "media_objects",
    primaryKeys = ["media_id", "label"],
    indices = [Index("media_id"), Index("label")],
)
data class MediaObjectEntity(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    /** Source revision the detection ran against; rows with an older revision are stale. */
    val revision: Long,
    val label: String,
    @ColumnInfo(name = "class_id") val classId: Int,
    val count: Int,
    @ColumnInfo(name = "best_score") val bestScore: Float,
    /** Producer version, e.g. `objects.coco80@1`; invalidates rows from another model. */
    val version: String,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
)
