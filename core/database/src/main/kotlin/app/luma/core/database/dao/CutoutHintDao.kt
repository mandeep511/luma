package app.luma.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import app.luma.core.database.model.CutoutHintEntity

/** The hint's durable memory: one small row per viewed photo, never the alpha. */
@Dao
interface CutoutHintDao {
    @Query(
        "SELECT * FROM cutout_hint WHERE media_id = :mediaId AND revision = :revision AND model = :model"
    )
    suspend fun byKey(mediaId: Long, revision: Long, model: String): CutoutHintEntity?

    /**
     * The revision of the committed Documents label, if any. Existence of a row for the current
     * revision *is* the label ([app.luma.core.data.search.DocumentScoring] writes it); the hint
     * vetoes documents before inference.
     */
    @Query("SELECT revision FROM media_documents WHERE media_id = :mediaId")
    suspend fun documentRevision(mediaId: Long): Long?

    @Upsert suspend fun put(row: CutoutHintEntity)

    @Query(
        "UPDATE cutout_hint SET glowed_at = :at WHERE media_id = :mediaId " +
            "AND revision = :revision AND model = :model"
    )
    suspend fun markGlowed(mediaId: Long, revision: Long, model: String, at: Long)

    /** Grows once per glowed photo, ever; the session cap reads this with a midnight window. */
    @Query("SELECT COUNT(*) FROM cutout_hint WHERE glowed_at IS NOT NULL AND glowed_at >= :since")
    suspend fun glowsSince(since: Long): Int

    /** Calibration export: every recorded verdict, newest first. */
    @Query("SELECT * FROM cutout_hint ORDER BY created_at DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<CutoutHintEntity>

    @Query("DELETE FROM cutout_hint")
    suspend fun clear()
}
