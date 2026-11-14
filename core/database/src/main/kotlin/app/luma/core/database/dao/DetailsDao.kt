package app.luma.core.database.dao

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Upsert
import app.luma.core.database.model.EditRecipeEntity
import app.luma.core.database.model.GeneratedRenderEntity
import app.luma.core.database.model.MediaMetadataEntity
import app.luma.core.database.model.MediaOverrideEntity
import app.luma.core.database.model.ProvenanceEntity
import kotlinx.coroutines.flow.Flow

/**
 * The catalog side of the details sheet in one row: media facts, source and folder captions, and
 * the small Gallery-side state (override, favorite, memberships, edit state). Observed as one
 * query; collectors rebuild only when this row actually changes.
 */
data class DetailsCatalogRow(
    val id: Long,
    @ColumnInfo(name = "source_id") val sourceId: Long,
    val uri: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "relative_path") val relativePath: String?,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    val kind: Int,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "width_px") val widthPx: Int,
    @ColumnInfo(name = "height_px") val heightPx: Int,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "date_taken") val dateTakenMillis: Long?,
    @ColumnInfo(name = "date_added") val dateAddedMillis: Long,
    @ColumnInfo(name = "date_modified") val dateModifiedMillis: Long,
    @ColumnInfo(name = "sort_taken") val sortTakenMillis: Long,
    @ColumnInfo(name = "date_source") val dateSource: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    val accessible: Int,
    val hidden: Int,
    @ColumnInfo(name = "source_kind") val sourceKind: Int,
    @ColumnInfo(name = "source_label") val sourceLabel: String,
    @ColumnInfo(name = "source_access") val sourceAccess: Int,
    @ColumnInfo(name = "source_last_sync") val sourceLastSyncMillis: Long,
    @ColumnInfo(name = "o_date_millis") val overrideDateMillis: Long?,
    @ColumnInfo(name = "o_date_offset") val overrideDateOffset: Int?,
    @ColumnInfo(name = "o_date_set_at") val overrideDateSetAt: Long?,
    @ColumnInfo(name = "o_latitude") val overrideLatitude: Double?,
    @ColumnInfo(name = "o_longitude") val overrideLongitude: Double?,
    @ColumnInfo(name = "o_location_set_at") val overrideLocationSetAt: Long?,
    @ColumnInfo(name = "o_strip_location") val overrideStripLocation: Boolean?,
    val favorite: Boolean,
    /** Comma-separated collection ids, ascending; null when none. */
    val collections: String?,
    @ColumnInfo(name = "edit_active_steps") val editActiveSteps: Int?,
    @ColumnInfo(name = "edit_active_at") val editActiveAt: Long?,
    @ColumnInfo(name = "edit_active_fp") val editActiveFingerprint: String?,
    @ColumnInfo(name = "edit_last_steps") val editLastSteps: Int?,
    @ColumnInfo(name = "edit_last_at") val editLastAt: Long?,
)

/** OCR text committed for the file's current revision (null when never read or stale). */
data class OcrDetailsRow(
    @ColumnInfo(name = "ocr_text") val text: String,
    @ColumnInfo(name = "ocr_version") val version: String,
    @ColumnInfo(name = "ocr_lines") val lines: String = "",
)

/** One detected label for the viewer's details. */
data class ObjectDetailRow(
    val label: String,
    @ColumnInfo(name = "class_id") val classId: Int,
    val count: Int,
    @ColumnInfo(name = "best_score") val bestScore: Float,
)

/** Compact edit state for one item. */
data class EditStateRow(
    @ColumnInfo(name = "active_steps") val activeSteps: Int?,
    @ColumnInfo(name = "active_at") val activeAt: Long?,
    @ColumnInfo(name = "active_fp") val activeFingerprint: String?,
    @ColumnInfo(name = "last_steps") val lastSteps: Int?,
    @ColumnInfo(name = "last_at") val lastAt: Long?,
    val revision: Long?,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long?,
    @ColumnInfo(name = "date_modified") val dateModifiedMillis: Long?,
    @ColumnInfo(name = "width_px") val widthPx: Int?,
    @ColumnInfo(name = "height_px") val heightPx: Int?,
)

