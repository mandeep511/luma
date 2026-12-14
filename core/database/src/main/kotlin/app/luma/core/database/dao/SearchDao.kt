package app.luma.core.database.dao

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RoomRawQuery
import androidx.room3.Upsert
import app.luma.core.database.IndexScope
import app.luma.core.database.model.ExploreSpaceEntity
import app.luma.core.database.model.KvEntity
import app.luma.core.database.model.MediaDocumentEntity
import app.luma.core.database.model.MediaTextEntity
import app.luma.core.database.model.MediaVectorEntity
import app.luma.core.database.model.SearchRecentEntity
import app.luma.core.database.model.VectorSpaceEntity
import kotlinx.coroutines.flow.Flow

/** An exact/literal match: the cell fields plus what matched, for evidence. */
data class TextHitRow(
    val id: Long,
    val uri: String,
    val kind: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "relative_path") val relativePath: String?,
    val place: String?,
    /** FTS5 `snippet()` of the best column, with \u0001/\u0002 around matched terms. */
    val snippet: String?,
)

/**
 * One exact/prefix FTS row with a snippet per indexed column, so the ranker can tell whether the
 * match was the file name, OCR text, place or path instead of treating every match alike.
 */
data class LexicalRow(
    val id: Long,
    val uri: String,
    val kind: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "relative_path") val relativePath: String?,
    val place: String?,
    @ColumnInfo(name = "name_snippet") val nameSnippet: String?,
    @ColumnInfo(name = "folder_snippet") val folderSnippet: String?,
    @ColumnInfo(name = "place_snippet") val placeSnippet: String?,
    @ColumnInfo(name = "ocr_snippet") val ocrSnippet: String?,
    @ColumnInfo(name = "ocr_text") val ocrText: String?,
)

/** Candidate rows for the bounded fuzzy fallback; verified in Kotlin before ranking. */
data class FuzzyRow(
    val id: Long,
    val uri: String,
    val kind: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "relative_path") val relativePath: String?,
    @ColumnInfo(name = "ocr_text") val ocrText: String?,
)

/** A cell for a ranked hit (vector or filter-only), fetched by id. */
data class HitCellRow(
    val id: Long,
    val uri: String,
    val kind: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
)

data class VectorRow(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    val seq: Long,
    val bits: ByteArray,
    val quant: ByteArray,
)

data class LabelRow(val label: String, val n: Int)

data class CollectionNameRow(val id: Long, val name: String)

data class CurrentImageVectorRow(@ColumnInfo(name = "media_id") val mediaId: Long, val seq: Long)

@Dao
interface SearchDao {
    @RawQuery suspend fun textHits(query: RoomRawQuery): List<TextHitRow>

    @RawQuery suspend fun lexicalRows(query: RoomRawQuery): List<LexicalRow>

    @RawQuery suspend fun fuzzyRows(query: RoomRawQuery): List<FuzzyRow>

    @RawQuery suspend fun ids(query: RoomRawQuery): List<Long>

    @Query("SELECT media_id FROM media_documents WHERE media_id IN (:ids)")
    suspend fun documentIds(ids: List<Long>): List<Long>

    @Query("SELECT id, name FROM collections")
    suspend fun collectionNames(): List<CollectionNameRow>

    @Query(
        "SELECT media_id FROM collection_members WHERE collection_id = :id " +
            "ORDER BY sort_key DESC, media_id DESC LIMIT :limit"
    )
    suspend fun collectionMembers(id: Long, limit: Int): List<Long>

    @Query(
        """
        SELECT m.id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees FROM media m
        WHERE m.id IN (:ids) AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        """
    )
    suspend fun cells(ids: List<Long>): List<HitCellRow>

    // ---- OCR / place text ----

    @Upsert suspend fun upsertText(row: MediaTextEntity)

    @Upsert suspend fun upsertDocument(row: MediaDocumentEntity)

    @Query("DELETE FROM media_documents WHERE media_id = :mediaId")
    suspend fun deleteDocument(mediaId: Long)

