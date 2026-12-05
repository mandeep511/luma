package app.luma.core.ml.ledger

import android.content.Context
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers

/**
 * The `:ml` process's own database (never opened by the UI process, so there is no multi-process
 * Room). Holds the work ledger (ml-runtime.md section 1.6), the assets it was asked to analyse and
 * the durable per-node results that cannot live in the vector WAL (OCR text). Derived data only:
 * excluded from backup with the rest of the app data.
 *
 * Version 1 is pre-release; from the first release every change bumps the version and ships a
 * migration (schemas committed under core/ml/schemas).
 */
@Database(
    entities = [MlAssetEntity::class, WorkItemEntity::class, OcrResultEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class MlDatabase : RoomDatabase() {
    abstract fun ledgerDao(): LedgerDao

    abstract fun ocrResultDao(): OcrResultDao

    companion object {
        const val NAME = "luma-ml.db"

        fun open(context: Context): MlDatabase =
            Room.databaseBuilder<MlDatabase>(context, NAME)
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(*MlMigrations.ALL)
                .build()
    }
}

/** Schema changes for the `:ml` database; every step is additive and derived data only. */
object MlMigrations {
    /**
     * v1 -> v2: `ml_ocr_result` adds durable OCR output (combined text plus per-line boxes and
     * confidences) keyed by `(asset_id, revision, node, version)`. The table starts empty and is
     * filled by the `ocr.latin` executor; a stale row is never exposed unless it still joins a
     * committed ledger row.
     */
    val MIGRATION_1_2: Migration =
        object : Migration(1, 2) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ml_ocr_result` (" +
                        "`seq` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`asset_id` INTEGER NOT NULL, " +
                        "`revision` INTEGER NOT NULL, " +
                        "`asset_fp` TEXT NOT NULL, " +
                        "`node` TEXT NOT NULL, " +
                        "`node_key` TEXT NOT NULL, " +
                        "`version` TEXT NOT NULL, " +
                        "`text` TEXT NOT NULL, " +
                        "`lines` BLOB NOT NULL, " +
                        "`line_count` INTEGER NOT NULL, " +
                        "`created_at` INTEGER NOT NULL)"
                )
                connection.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_ml_ocr_result_asset_id_revision_node_version` ON `ml_ocr_result` " +
                        "(`asset_id`, `revision`, `node`, `version`)"
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_ml_ocr_result_asset_fp_node_key` " +
                        "ON `ml_ocr_result` (`asset_fp`, `node_key`)"
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_ml_ocr_result_node_seq` " +
                        "ON `ml_ocr_result` (`node`, `seq`)"
                )
            }
        }

    /**
     * v2 -> v3: `ml_asset` remembers the catalog's document/scan hint so an OCR admission survives
     * ledger rehydration. Derived data; existing rows default to false and are re-planned normally.
     */
    val MIGRATION_2_3: Migration =
        object : Migration(2, 3) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `ml_asset` ADD COLUMN `likely_text` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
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
    @ColumnInfo(name = "likely_text", defaultValue = "0") val likelyText: Boolean = false,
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

/**
 * One `Queued` `embed.image` row with a representative asset (its lowest asset id). The recovery
 * uses it to decide whether every asset sharing the fingerprint already has a vector.
 */
data class QueuedImageRow(
    @ColumnInfo(name = "asset_fp") val assetFp: String,
    @ColumnInfo(name = "asset_id") val assetId: Long,
)

/** Committed `detect.obj` row: the object blob is content-addressed by [assetFp]. */
data class CommittedObjectRow(
    @ColumnInfo(name = "asset_id") val assetId: Long,
    val revision: Long,
    @ColumnInfo(name = "asset_fp") val assetFp: String,
    @ColumnInfo(name = "updated_at") val sequence: Long,
)

/** Committed `face.embed` row; face payloads are content-addressed by [assetFp]. */
data class CommittedFaceRow(
    @ColumnInfo(name = "asset_id") val assetId: Long,
    val revision: Long,
    @ColumnInfo(name = "asset_fp") val assetFp: String,
    @ColumnInfo(name = "updated_at") val sequence: Long,
)