@Dao
interface DetailsDao {
    @Query(
        """
        SELECT m.id, m.source_id, m.uri, m.display_name, m.relative_path, m.mime_type, m.kind,
               m.size_bytes, m.width_px, m.height_px, m.orientation_degrees, m.date_taken,
               m.date_added, m.date_modified, m.sort_taken, m.date_source, m.duration_ms,
               m.revision, m.accessible, m.hidden,
               s.kind AS source_kind, s.display_name AS source_label, s.access AS source_access,
               s.last_sync_millis AS source_last_sync,
               o.date_millis AS o_date_millis, o.date_offset AS o_date_offset,
               o.date_set_at AS o_date_set_at, o.latitude AS o_latitude,
               o.longitude AS o_longitude, o.location_set_at AS o_location_set_at,
               o.strip_location AS o_strip_location,
               EXISTS (SELECT 1 FROM favorites f WHERE f.media_id = m.id) AS favorite,
               (SELECT group_concat(cm.collection_id) FROM
                   (SELECT collection_id FROM collection_members WHERE media_id = m.id
                    ORDER BY collection_id) cm) AS collections,
               (SELECT e.step_count FROM edit_recipes e WHERE e.media_id = m.id AND e.active = 1
                 LIMIT 1) AS edit_active_steps,
               (SELECT e.saved_at FROM edit_recipes e WHERE e.media_id = m.id AND e.active = 1
                 LIMIT 1) AS edit_active_at,
               (SELECT e.source_fingerprint FROM edit_recipes e
                 WHERE e.media_id = m.id AND e.active = 1 LIMIT 1) AS edit_active_fp,
               (SELECT e.step_count FROM edit_recipes e WHERE e.media_id = m.id
                 ORDER BY e.saved_at DESC LIMIT 1) AS edit_last_steps,
               (SELECT e.saved_at FROM edit_recipes e WHERE e.media_id = m.id
                 ORDER BY e.saved_at DESC LIMIT 1) AS edit_last_at
        FROM media m
        JOIN sources s ON s.id = m.source_id
        LEFT JOIN media_overrides o ON o.media_id = m.id
        WHERE m.id = :id
        """
    )
    fun observeCatalog(id: Long): Flow<DetailsCatalogRow?>

    @Query(
        """
        SELECT t.ocr_text AS ocr_text, t.version AS ocr_version, t.lines AS ocr_lines
        FROM media m JOIN media_text t ON t.media_id = m.id AND t.revision = m.revision
        WHERE m.id = :id AND m.accessible = 1 AND m.hidden = 0
        """
    )
    fun observeOcr(id: Long): Flow<OcrDetailsRow?>

    @Query(
        """
        SELECT o.label AS label, o.class_id AS class_id, o.count AS count,
               o.best_score AS best_score FROM media_objects o
        JOIN media m ON m.id = o.media_id AND m.revision = o.revision
        WHERE o.media_id = :id AND m.accessible = 1 AND m.hidden = 0
        ORDER BY o.best_score DESC, o.count DESC, o.label ASC LIMIT 16
        """
    )
    fun observeObjects(id: Long): Flow<List<ObjectDetailRow>>

    @Query("SELECT * FROM media_metadata WHERE media_id = :id")
    suspend fun metadata(id: Long): MediaMetadataEntity?

    @Upsert suspend fun upsertMetadata(row: MediaMetadataEntity)

    @Query("SELECT * FROM media_overrides WHERE media_id = :id")
    suspend fun override(id: Long): MediaOverrideEntity?

    @Upsert suspend fun upsertOverride(row: MediaOverrideEntity)

    @Query("DELETE FROM media_overrides WHERE media_id = :id") suspend fun deleteOverride(id: Long)

    // ---- edits ----

    @Query("SELECT * FROM edit_recipes WHERE media_id = :id AND active = 1 LIMIT 1")
    fun observeActiveRecipe(id: Long): Flow<EditRecipeEntity?>

    @Query("SELECT * FROM edit_recipes WHERE media_id = :id AND active = 1 LIMIT 1")
    suspend fun activeRecipe(id: Long): EditRecipeEntity?

    @Query("SELECT * FROM edit_recipes WHERE media_id = :id ORDER BY saved_at DESC, id DESC")
    fun observeHistory(id: Long): Flow<List<EditRecipeEntity>>

    @Query(
        "SELECT * FROM edit_recipes WHERE media_id = :id ORDER BY saved_at DESC, id DESC LIMIT 1"
    )
    suspend fun latestRecipe(id: Long): EditRecipeEntity?

