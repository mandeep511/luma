package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * OCR text per item (mirrored into `media_fts.ocr`). [revision] is the source revision the read ran
 * against: a row whose revision no longer matches `media.revision` is stale and is pruned (its FTS
 * copy is cleared), so a changed file never keeps searchable text from its previous contents.
 */
@Entity(tableName = "media_text")
data class MediaTextEntity(
    @PrimaryKey @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "ocr_text") val ocrText: String,
    /** Producer version (`ocr.ppocrv6s@3e5c5c6`), for invalidation. */
    val version: String,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
    /** Source revision the OCR pass ran against; 0 only for legacy rows. */
    @ColumnInfo(name = "revision", defaultValue = "0") val revision: Long = 0,
    /**
     * Line geometry for on-photo text selection ([app.luma.core.model.OcrLineCodec]); empty for
     * legacy rows that only stored the combined string.
     */
    @ColumnInfo(name = "lines", defaultValue = "") val lines: String = "",
)

/**
 * One semantic vector per (item, model) and space (ml-runtime.md §15 D4): 256-D sign bits (32 bytes)
 * for the Hamming prefilter and 256-D int8 (256 bytes) quantized with the space's per-dimension
 * scales. [seq] increases on every write so the in-memory index refreshes incrementally.
 *
 * The key includes [model] on purpose: the vector identity is the *space*, not the photo. Keeping the
 * old space's row beside the new one is what makes a corpus migration reversible — the reader only
 * ever scans the active store id (schema v8, migration 7 -> 8).
 */
@Entity(
    tableName = "media_vectors",
    primaryKeys = ["media_id", "model"],
    indices = [Index("seq", unique = true)],
)
data class MediaVectorEntity(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    val space: String,
    val model: String,
    val seq: Long,
    val bits: ByteArray,
    val quant: ByteArray,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
)

/** Per-dimension int8 scales for one (space, model): `x[d] ≈ quant[d] * scales[d]`. */
@Entity(tableName = "vector_spaces", primaryKeys = ["space", "model"])
data class VectorSpaceEntity(
    val space: String,
    val model: String,
    val dims: Int,
    /** Little-endian float32 × [dims]. */
    val scales: ByteArray,
    val active: Boolean,
)

@Entity(
    tableName = "search_recent",
    indices = [Index("query_key", unique = true), Index("used_at")],
)
data class SearchRecentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Normalized identity of the query, for de-duplication. */
    @ColumnInfo(name = "query_key") val queryKey: String,
    @ColumnInfo(name = "query_json") val queryJson: String,
    @ColumnInfo(name = "used_at") val usedAtMillis: Long,
)

/** A configured Explore space. */
@Entity(tableName = "explore_spaces")
data class ExploreSpaceEntity(
    @PrimaryKey val id: String,
    /** `ExploreSpaceKind` name. */
    val kind: String,
    val pinned: Boolean,
    val ord: Int,
    @ColumnInfo(name = "collection_id") val collectionId: Long?,
    @ColumnInfo(name = "added_at") val addedAtMillis: Long,
)

/** Small durable key/value state owned by the data layer (consents, one-shot migrations). */
@Entity(tableName = "kv_state") data class KvEntity(@PrimaryKey val key: String, val value: String)