/**
 * `ml_ocr_result`: durable OCR output for one `(asset_id, revision, node, version)`.
 *
 * Written by `ocr.latin` inside the executor's run, before the runtime commits the ledger row, so a
 * crash leaves rows that join nothing and are never exposed. Re-analysing the same asset/revision
 * with the same producer version replaces the row (a new [seq]); a newer version inserts a
 * different row and the join on `node_key` keeps the old one hidden.
 */
@Entity(
    tableName = "ml_ocr_result",
    indices =
        [
            Index(value = ["asset_id", "revision", "node", "version"], unique = true),
            Index(value = ["asset_fp", "node_key"]),
            Index(value = ["node", "seq"]),
        ],
)
class OcrResultEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    @ColumnInfo(name = "asset_id") val assetId: Long,
    val revision: Long,
    @ColumnInfo(name = "asset_fp") val assetFp: String,
    val node: String,
    @ColumnInfo(name = "node_key") val nodeKey: String,
    val version: String,
    /** One searchable string: every decoded line, joined by newlines without trimming. */
    val text: String,
    /** Serialized lines (text, normalized quad, confidence): see `OcrResultLines`. */
    val lines: ByteArray,
    @ColumnInfo(name = "line_count") val lineCount: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** One exposed OCR row: already joined against a committed ledger row by [OcrResultDao]. */
data class CommittedOcrRow(
    val seq: Long,
    @ColumnInfo(name = "asset_id") val assetId: Long,
    val revision: Long,
    val version: String,
    val text: String,
    val lines: ByteArray,
    @ColumnInfo(name = "line_count") val lineCount: Int,
)

data class AssetRevisionRow(
    @ColumnInfo(name = "asset_id") val assetId: Long,
    val revision: Long,
)

/**
 * One committed dependent row plus its upstream digest. Used to re-derive the node key after a
 * producer version bump: the stored key is the old producer's, so the row is stale work even though
 * it is marked Done.
 */
data class StaleKeyRow(
    @ColumnInfo(name = "asset_fp") val assetFp: String,
    @ColumnInfo(name = "node_key") val nodeKey: String,
    @ColumnInfo(name = "input_digest") val inputDigest: String?,
    val rank: Int,
)

/**
 * One committed root row: roots have no input digest, so their key depends only on the producer.
 * [assetId] is one asset that shares the fingerprint, so a result-aware caller can ask the store
 * that owns the output whether the result is still present.
 */
data class RootKeyRow(
    @ColumnInfo(name = "asset_fp") val assetFp: String,
    @ColumnInfo(name = "node_key") val nodeKey: String,
    @ColumnInfo(name = "asset_id") val assetId: Long?,
)

/** One completed upstream row with no dependent row yet; used to backfill a newly armed node. */
data class DependentSourceRow(
    @ColumnInfo(name = "asset_fp") val assetFp: String,
    @ColumnInfo(name = "out_digest") val outDigest: String?,
    val rank: Int,
)

/** One skip reason and how many assets still carry it for a node. */
data class SkipReasonRow(val reason: String, val n: Int)

@Dao
interface LedgerDao {
    @Query(
        """
        SELECT a.asset_id, a.revision, w.payload_ref FROM ml_work_item w
        JOIN ml_asset a ON a.fp = w.asset_fp
        WHERE w.node = 'embed.image' AND w.state = 2 AND w.node_key = :nodeKey
          AND w.payload_ref IS NOT NULL
          AND (w.payload_ref > :afterSeq OR (w.payload_ref = :afterSeq AND a.asset_id > :afterAsset))
        ORDER BY w.payload_ref, a.asset_id LIMIT :limit
    """
    )
    suspend fun committedImagePage(
        nodeKey: String,
        afterSeq: Long,
        afterAsset: Long,
        limit: Int,
    ): List<CommittedImageRow>

