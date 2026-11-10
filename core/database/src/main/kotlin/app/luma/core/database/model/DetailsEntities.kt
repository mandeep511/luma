package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * Lazy side table: what the details pass read from inside the file, cached per [revision] so the
 * file is opened at most once per revision. [ok] = false records an unreadable file (so Details can
 * say so without retrying on every open).
 */
@Entity(tableName = "media_metadata")
data class MediaMetadataEntity(
    @PrimaryKey @ColumnInfo(name = "media_id") val mediaId: Long,
    val revision: Long,
    @ColumnInfo(name = "read_at") val readAtMillis: Long,
    val ok: Boolean,
    val make: String?,
    val model: String?,
    val lens: String?,
    @ColumnInfo(name = "focal_mm") val focalLengthMm: Float?,
    @ColumnInfo(name = "focal_35") val focalLength35mm: Int?,
    @ColumnInfo(name = "f_number") val fNumber: Float?,
    @ColumnInfo(name = "exposure_s") val exposureSeconds: Double?,
    val iso: Int?,
    val bias: Float?,
    val flash: Boolean?,
    @ColumnInfo(name = "white_balance") val whiteBalance: String?,
    val software: String?,
    @ColumnInfo(name = "taken_millis") val takenMillis: Long?,
    @ColumnInfo(name = "taken_has_offset") val takenHasOffset: Boolean,
    @ColumnInfo(name = "utc_offset") val utcOffsetSeconds: Int?,
    @ColumnInfo(name = "file_meta_millis") val fileMetadataMillis: Long?,
    val latitude: Double?,
    val longitude: Double?,
    val altitude: Double?,
    val accuracy: Float?,
    @ColumnInfo(name = "color_space") val colorSpace: String?,
    @ColumnInfo(name = "ultra_hdr") val ultraHdr: Boolean,
    @ColumnInfo(name = "motion_photo") val motionPhoto: Boolean,
    @ColumnInfo(name = "has_exif") val hasExif: Boolean,
    @ColumnInfo(name = "truncated_bytes") val truncatedReadableBytes: Long?,
    /** From the offline gazetteer, when one is installed. */
    @ColumnInfo(name = "place_name") val placeName: String?,
)

/** Gallery-side overrides ("Set by you"). Never written to the file. */
@Entity(tableName = "media_overrides")
data class MediaOverrideEntity(
    @PrimaryKey @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "date_millis") val dateMillis: Long?,
    @ColumnInfo(name = "date_offset") val dateUtcOffsetSeconds: Int?,
    @ColumnInfo(name = "date_set_at") val dateSetAtMillis: Long?,
    val latitude: Double?,
    val longitude: Double?,
    @ColumnInfo(name = "location_set_at") val locationSetAtMillis: Long?,
    /** Per-photo "Remove location from shared copies"; null follows the global setting. */
    @ColumnInfo(name = "strip_location") val stripLocationOnShare: Boolean?,
)

/** One saved edit recipe version. At most one row per media is [active]. */
@Entity(
    tableName = "edit_recipes",
    indices = [Index("media_id", "saved_at"), Index("media_id", "active")],
)
data class EditRecipeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "recipe_json") val recipeJson: String,
    @ColumnInfo(name = "source_fingerprint") val sourceFingerprint: String,
    @ColumnInfo(name = "step_count") val stepCount: Int,
    @ColumnInfo(name = "saved_at") val savedAtMillis: Long,
    val active: Boolean,
)

/**
 * AI-information result per media item (docs/research/ai-image-provenance.md §6.3). Keyed by media
 * id plus [revision] rather than the content fingerprint until the ML runtime's fingerprints are
 * available in this database (noted in core/data/IMPLEMENTATION_NOTES.md).
 */
@Entity(tableName = "ai_provenance", indices = [Index("state")])
data class ProvenanceEntity(
    @PrimaryKey @ColumnInfo(name = "media_id") val mediaId: Long,
    val revision: Long,
    /** `AiInfoState` ordinal. */
    val state: Int,
    @ColumnInfo(name = "evidence_mask") val evidenceMask: Int,
    @ColumnInfo(name = "source_type") val sourceType: String?,
    val generator: String?,
    /** Serialized `ProvenanceSignal` list (JSON). */
    @ColumnInfo(name = "signals_json") val signalsJson: String,
    @ColumnInfo(name = "checked_at") val checkedAtMillis: Long,
    @ColumnInfo(name = "parser_version") val parserVersion: String,
    @ColumnInfo(name = "user_check_found") val userCheckFound: Boolean?,
    /** `WatermarkService` ordinal. */
    @ColumnInfo(name = "user_check_service") val userCheckService: Int?,
    @ColumnInfo(name = "user_check_at") val userCheckAtMillis: Long?,
)

/**
 * Gallery's own record of an image it generated ("Generated in Gallery"; provenance `AI_LUMA`).
 * Written by the generation service; [mediaId] is set once the render is saved to the library.
 */
@Entity(tableName = "generated_renders", indices = [Index("media_id")])
data class GeneratedRenderEntity(
    @PrimaryKey @ColumnInfo(name = "render_key") val renderKey: String,
    @ColumnInfo(name = "media_id") val mediaId: Long?,
    val provider: String,
    val model: String,
    /** `GenFeature` name. */
    val feature: String,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
    /** Comma-separated `WardrobeItemId` values. */
    @ColumnInfo(name = "source_items") val sourceItems: String,
    @ColumnInfo(name = "reference_revision") val referenceRevision: Long?,
    @ColumnInfo(name = "cost_micros") val costMicrosUsd: Long?,
    @ColumnInfo(name = "provider_signals") val providerSignalsFound: Boolean?,
)
