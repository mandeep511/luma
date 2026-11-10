package app.luma.core.ml.ledger

import android.content.Context
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers

/**
 * The `:ml` process's own database (never opened by the UI process, so there is no multi-process
 * Room). Holds the work ledger (ml-runtime.md section 1.6) and the assets it was asked to analyse.
 * Derived data only: excluded from backup with the rest of the app data.
 *
 * Version 1 is pre-release; from the first release every change bumps the version and ships a
 * migration (schemas committed under core/ml/schemas).
 */
@Database(
    entities = [MlAssetEntity::class, WorkItemEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class MlDatabase : RoomDatabase() {
    abstract fun ledgerDao(): LedgerDao

    companion object {
        const val NAME = "luma-ml.db"

        fun open(context: Context): MlDatabase =
            Room.databaseBuilder<MlDatabase>(context, NAME)
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
    }
}

/** One asset the ledger knows, with what the `:ml` process needs to read it itself. */
@Entity(tableName = "ml_asset", indices = [Index("fp"), Index("fp", "fp_lease_until", "rank")])
data class MlAssetEntity(
    @PrimaryKey @ColumnInfo(name = "asset_id") val assetId: Long,
    val uri: String,
    val revision: Long,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "modified_millis") val modifiedMillis: Long,
    val orientation: Int,
    val mime: String?,
    val thumb: String?,
    val screenshot: Boolean,
    val width: Int,
    val height: Int,
    /** recent -> favourites -> viewed -> rest; negative = viewport. */
    val rank: Int,
    /** Content fingerprint hex; null until fingerprinted (or after a revision change). */
    val fp: String?,
    @ColumnInfo(name = "fp_lease_until") val fpLeaseUntil: Long,
)

/** `ml_work_item`: one row per (content fingerprint, DAG node). */
@Entity(
    tableName = "ml_work_item",
    primaryKeys = ["asset_fp", "node"],
    indices = [Index("node", "state", "rank"), Index("node", "payload_ref")],
)
data class WorkItemEntity(
    @ColumnInfo(name = "asset_fp") val assetFp: String,
    val node: String,
    @ColumnInfo(name = "node_key") val nodeKey: String,
    /** WorkState code: queued 0 / running 1 / done 2 / failed 3 / quarantined 4 / skipped 5. */
    val state: Int,
    @ColumnInfo(name = "skip_reason") val skipReason: String?,
    val attempts: Int,
    val crashes: Int,
    @ColumnInfo(name = "lease_until") val leaseUntil: Long,
    @ColumnInfo(name = "payload_ref") val payloadRef: Long?,
    /** Output digest plus gate facts (`digest|k=v`), for early cutoff. */
    @ColumnInfo(name = "out_digest") val outDigest: String?,
    val rank: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

data class CommittedImageRow(
    @ColumnInfo(name = "asset_id") val assetId: Long,
    val revision: Long,
    @ColumnInfo(name = "payload_ref") val sequence: Long,
)

/** One skip reason and how many assets still carry it for a node. */
data class SkipReasonRow(val reason: String, val n: Int)

@Dao
interface LedgerDao {
    @Query("""
        SELECT a.asset_id, a.revision, w.payload_ref FROM ml_work_item w
        JOIN ml_asset a ON a.fp = w.asset_fp
        WHERE w.node = 'embed.image' AND w.state = 2 AND w.node_key = :nodeKey
          AND w.payload_ref IS NOT NULL
          AND (w.payload_ref > :afterSeq OR (w.payload_ref = :afterSeq AND a.asset_id > :afterAsset))
        ORDER BY w.payload_ref, a.asset_id LIMIT :limit
    """)
    suspend fun committedImagePage(nodeKey: String, afterSeq: Long, afterAsset: Long, limit: Int): List<CommittedImageRow>
    @Query("SELECT * FROM ml_asset WHERE asset_id IN (:ids)")
    suspend fun assets(ids: List<Long>): List<MlAssetEntity>

    @Query("SELECT * FROM ml_asset WHERE asset_id = :id")
    suspend fun asset(id: Long): MlAssetEntity?

    @Upsert suspend fun upsertAssets(rows: List<MlAssetEntity>)

    @Query(
        "SELECT * FROM ml_asset WHERE fp IS NULL AND fp_lease_until <= :now ORDER BY rank LIMIT :limit"
    )
    suspend fun unfingerprinted(now: Long, limit: Int): List<MlAssetEntity>

    @Query("UPDATE ml_asset SET fp_lease_until = :until WHERE asset_id IN (:ids)")
    suspend fun leaseFingerprints(ids: List<Long>, until: Long)

    @Query(
        "UPDATE ml_asset SET fp = :fp, fp_lease_until = 0 WHERE asset_id = :id AND revision = :revision"
    )
    suspend fun setFingerprint(id: Long, revision: Long, fp: String)

    @Query("SELECT fp FROM ml_asset WHERE asset_id = :id")
    suspend fun fingerprintOf(id: Long): String?

    @Query("SELECT asset_id FROM ml_asset WHERE fp = :fp")
    suspend fun assetsFor(fp: String): List<Long>

    @Query("SELECT * FROM ml_asset WHERE fp = :fp ORDER BY asset_id LIMIT 1")
    suspend fun firstAssetFor(fp: String): MlAssetEntity?

    @Query("SELECT COUNT(*) FROM ml_asset WHERE fp IS NULL") suspend fun unfingerprintedCount(): Int

    @Query("SELECT COUNT(*) FROM ml_asset") suspend fun assetCount(): Int

    @Query("DELETE FROM ml_asset WHERE asset_id = :id") suspend fun deleteAsset(id: Long)

    @Query("SELECT * FROM ml_work_item WHERE asset_fp = :fp AND node = :node")
    suspend fun item(fp: String, node: String): WorkItemEntity?

    @Upsert suspend fun upsertItems(rows: List<WorkItemEntity>)

    @Query(
        """
        SELECT w.* FROM ml_work_item w
        WHERE w.node = :node
          AND (w.state = 0 OR (w.state = 1 AND w.lease_until <= :now))
          AND EXISTS (SELECT 1 FROM ml_asset a WHERE a.fp = w.asset_fp)
        ORDER BY w.rank
        LIMIT :limit
        """
    )
    suspend fun ready(node: String, now: Long, limit: Int): List<WorkItemEntity>

    @Query(
        "UPDATE ml_work_item SET state = 1, lease_until = :until, updated_at = :now WHERE node = :node AND asset_fp IN (:fps)"
    )
    suspend fun markRunning(node: String, fps: List<String>, until: Long, now: Long)

    @Query(
        """
        UPDATE ml_work_item SET state = 2, payload_ref = :payloadRef, out_digest = :digest,
            lease_until = 0, updated_at = :now
        WHERE asset_fp = :fp AND node = :node AND node_key = :nodeKey
        """
    )
    suspend fun complete(
        fp: String,
        node: String,
        nodeKey: String,
        payloadRef: Long?,
        digest: String?,
        now: Long,
    )

    @Query(
        "UPDATE ml_work_item SET state = 0, lease_until = 0 WHERE asset_fp = :fp AND node = :node AND state = 1"
    )
    suspend fun release(fp: String, node: String)

    @Query("SELECT COUNT(*) FROM ml_work_item WHERE node = :node AND state IN (0, 1)")
    suspend fun pending(node: String): Int

    @Query(
        """
        UPDATE ml_work_item SET state = 0, skip_reason = NULL, lease_until = 0, updated_at = :now
        WHERE node = :node AND state = 5 AND skip_reason IN (:reasons)
        """
    )
    suspend fun requeueSkipped(node: String, reasons: List<String>, now: Long): Int

    @Query(
        """
        SELECT w.skip_reason AS reason, COUNT(*) AS n
        FROM ml_asset a JOIN ml_work_item w ON w.asset_fp = a.fp AND w.node = :node
        WHERE w.state = 5 AND w.skip_reason IS NOT NULL
        GROUP BY w.skip_reason
        """
    )
    suspend fun skipReasons(node: String): List<SkipReasonRow>

    @Query(
        """
        SELECT COUNT(*) FROM ml_asset a JOIN ml_work_item w ON w.asset_fp = a.fp AND w.node = :node
        WHERE w.state IN (:states)
        """
    )
    suspend fun countAssetsIn(node: String, states: List<Int>): Int

    @Query("SELECT MAX(payload_ref) FROM ml_work_item WHERE node = :node AND state = 2")
    suspend fun maxPayloadRef(node: String): Long?

    @Query("DELETE FROM ml_work_item WHERE asset_fp = :fp") suspend fun deleteItemsFor(fp: String)
}