    /**
     * One page of `Queued` `embed.image` rows for [nodeKey], one row per fingerprint (the lowest
     * asset id is the representative), ordered by fingerprint. The key filter is what makes the
     * certified row deliverable: the catalog replay only reads rows for the current DAG key.
     */
    @Query(
        """
        SELECT w.asset_fp AS asset_fp, a.asset_id AS asset_id
        FROM ml_work_item w
        JOIN ml_asset a ON a.fp = w.asset_fp
        WHERE w.node = 'embed.image' AND w.state = 0 AND w.node_key = :nodeKey
          AND w.asset_fp > :afterFp
          AND a.asset_id = (
            SELECT MIN(a2.asset_id) FROM ml_asset a2 WHERE a2.fp = w.asset_fp
          )
        ORDER BY w.asset_fp
        LIMIT :limit
        """
    )
    suspend fun queuedImageRows(nodeKey: String, afterFp: String, limit: Int): List<QueuedImageRow>

    /**
     * `Running` rows of one node whose lease has not expired: the only claims a quiesce guard may
     * count as in flight. A `Running` row with an expired lease is reclaimable work by the same
     * rule as [ready] — a dead process's claim, not a live writer.
     */
    @Query(
        "SELECT COUNT(*) FROM ml_work_item WHERE node = :node AND state = 1 AND lease_until > :now"
    )
    suspend fun runningWithLiveLease(node: String, now: Long): Int

    /** `Queued` rows for one node at the current DAG key. */
    @Query("SELECT COUNT(*) FROM ml_work_item WHERE node = :node AND state = 0 AND node_key = :key")
    suspend fun queuedRowsAt(node: String, key: String): Int

    /**
     * Debug recovery only: turns a `Queued` `embed.image` row into the committed result its durable
     * vector already represents. The `state = 0` and key guards make a concurrent claim/failure or
     * a stale-key row a no-op.
     *
     * @return 1 when this call certified the row, 0 when it was no longer queued at this key.
     */
    @Query(
        """
        UPDATE ml_work_item
        SET state = 2, payload_ref = :payloadRef, out_digest = :outDigest,
            skip_reason = NULL, attempts = 0, crashes = 0, lease_until = 0, updated_at = :now
        WHERE asset_fp = :fp AND node = 'embed.image' AND state = 0 AND node_key = :nodeKey
        """
    )
    suspend fun certifyQueuedImage(
        nodeKey: String,
        fp: String,
        payloadRef: Long,
        outDigest: String,
        now: Long,
    ): Int

    /** Completed object rows in completion order, including new revisions of earlier asset IDs. */
    @Query(
        """
        SELECT a.asset_id, a.revision, w.asset_fp, w.updated_at
        FROM ml_work_item w
        JOIN ml_asset a ON a.fp = w.asset_fp
        WHERE w.node = 'detect.obj' AND w.state = 2 AND w.node_key = :nodeKey
          AND (w.updated_at > :afterSeq OR (w.updated_at = :afterSeq AND a.asset_id > :afterAsset))
        ORDER BY w.updated_at, a.asset_id
        LIMIT :limit
        """
    )
    suspend fun committedObjectPage(
        nodeKey: String,
        afterSeq: Long,
        afterAsset: Long,
        limit: Int,
    ): List<CommittedObjectRow>

    /** The committed object node key, independent of DAG reconstruction. */
    @Query(
        "SELECT node_key FROM ml_work_item WHERE node = 'detect.obj' AND state = 2 ORDER BY updated_at DESC LIMIT 1"
    )
    suspend fun committedObjectNodeKey(): String?

    /** Committed `face.embed` rows in completion order. */
    @Query(
        """
        SELECT a.asset_id, a.revision, w.asset_fp, w.updated_at
        FROM ml_work_item w
        JOIN ml_asset a ON a.fp = w.asset_fp
        WHERE w.node = 'face.embed' AND w.state = 2
          AND (w.updated_at > :afterSeq OR (w.updated_at = :afterSeq AND a.asset_id > :afterAsset))
        ORDER BY w.updated_at, a.asset_id
        LIMIT :limit
        """
    )
    suspend fun committedFacePage(
        afterSeq: Long,
        afterAsset: Long,
        limit: Int,
    ): List<CommittedFaceRow>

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

