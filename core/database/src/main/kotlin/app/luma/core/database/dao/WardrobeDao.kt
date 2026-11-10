package app.luma.core.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Update
import androidx.room3.Upsert
import app.luma.core.database.model.CutoutEntity
import app.luma.core.database.model.GarmentObservationEntity
import app.luma.core.database.model.OutfitEntity
import app.luma.core.database.model.OutfitPieceEntity
import app.luma.core.database.model.OutfitPreviewEntity
import app.luma.core.database.model.ReferencePhotoEntity
import app.luma.core.database.model.WardrobeItemEntity
import app.luma.core.database.model.WardrobeScanEntity
import app.luma.core.database.model.WardrobeViewEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WardrobeDao {
    // ---- items ----

    @Query("SELECT * FROM wardrobe_items ORDER BY updated_at DESC, id DESC")
    fun observeItems(): Flow<List<WardrobeItemEntity>>

    @Query("SELECT * FROM wardrobe_items WHERE id = :id")
    fun observeItem(id: Long): Flow<WardrobeItemEntity?>

    @Query("SELECT * FROM wardrobe_items WHERE id = :id")
    suspend fun item(id: Long): WardrobeItemEntity?

    @Query("SELECT * FROM wardrobe_items WHERE vector IS NOT NULL")
    suspend fun itemsWithVectors(): List<WardrobeItemEntity>

    @Insert suspend fun insertItem(row: WardrobeItemEntity): Long

    @Update suspend fun updateItem(row: WardrobeItemEntity)

    @Upsert suspend fun upsertItem(row: WardrobeItemEntity)

    @Query("DELETE FROM wardrobe_items WHERE id = :id") suspend fun deleteItem(id: Long)

    @Query(
        """
        UPDATE wardrobe_items SET seen_in = (SELECT COUNT(DISTINCT o.media_id)
            FROM garment_observations o WHERE o.item_id = wardrobe_items.id AND o.status = 1),
          updated_at = :now
        WHERE id IN (:ids)
        """
    )
    suspend fun refreshSeenIn(ids: List<Long>, now: Long)

    // ---- views and cutouts ----

    @Query("SELECT * FROM wardrobe_views ORDER BY item_id, kind, id")
    fun observeAllViews(): Flow<List<WardrobeViewEntity>>

    @Query("SELECT * FROM wardrobe_views WHERE item_id = :itemId ORDER BY kind, id")
    suspend fun views(itemId: Long): List<WardrobeViewEntity>

    @Insert suspend fun insertView(row: WardrobeViewEntity): Long

    @Insert suspend fun insertViews(rows: List<WardrobeViewEntity>)

    @Query("DELETE FROM wardrobe_views WHERE item_id = :itemId")
    suspend fun deleteViews(itemId: Long)

    @Query("UPDATE wardrobe_views SET item_id = :into WHERE item_id = :from")
    suspend fun moveViews(from: Long, into: Long)

    @Query("SELECT * FROM cutouts") fun observeCutouts(): Flow<List<CutoutEntity>>

    @Query("SELECT * FROM cutouts WHERE `key` IN (:keys)")
    suspend fun cutouts(keys: List<String>): List<CutoutEntity>

    @Query("SELECT * FROM cutouts WHERE `key` = :key")
    suspend fun cutout(key: String): CutoutEntity?

    @Upsert suspend fun upsertCutout(row: CutoutEntity)

    // ---- observations ----

    @Query(
        """
        SELECT o.* FROM garment_observations o JOIN media m ON m.id = o.media_id
        WHERE o.status = 0 AND m.accessible = 1 AND m.hidden = 0
        ORDER BY o.score DESC, o.id ASC LIMIT :limit
        """
    )
    fun observeCandidates(limit: Int): Flow<List<GarmentObservationEntity>>

    @Query(
        """
        SELECT o.* FROM garment_observations o JOIN media m ON m.id = o.media_id
        WHERE o.item_id = :itemId AND o.status = 1 AND m.accessible = 1 AND m.hidden = 0
        ORDER BY m.sort_taken DESC, o.id DESC
        """
    )
    fun observeObservations(itemId: Long): Flow<List<GarmentObservationEntity>>

    @Query("SELECT * FROM garment_observations WHERE id = :id")
    suspend fun observation(id: Long): GarmentObservationEntity?

    @Query("SELECT * FROM garment_observations WHERE item_id = :itemId")
    suspend fun observationsOf(itemId: Long): List<GarmentObservationEntity>

    @Insert suspend fun insertObservations(rows: List<GarmentObservationEntity>): List<Long>

    @Update suspend fun updateObservation(row: GarmentObservationEntity)

    @Upsert suspend fun upsertObservations(rows: List<GarmentObservationEntity>)

    @Query("UPDATE garment_observations SET item_id = :into WHERE item_id = :from")
    suspend fun moveObservations(from: Long, into: Long)

    @Query(
        "UPDATE garment_observations SET suggested_item_id = NULL WHERE suggested_item_id = :itemId"
    )
    suspend fun clearSuggestions(itemId: Long)

    // ---- scans ----

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun markScanned(rows: List<WardrobeScanEntity>)

    @Query("SELECT media_id FROM wardrobe_scans WHERE media_id IN (:ids)")
    suspend fun scanned(ids: List<Long>): List<Long>

    // ---- outfits ----

    @Query("SELECT * FROM outfits ORDER BY updated_at DESC, id DESC")
    fun observeOutfits(): Flow<List<OutfitEntity>>

    @Query("SELECT * FROM outfits WHERE id = :id") fun observeOutfit(id: Long): Flow<OutfitEntity?>

    @Query("SELECT * FROM outfits WHERE id = :id") suspend fun outfit(id: Long): OutfitEntity?

    @Insert suspend fun insertOutfit(row: OutfitEntity): Long

    @Upsert suspend fun upsertOutfit(row: OutfitEntity)

    @Query("DELETE FROM outfits WHERE id = :id") suspend fun deleteOutfit(id: Long)

    @Query("SELECT * FROM outfit_pieces ORDER BY outfit_id, z")
    fun observeAllPieces(): Flow<List<OutfitPieceEntity>>

    @Query("SELECT * FROM outfit_pieces WHERE outfit_id = :id ORDER BY z")
    fun observePieces(id: Long): Flow<List<OutfitPieceEntity>>

    @Query("SELECT * FROM outfit_pieces WHERE outfit_id = :id ORDER BY z")
    suspend fun pieces(id: Long): List<OutfitPieceEntity>

    @Insert suspend fun insertPieces(rows: List<OutfitPieceEntity>)

    @Query("DELETE FROM outfit_pieces WHERE outfit_id = :id") suspend fun deletePieces(id: Long)

    @Query("SELECT * FROM outfit_pieces WHERE item_id = :itemId")
    suspend fun piecesWithItem(itemId: Long): List<OutfitPieceEntity>

    @Query("DELETE FROM outfit_pieces WHERE item_id = :itemId")
    suspend fun deletePiecesWithItem(itemId: Long)

    @Query("SELECT * FROM outfit_previews ORDER BY created_at DESC")
    fun observeAllPreviews(): Flow<List<OutfitPreviewEntity>>

    @Query("SELECT * FROM outfit_previews WHERE outfit_id = :id ORDER BY created_at DESC")
    fun observePreviews(id: Long): Flow<List<OutfitPreviewEntity>>

    @Query("SELECT * FROM outfit_previews WHERE outfit_id = :id")
    suspend fun previews(id: Long): List<OutfitPreviewEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPreviews(rows: List<OutfitPreviewEntity>)

    @Query("DELETE FROM outfit_previews WHERE outfit_id = :id") suspend fun deletePreviews(id: Long)

    @Query("DELETE FROM outfit_previews WHERE render_key IN (:keys)")
    suspend fun deletePreviewsByKey(keys: List<String>)

    // ---- reference photos ----

    @Query("SELECT * FROM reference_photos WHERE removed_at IS NULL ORDER BY slot")
    fun observeReferences(): Flow<List<ReferencePhotoEntity>>

    @Query("SELECT * FROM reference_photos WHERE id = :id")
    suspend fun reference(id: Long): ReferencePhotoEntity?

    @Query("SELECT * FROM reference_photos WHERE slot = :slot AND removed_at IS NULL")
    suspend fun referencesInSlot(slot: Int): List<ReferencePhotoEntity>

    @Query("SELECT * FROM reference_photos WHERE removed_at IS NOT NULL AND removed_at <= :before")
    suspend fun removedBefore(before: Long): List<ReferencePhotoEntity>

    @Insert suspend fun insertReference(row: ReferencePhotoEntity): Long

    @Update suspend fun updateReference(row: ReferencePhotoEntity)

    @Query("DELETE FROM reference_photos WHERE id = :id") suspend fun deleteReference(id: Long)
}