    @Query("DELETE FROM media_documents WHERE model != :model")
    suspend fun deleteOtherDocumentModels(model: String)

    @Query("SELECT * FROM media_documents WHERE media_id = :mediaId")
    suspend fun document(mediaId: Long): MediaDocumentEntity?

    @Query("UPDATE media_fts SET ocr = :text WHERE rowid = :mediaId")
    suspend fun setFtsOcr(mediaId: Long, text: String)

    @Query("UPDATE media_fts SET place = :place WHERE rowid = :mediaId")
    suspend fun setFtsPlace(mediaId: Long, place: String)

    @Query("SELECT * FROM media_text WHERE media_id = :mediaId")
    suspend fun text(mediaId: Long): MediaTextEntity?

    @Query("DELETE FROM media_text WHERE media_id = :mediaId") suspend fun deleteText(mediaId: Long)

    /** Committed reads for the current revision only: legacy or changed files are not counted. */
    @Query(
        """
        SELECT COUNT(*) FROM media_text t
        JOIN media m ON m.id = t.media_id AND m.revision = t.revision
        WHERE m.kind = 0 AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        """
    )
    fun observeTextCount(): Flow<Int>

    /**
     * Photos with at least one current face row: the People coverage card's evidence. The faces
     * table is purged by "Delete face data", so this count drops to zero with the data, unlike the
     * ML ledger's `done` rows, which record scheduling history and never decrement (W5). Lives here
     * rather than in PeopleDao so the coverage repository reads its whole story from one DAO.
     */
    @Query(
        """
        SELECT COUNT(DISTINCT f.media_id) FROM faces f
        JOIN media m ON m.id = f.media_id
        WHERE m.kind = 0 AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        """
    )
    fun observeFacePhotoCount(): Flow<Int>

    /**
     * Text rows whose media is gone or has a newer revision. Their FTS copy is cleared by the
     * bridge in the same transaction, so a changed file never keeps searchable text from its old
     * contents.
     */
    @Query(
        """
        SELECT t.media_id FROM media_text t LEFT JOIN media m ON m.id = t.media_id
        WHERE m.id IS NULL OR m.revision != t.revision
        ORDER BY t.media_id LIMIT :limit
        """
    )
    suspend fun staleTextIds(limit: Int): List<Long>

    // ---- vectors ----

    @Query("SELECT * FROM vector_spaces WHERE space = :space AND active = 1 LIMIT 1")
    suspend fun activeSpace(space: String): VectorSpaceEntity?

    @Query("SELECT * FROM vector_spaces WHERE space = :space AND model = :model LIMIT 1")
    suspend fun spaceRow(space: String, model: String): VectorSpaceEntity?

    @Upsert suspend fun upsertSpace(row: VectorSpaceEntity)

    @Query("UPDATE vector_spaces SET active = 0 WHERE space = :space AND model != :model")
    suspend fun deactivateOtherModels(space: String, model: String)

    @Query("SELECT IFNULL(MAX(seq), 0) FROM media_vectors") suspend fun maxSeq(): Long

    @Query(
        """
        SELECT media_id, seq, bits, quant FROM media_vectors
        WHERE space = :space AND model = :model AND seq > :afterSeq ORDER BY seq LIMIT :limit
        """
    )
    suspend fun vectorsAfter(
        space: String,
        model: String,
        afterSeq: Long,
        limit: Int,
    ): List<VectorRow>

    @Query(
        "SELECT media_id, seq, bits, quant FROM media_vectors WHERE media_id = :mediaId AND model = :model"
    )
    suspend fun vectorOf(mediaId: Long, model: String): VectorRow?