    @Query(
        """UPDATE ml_work_item SET state = :skipped, skip_reason = :reason,
        lease_until = 0, updated_at = :now WHERE node IN (:nodes) AND state IN (:states)
        AND asset_fp IN (SELECT fp FROM ml_asset WHERE LOWER(mime) LIKE 'video/%' AND fp IS NOT NULL)"""
    )
    suspend fun skipUnsupportedMedia(
        nodes: List<String>,
        states: List<Int>,
        skipped: Int,
        reason: String,
        now: Long,
    ): Int

    @Query("SELECT asset_id FROM ml_asset WHERE asset_id > :after ORDER BY asset_id LIMIT :limit")
    suspend fun assetIdsAfter(after: Long, limit: Int): List<Long>

    @Query("SELECT fp FROM ml_asset WHERE asset_id = :id")
    suspend fun fingerprintOf(id: Long): String?

    /** Deterministic page of fingerprinted assets for root re-seeding (space migrations). */
    @Query(
        "SELECT * FROM ml_asset WHERE fp IS NOT NULL AND asset_id > :after " +
            "ORDER BY asset_id LIMIT :limit"
    )
    suspend fun fingerprintedAfter(after: Long, limit: Int): List<MlAssetEntity>

    @Query("SELECT asset_id FROM ml_asset WHERE fp = :fp")
    suspend fun assetsFor(fp: String): List<Long>

    @Query("SELECT DISTINCT fp FROM ml_asset WHERE fp IN (:fps)")
    suspend fun ownedFingerprints(fps: List<String>): List<String>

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

    /**
     * Process-start recovery: every `Running` row back to `Queued`. This database has exactly one
     * writer process, so at host start no claim can be live; a row still `Running` belongs to the
     * process that died mid-batch. Attempts are not burned — the same outcome as an expired-lease
     * reclaim.
     */
    @Query("UPDATE ml_work_item SET state = 0, lease_until = 0, updated_at = :now WHERE state = 1")
    suspend fun releaseOrphanedRunning(now: Long): Int

    /**
     * Expired `Running` claims of one node return to `Queued`: the same transition the claim
     * query's [ready] rule performs on re-claim, offered to the recovery path so one run can settle
     * rows a dead process left behind. Live leases are untouched.
     */
    @Query(
        """
        UPDATE ml_work_item SET state = 0, lease_until = 0, updated_at = :now
        WHERE node = :node AND state = 1 AND lease_until <= :now
        """
    )
    suspend fun reclaimExpiredLeases(node: String, now: Long): Int

    @Query(
        "SELECT COUNT(*) FROM ml_work_item w WHERE node = :node AND state IN (0, 1) " +
            "AND EXISTS (SELECT 1 FROM ml_asset a WHERE a.fp = w.asset_fp)"
    )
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

    /**
     * Purge recovery: `Done` rows of one node return to `Queued` under their current key, clearing
     * the evidence they claimed. Same shape as [requeueStale] without the key change.
     */
    @Query(
        """
        UPDATE ml_work_item SET state = 0, skip_reason = NULL, attempts = 0, crashes = 0,
            lease_until = 0, payload_ref = NULL, out_digest = NULL, updated_at = :now
        WHERE node = :node AND state = 2
        """
    )
    suspend fun requeueDone(node: String, now: Long): Int

    /** Purge recovery: every row of one node (a dependent whose key will be re-derived). */
    @Query("DELETE FROM ml_work_item WHERE node = :node")
    suspend fun deleteNodeRows(node: String): Int

    @Query("SELECT MAX(updated_at) FROM ml_work_item WHERE node = :node AND state = 2")
    suspend fun lastCommittedTime(node: String): Long?

