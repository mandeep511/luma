package app.luma.core.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update
import app.luma.core.database.model.SourceEntity

@Dao
interface SourceDao {
    @Query("SELECT * FROM sources ORDER BY id") suspend fun all(): List<SourceEntity>

    @Query("SELECT * FROM sources WHERE kind = :kind AND locator = :locator")
    suspend fun find(kind: Int, locator: String): SourceEntity?

    @Insert suspend fun insert(source: SourceEntity): Long

    @Update suspend fun update(source: SourceEntity)

    @Query("DELETE FROM sources WHERE id = :id") suspend fun delete(id: Long)
}