    /** Only exact current image identities are eligible; legacy rows require reindexing. */
    @Query(
        """
        SELECT m.id FROM media m
        JOIN media_vectors v ON v.media_id = m.id AND v.space = 'image' AND v.model = :model
        JOIN kv_state k ON k.`key` = 'ml.image.identity:' || m.id
          AND k.value = :model || ':' || m.revision
        WHERE m.accessible = 1 AND m.hidden = 0 AND m.kind = 0 AND m.id > :after
          AND ${IndexScope.MEDIA}
        ORDER BY m.id LIMIT :limit
        """
    )
    suspend fun currentImageIdsPage(model: String, after: Long, limit: Int): List<Long>

    @Query(
        """
        SELECT v.seq FROM media m
        JOIN media_vectors v ON v.media_id = m.id AND v.space = 'image' AND v.model = :model
        JOIN kv_state k ON k.`key` = 'ml.image.identity:' || m.id
          AND k.value = :model || ':' || m.revision
        WHERE m.id = :id AND m.accessible = 1 AND m.hidden = 0 AND m.kind = 0
          AND ${IndexScope.MEDIA}
        """
    )
    suspend fun currentImageSequence(model: String, id: Long): Long?

    /** Final bounded result validation closes the asynchronous invalidation delivery window. */
    @Query(
        """
        SELECT v.media_id, v.seq FROM media m
        JOIN media_vectors v ON v.media_id = m.id AND v.space = 'image' AND v.model = :model
        JOIN kv_state k ON k.`key` = 'ml.image.identity:' || m.id
          AND k.value = :model || ':' || m.revision
        WHERE m.id IN (:ids) AND m.accessible = 1 AND m.hidden = 0 AND m.kind = 0
          AND ${IndexScope.MEDIA}
        """
    )
    suspend fun currentImageVectors(model: String, ids: List<Long>): List<CurrentImageVectorRow>

    @Upsert suspend fun upsertVectors(rows: List<MediaVectorEntity>)

    /** Explicit rollback cleanup only; returns the number of dropped rows. */
    @Query("DELETE FROM media_vectors WHERE space = :space AND model != :model")
    suspend fun deleteOtherModelVectors(space: String, model: String): Int

    @Query("DELETE FROM vector_spaces WHERE space = :space AND model != :model")
    suspend fun deleteOtherModelSpaces(space: String, model: String): Int

    /**
     * Points each image identity at [model] for assets that have a row in it. This is the reader's
     * "current vector" marker, so it moves only at publication: a rebuild (or its undo) must never
     * hide the old corpus by re-pointing the marker early.
     */
    @Query(
        """
        UPDATE kv_state
        SET value = :model || ':' || (
            SELECT m.revision FROM media m
            WHERE m.id = CAST(
                substr(kv_state.`key`, length('ml.image.identity:') + 1) AS INTEGER
            )
        )
        WHERE `key` LIKE 'ml.image.identity:%'
          AND EXISTS (
            SELECT 1 FROM media_vectors v
            WHERE v.media_id = CAST(
                    substr(kv_state.`key`, length('ml.image.identity:') + 1) AS INTEGER
                )
              AND v.model = :model
          )
        """
    )
    suspend fun repointImageIdentities(model: String): Int

    /**
     * Photos with a vector in the **active** space that the reader can actually rank: the same
     * visible-media filter the grid uses, plus the active model. Rows of an inactive model are
     * rollback insurance (or a migration target that is still draining) and are never searchable,
     * so counting them would overstate progress. Joining `vector_spaces` and `media` also makes
     * activation, deletion and hiding invalidate this flow.
     */
    @Query(
        """
        SELECT COUNT(*) FROM media_vectors v
        JOIN media m ON m.id = v.media_id
        JOIN kv_state k ON k.`key` = 'ml.image.identity:' || m.id
          AND k.value = v.model || ':' || m.revision
        WHERE v.space = 'image' AND m.kind = 0 AND m.accessible = 1 AND m.hidden = 0
          AND ${IndexScope.MEDIA} AND EXISTS (
            SELECT 1 FROM vector_spaces s
            WHERE s.space = v.space AND s.model = v.model AND s.active = 1
        )
        """
    )
    fun observeActiveImageVectorCount(): Flow<Int>

