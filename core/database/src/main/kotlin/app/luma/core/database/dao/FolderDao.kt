package app.luma.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import app.luma.core.database.model.FolderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY latest_sort_time DESC, id DESC")
    fun observeAll(): Flow<List<FolderEntity>>

    @Upsert suspend fun upsert(folders: List<FolderEntity>)
}