    @Query("SELECT * FROM edit_recipes WHERE id = :versionId")
    suspend fun recipe(versionId: Long): EditRecipeEntity?

    @Insert suspend fun insertRecipe(row: EditRecipeEntity): Long

    @Query("UPDATE edit_recipes SET active = 0 WHERE media_id = :id AND active = 1")
    suspend fun deactivateRecipes(id: Long)

    @Query("UPDATE edit_recipes SET active = 1 WHERE id = :versionId")
    suspend fun activateRecipe(versionId: Long)

    @Query(
        """
        SELECT
          (SELECT step_count FROM edit_recipes WHERE media_id = :id AND active = 1 LIMIT 1) AS active_steps,
          (SELECT saved_at FROM edit_recipes WHERE media_id = :id AND active = 1 LIMIT 1) AS active_at,
          (SELECT source_fingerprint FROM edit_recipes WHERE media_id = :id AND active = 1 LIMIT 1) AS active_fp,
          (SELECT step_count FROM edit_recipes WHERE media_id = :id ORDER BY saved_at DESC LIMIT 1) AS last_steps,
          (SELECT saved_at FROM edit_recipes WHERE media_id = :id ORDER BY saved_at DESC LIMIT 1) AS last_at,
          (SELECT revision FROM media WHERE id = :id) AS revision,
          (SELECT size_bytes FROM media WHERE id = :id) AS size_bytes,
          (SELECT date_modified FROM media WHERE id = :id) AS date_modified,
          (SELECT width_px FROM media WHERE id = :id) AS width_px,
          (SELECT height_px FROM media WHERE id = :id) AS height_px
        """
    )
    fun observeEditState(id: Long): Flow<EditStateRow>

    // ---- provenance ----

    @Query("SELECT * FROM ai_provenance WHERE media_id = :id")
    fun observeProvenance(id: Long): Flow<ProvenanceEntity?>

    @Query("SELECT * FROM ai_provenance WHERE media_id = :id")
    suspend fun provenance(id: Long): ProvenanceEntity?

    @Upsert suspend fun upsertProvenance(row: ProvenanceEntity)

    @Query(
        """
        SELECT p.media_id FROM ai_provenance p JOIN media m ON m.id = p.media_id
        WHERE p.state IN (:states) AND m.accessible = 1 AND m.hidden = 0
        UNION
        SELECT g.media_id FROM generated_renders g JOIN media m ON m.id = g.media_id
        WHERE g.media_id IS NOT NULL AND m.accessible = 1 AND m.hidden = 0
        """
    )
    fun observeGlyphIds(states: List<Int>): Flow<List<Long>>

    @Query("SELECT media_id FROM ai_provenance WHERE state IN (:states)")
    suspend fun mediaWithStates(states: List<Int>): List<Long>

    /** Images with no provenance row yet (or an older parser), for the bulk metadata pass. */
    @Query(
        """
        SELECT m.id FROM media m
        WHERE m.id > :afterId AND m.kind = 0 AND m.accessible = 1
          AND NOT EXISTS (SELECT 1 FROM ai_provenance p WHERE p.media_id = m.id
                          AND p.revision = m.revision AND p.parser_version = :parser)
        ORDER BY m.id LIMIT :limit
        """
    )
    suspend fun provenancePending(afterId: Long, parser: String, limit: Int): List<Long>

    @Query("SELECT * FROM generated_renders WHERE media_id = :id LIMIT 1")
    suspend fun generatedFor(id: Long): GeneratedRenderEntity?

    @Query("SELECT * FROM generated_renders WHERE media_id = :id LIMIT 1")
    fun observeGeneratedFor(id: Long): Flow<GeneratedRenderEntity?>

    @Query("SELECT media_id FROM generated_renders WHERE media_id IS NOT NULL")
    suspend fun generatedMediaIds(): List<Long>

    @Upsert suspend fun upsertGenerated(row: GeneratedRenderEntity)

    @Query("SELECT render_key FROM generated_renders WHERE reference_revision IN (:revisions)")
    suspend fun rendersWithReference(revisions: List<Long>): List<String>

    @Query("DELETE FROM generated_renders WHERE render_key IN (:keys)")
    suspend fun deleteGenerated(keys: List<String>)
}