    @Query("SELECT MAX(payload_ref) FROM ml_work_item WHERE node = :node AND state = 2")
    suspend fun maxPayloadRef(node: String): Long?

    @Query("DELETE FROM ml_work_item WHERE asset_fp = :fp") suspend fun deleteItemsFor(fp: String)

    /** Remove old-version orphan rows once at process start before counting pending work. */
    @Query(
        "DELETE FROM ml_work_item WHERE NOT EXISTS " +
            "(SELECT 1 FROM ml_asset a WHERE a.fp = ml_work_item.asset_fp)"
    )
    suspend fun deleteUnownedItems(): Int

    /**
     * Upstream rows that are done while the dependent node has no row at all: the exact work a node
     * enabled after the fact (a pack verified while `:ml` is alive) must still receive. Bounded by
     * [limit]; the caller pages until empty.
     */
    @Query(
        """
        SELECT w.asset_fp AS asset_fp, w.out_digest AS out_digest, w.`rank` AS `rank`
        FROM ml_work_item w
        WHERE w.node = :inputNode AND w.state = 2
          AND EXISTS (SELECT 1 FROM ml_asset a WHERE a.fp = w.asset_fp)
          AND NOT EXISTS (
            SELECT 1 FROM ml_work_item x WHERE x.asset_fp = w.asset_fp AND x.node = :node
          )
        ORDER BY w.`rank`
        LIMIT :limit
        """
    )
    suspend fun missingDependents(
        inputNode: String,
        node: String,
        limit: Int,
    ): List<DependentSourceRow>

    /**
     * Committed dependent rows with the digest of their completed input, paged by fingerprint. A
     * producer bump changes the dependent's key while its input row stays Done, so
     * [missingDependents] can never see this work.
     */
    @Query(
        """
        SELECT w.asset_fp AS asset_fp, w.node_key AS node_key,
               i.out_digest AS input_digest, w.`rank` AS `rank`
        FROM ml_work_item w
        JOIN ml_work_item i ON i.asset_fp = w.asset_fp AND i.node = :inputNode
        WHERE w.node = :node AND w.state = 2 AND i.state = 2
          AND EXISTS (SELECT 1 FROM ml_asset a WHERE a.fp = w.asset_fp)
          AND w.asset_fp > :afterFp
        ORDER BY w.asset_fp
        LIMIT :limit
        """
    )
    suspend fun committedWithInput(
        inputNode: String,
        node: String,
        afterFp: String,
        limit: Int,
    ): List<StaleKeyRow>

    /** Committed root rows, paged by fingerprint (a producer bump invalidates these directly). */
    @Query(
        """
        SELECT w.asset_fp AS asset_fp, w.node_key AS node_key, MIN(a.asset_id) AS asset_id
        FROM ml_work_item w LEFT JOIN ml_asset a ON a.fp = w.asset_fp
        WHERE w.node = :node AND w.state = 2 AND w.asset_fp > :afterFp
        GROUP BY w.asset_fp, w.node_key
        ORDER BY w.asset_fp
        LIMIT :limit
        """
    )
    suspend fun committedRoots(node: String, afterFp: String, limit: Int): List<RootKeyRow>

    /**
     * Moves a committed result to the key it is being re-seeded under. State, evidence and attempts
     * are untouched: the result is the same, only the work identity moved. Never touches a queued,
     * running or failed row.
     */
    @Query(
        "UPDATE ml_work_item SET node_key = :nodeKey, updated_at = :now " +
            "WHERE asset_fp = :fp AND node = :node AND state = 2"
    )
    suspend fun adoptKey(fp: String, node: String, nodeKey: String, now: Long)

    /**
     * Re-queues one row under its re-derived key and clears the previous run's evidence. Attempts
     * reset too: a stale row was not failing, it was answering an older question.
     */
    @Query(
        """
        UPDATE ml_work_item SET node_key = :nodeKey, state = 0, skip_reason = NULL,
            attempts = 0, crashes = 0, lease_until = 0, payload_ref = NULL, out_digest = NULL,
            updated_at = :now
        WHERE asset_fp = :fp AND node = :node
        """
    )
    suspend fun requeueStale(fp: String, node: String, nodeKey: String, now: Long)

