package app.luma.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import app.luma.core.database.model.MediaEntity
import kotlinx.coroutines.flow.Flow

/**
 * Keyset (seek) pagination, newest first. Each `after` query continues strictly below the
 * `(sortKey, id)` of the last row already shown. No OFFSET: cost does not grow with depth.
 */
@Dao
interface MediaDao {
    @Query("SELECT COUNT(*) FROM media") fun observeCount(): Flow<Int>

    @Query("SELECT * FROM media ORDER BY sort_taken DESC, id DESC LIMIT :limit")
    suspend fun firstByTaken(limit: Int): List<MediaEntity>

    @Query(
        """
        SELECT * FROM media
        WHERE sort_taken < :sortKey OR (sort_taken = :sortKey AND id < :id)
        ORDER BY sort_taken DESC, id DESC LIMIT :limit
        """
    )
    suspend fun afterByTaken(sortKey: Long, id: Long, limit: Int): List<MediaEntity>

    @Query("SELECT * FROM media ORDER BY date_added DESC, id DESC LIMIT :limit")
    suspend fun firstByAdded(limit: Int): List<MediaEntity>

    @Query(
        """
        SELECT * FROM media
        WHERE date_added < :sortKey OR (date_added = :sortKey AND id < :id)
        ORDER BY date_added DESC, id DESC LIMIT :limit
        """
    )
    suspend fun afterByAdded(sortKey: Long, id: Long, limit: Int): List<MediaEntity>

    @Query("SELECT * FROM media ORDER BY date_modified DESC, id DESC LIMIT :limit")
    suspend fun firstByModified(limit: Int): List<MediaEntity>

    @Query(
        """
        SELECT * FROM media
        WHERE date_modified < :sortKey OR (date_modified = :sortKey AND id < :id)
        ORDER BY date_modified DESC, id DESC LIMIT :limit
        """
    )
    suspend fun afterByModified(sortKey: Long, id: Long, limit: Int): List<MediaEntity>

    @Upsert suspend fun upsert(items: List<MediaEntity>)

    @Query("DELETE FROM media WHERE id IN (:ids)") suspend fun deleteByIds(ids: List<Long>)
}