    // ---- suggestions ----

    @Query(
        """
        SELECT place_name AS label, COUNT(*) AS n FROM media_metadata
        WHERE place_name IS NOT NULL AND place_name LIKE :prefix || '%' ESCAPE '\'
        GROUP BY place_name ORDER BY n DESC LIMIT :limit
        """
    )
    suspend fun placesLike(prefix: String, limit: Int): List<LabelRow>

    @Query(
        """
        SELECT name AS label, photo_count AS n FROM persons
        WHERE hidden = 0 AND photo_count > 0 AND name IS NOT NULL
          AND name LIKE :prefix || '%' ESCAPE '\'
        ORDER BY photo_count DESC LIMIT :limit
        """
    )
    suspend fun peopleLike(prefix: String, limit: Int): List<LabelRow>

    @Query("SELECT id FROM persons WHERE name = :name AND hidden = 0 LIMIT 1")
    suspend fun personNamed(name: String): Long?

    @Query(
        """
        SELECT name AS label, item_count AS n FROM collections
        WHERE name LIKE :prefix || '%' ESCAPE '\' ORDER BY updated_at DESC LIMIT :limit
        """
    )
    suspend fun collectionsLike(prefix: String, limit: Int): List<LabelRow>

    // ---- recents ----

    @Query("SELECT * FROM search_recent ORDER BY used_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SearchRecentEntity>>

    @Query("SELECT * FROM search_recent WHERE query_key = :key")
    suspend fun recent(key: String): SearchRecentEntity?

    @Insert suspend fun insertRecent(row: SearchRecentEntity): Long

    @Query("UPDATE search_recent SET used_at = :now, query_json = :json WHERE id = :id")
    suspend fun touchRecent(id: Long, json: String, now: Long)

    @Query(
        """
        DELETE FROM search_recent WHERE id NOT IN
          (SELECT id FROM search_recent ORDER BY used_at DESC LIMIT :keep)
        """
    )
    suspend fun trimRecent(keep: Int)

    @Query("DELETE FROM search_recent") suspend fun clearRecent()

    // ---- explore ----

    @Query("SELECT * FROM explore_spaces ORDER BY pinned DESC, ord ASC, added_at ASC")
    fun observeSpaces(): Flow<List<ExploreSpaceEntity>>

    @Query("SELECT * FROM explore_spaces ORDER BY pinned DESC, ord ASC, added_at ASC")
    suspend fun spaces(): List<ExploreSpaceEntity>

    @Upsert suspend fun upsertSpace(row: ExploreSpaceEntity)

    @Upsert suspend fun upsertSpaces(rows: List<ExploreSpaceEntity>)

    @Query("DELETE FROM explore_spaces WHERE id = :id") suspend fun deleteSpace(id: String)

    // ---- small durable state ----

    @Query("SELECT value FROM kv_state WHERE `key` = :key") suspend fun kv(key: String): String?

    @Query("SELECT value FROM kv_state WHERE `key` = :key")
    fun observeKv(key: String): Flow<String?>

    @Upsert suspend fun putKv(row: KvEntity)

    /** Indexed keyset pages: reconciliation never materializes all identity rows. */
    @Query(
        "SELECT `key` FROM kv_state WHERE `key` >= 'ml.image.identity:' AND `key` < 'ml.image.identity;' AND `key` > :after ORDER BY `key` LIMIT :limit"
    )
    suspend fun imageIdentityKeysPage(after: String, limit: Int): List<String>

    @Query("DELETE FROM kv_state WHERE `key` IN (:keys)")
    suspend fun deleteIdentityKeys(keys: List<String>)

    @Query("DELETE FROM kv_state WHERE `key` = :key") suspend fun deleteKv(key: String)

    /** A consent purge forgets every per-person nearby exclusion with the face evidence. */
    @Query("DELETE FROM kv_state WHERE `key` LIKE 'people.nearby.%'")
    suspend fun deletePeopleNearbyState()
}