    /**
     * Debug qualification only: moves the given assets' pending rows to the front of their node
     * queues. Rank is derived data (`ml_asset.rank` is recomputed by the next library plan), never
     * a product decision; this exists so a device run can verify a bounded subset without waiting
     * for a whole-library pass.
     */
    @Query(
        """
        UPDATE ml_work_item SET `rank` = :rank
        WHERE asset_fp IN (SELECT fp FROM ml_asset WHERE asset_id IN (:assetIds)
                           AND fp IS NOT NULL)
        """
    )
    suspend fun prioritize(assetIds: List<Long>, rank: Int)

    /** Privacy: deleted/revoked assets lose their OCR rows in the same transaction. */
    @Query("DELETE FROM ml_ocr_result WHERE asset_id IN (:ids)")
    suspend fun deleteOcrForAssets(ids: List<Long>)
}

/**
 * Durable OCR results. Writers insert before the runtime commits the ledger row; readers only ever
 * see rows that still join a committed (`state = 2`) ledger row for the same node key, so a crash,
 * a superseded analysis or a deleted pack cannot surface a half-written result.
 */
@Dao
interface OcrResultDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(rows: List<OcrResultEntity>)

    @Query(
        """
        INSERT OR IGNORE INTO ml_ocr_result
            (asset_id, revision, asset_fp, node, node_key, version, text, lines, line_count, created_at)
        SELECT :asset, :revision, r.asset_fp, r.node, r.node_key, r.version,
               r.text, r.lines, r.line_count, :now
        FROM ml_ocr_result r JOIN ml_work_item w ON w.asset_fp = r.asset_fp
             AND w.node = r.node AND w.node_key = r.node_key AND w.state = 2
        WHERE r.asset_fp = :fp AND r.asset_id != :asset
          AND r.seq = (SELECT MAX(x.seq) FROM ml_ocr_result x WHERE x.asset_fp = r.asset_fp
                       AND x.node = r.node AND x.node_key = r.node_key AND x.version = r.version)
    """
    )
    suspend fun copyCommittedForOwner(fp: String, asset: Long, revision: Long, now: Long)

    @Query("SELECT asset_id, revision FROM ml_asset WHERE asset_id IN (:ids)")
    suspend fun assetRevisions(ids: List<Long>): List<AssetRevisionRow>

    /**
     * Cursor page: `(seq, asset_id)` ascending, bounded by [limit]. The revision join drops a row
     * whose asset changed since the analysis; the ledger join drops rows whose node key is no
     * longer committed (model upgrade, superseded work).
     */
    @Query(
        """
        SELECT r.seq AS seq, r.asset_id AS asset_id, r.revision AS revision, r.version AS version,
               r.text AS text, r.lines AS lines, r.line_count AS line_count
        FROM ml_ocr_result r
        JOIN ml_asset a ON a.asset_id = r.asset_id AND a.revision = r.revision
        JOIN ml_work_item w ON w.asset_fp = a.fp AND w.node = r.node
                            AND w.node_key = r.node_key AND w.state = 2
        WHERE r.node = :node
          AND (r.seq > :afterSeq OR (r.seq = :afterSeq AND r.asset_id > :afterAsset))
        ORDER BY r.seq, r.asset_id
        LIMIT :limit
        """
    )
    suspend fun committedPage(
        node: String,
        afterSeq: Long,
        afterAsset: Long,
        limit: Int,
    ): List<CommittedOcrRow>

    @Query("DELETE FROM ml_ocr_result WHERE asset_id IN (:ids)")
    suspend fun deleteForAssets(ids: List<Long>)

    @Query("DELETE FROM ml_ocr_result WHERE asset_fp = :fp")
    suspend fun deleteForFingerprint(fp: String)
}
