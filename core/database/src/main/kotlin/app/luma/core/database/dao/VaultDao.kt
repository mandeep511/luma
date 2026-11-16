package app.luma.core.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update
import app.luma.core.database.model.VaultEntryEntity
import kotlinx.coroutines.flow.Flow

/** The private file contract (see [VaultEntryEntity]) and the vault's own counts. */
@Dao
interface VaultDao {
    @Insert suspend fun insert(entry: VaultEntryEntity)

    @Update suspend fun update(entry: VaultEntryEntity)

    @Query("SELECT * FROM vault_entries WHERE media_id = :mediaId")
    suspend fun entry(mediaId: Long): VaultEntryEntity?

    @Query("SELECT * FROM vault_entries ORDER BY locked_at DESC")
    suspend fun all(): List<VaultEntryEntity>

    @Query("SELECT * FROM vault_entries WHERE state = :state")
    suspend fun withState(state: Int): List<VaultEntryEntity>

    @Query("DELETE FROM vault_entries WHERE media_id = :mediaId")
    suspend fun delete(mediaId: Long)

    @Query("SELECT COUNT(*) FROM media WHERE accessible = 1 AND (hidden & 4) = 4")
    fun observeLockedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM media WHERE accessible = 1 AND (hidden & 4) = 4")
    suspend fun lockedCount(): Int

    /** Ids first, for the small "recently locked" strip and tests. */
    @Query(
        "SELECT id FROM media WHERE accessible = 1 AND (hidden & 4) = 4 ORDER BY day_taken DESC, sort_taken DESC, id DESC LIMIT :limit"
    )
    suspend fun lockedIds(limit: Int): List<Long>
}
