package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/** An app-private cutout file (pixels + mask) and the source region it came from. */
@Entity(tableName = "cutouts", indices = [Index("media_id")])
data class CutoutEntity(
    @PrimaryKey val key: String,
    val revision: Long,
    val width: Int,
    val height: Int,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "box_l") val boxLeft: Float,
    @ColumnInfo(name = "box_t") val boxTop: Float,
    @ColumnInfo(name = "box_r") val boxRight: Float,
    @ColumnInfo(name = "box_b") val boxBottom: Float,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
)

@Entity(tableName = "wardrobe_items", indices = [Index("category"), Index("updated_at")])
data class WardrobeItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** `GarmentCategory` name (stable across enum reordering). */
    val category: String,
    @ColumnInfo(name = "custom_label") val customCategoryLabel: String?,
    /** `Ownership` name. */
    val ownership: String,
    @ColumnInfo(name = "cover_key") val coverKey: String?,
    @ColumnInfo(name = "color_argb") val colorArgb: Int?,
    val notes: String?,
    @ColumnInfo(name = "seen_in") val seenInPhotos: Int,
    /** Garment retrieval vector (int8), when the ML runtime supplied one. */
    val vector: ByteArray?,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
)

@Entity(tableName = "wardrobe_views", indices = [Index("item_id")])
data class WardrobeViewEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "item_id") val itemId: Long,
    /** `ItemViewKind` ordinal. */
    val kind: Int,
    @ColumnInfo(name = "cutout_key") val cutoutKey: String,
    @ColumnInfo(name = "observation_id") val observationId: Long?,
)

@Entity(
    tableName = "garment_observations",
    indices = [Index("status", "score"), Index("item_id"), Index("media_id")],
)
data class GarmentObservationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "box_l") val boxLeft: Float,
    @ColumnInfo(name = "box_t") val boxTop: Float,
    @ColumnInfo(name = "box_r") val boxRight: Float,
    @ColumnInfo(name = "box_b") val boxBottom: Float,
    /** `GarmentCategory` name, null when the detector abstained. */
    val category: String?,
    @ColumnInfo(name = "person_id") val personId: Long?,
    /** `ObservationStatus` ordinal. */
    val status: Int,
    @ColumnInfo(name = "item_id") val itemId: Long?,
    @ColumnInfo(name = "suggested_item_id") val suggestedItemId: Long?,
    @ColumnInfo(name = "cutout_key") val cutoutKey: String?,
    /** Detector confidence, only for ordering the tray (never shown). */
    val score: Float,
    val vector: ByteArray?,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
)

/** Photos already scanned for garments (scan is idempotent per photo). */
@Entity(tableName = "wardrobe_scans")
data class WardrobeScanEntity(
    @PrimaryKey @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "scanned_at") val scannedAtMillis: Long,
)

@Entity(tableName = "outfits", indices = [Index("updated_at")])
data class OutfitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
)

@Entity(
    tableName = "outfit_pieces",
    primaryKeys = ["outfit_id", "item_id"],
    indices = [Index("item_id")],
)
data class OutfitPieceEntity(
    @ColumnInfo(name = "outfit_id") val outfitId: Long,
    @ColumnInfo(name = "item_id") val itemId: Long,
    val cx: Float,
    val cy: Float,
    val w: Float,
    val h: Float,
    val z: Int,
    val pinned: Boolean,
)

@Entity(tableName = "outfit_previews", primaryKeys = ["outfit_id", "render_key"])
data class OutfitPreviewEntity(
    @ColumnInfo(name = "outfit_id") val outfitId: Long,
    @ColumnInfo(name = "render_key") val renderKey: String,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
)

/**
 * A private reference photo. Pixels live encrypted in `noBackupFilesDir/reference/[fileName]`.
 * [removedAtMillis] marks a removal still inside its Undo window; the file is purged after it.
 */
@Entity(tableName = "reference_photos", indices = [Index("slot")])
data class ReferencePhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** `ReferenceSlot` ordinal. */
    val slot: Int,
    val revision: Long,
    val width: Int,
    val height: Int,
    @ColumnInfo(name = "file_name") val fileName: String,
    /** Serialized check results; null while checks are pending. */
    @ColumnInfo(name = "checks_json") val checksJson: String?,
    val blocked: Boolean,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
    @ColumnInfo(name = "removed_at") val removedAtMillis: Long?,
)
