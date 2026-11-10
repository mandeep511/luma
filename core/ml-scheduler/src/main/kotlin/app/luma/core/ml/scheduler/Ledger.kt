package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkItem
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Content fingerprint (section 3.3), hex-encoded 128 bits. Stable across moves and re-IDs. */
@JvmInline public value class ContentFp(public val hex: String)

public enum class WorkState(public val code: Int) {
    Queued(0),
    Running(1),
    Done(2),
    Failed(3),
    Quarantined(4),
    Skipped(5);

    public companion object {
        public fun of(code: Int): WorkState = entries.first { it.code == code }
    }
}

/** One row of `ml_work_item` (section 1.6): the work ledger and the result index. */
public data class WorkItem(
    val fp: ContentFp,
    val node: String,
    val nodeKey: String,
    val state: WorkState,
    val attempts: Int,
    val crashes: Int,
    val leaseUntilMillis: Long,
    val payloadRef: Long?,
    val outDigest: String?,
    val skipReason: String?,
    val rank: Int,
)

/** A claimed item plus the asset to read for it (any asset sharing the fingerprint). */
public data class ClaimedItem(
    val fp: ContentFp,
    val node: String,
    val nodeKey: String,
    val asset: AssetRef,
    /** Every catalog asset with this fingerprint (vector rows are written per asset). */
    val assetIds: List<Long>,
    /** Negative ranks are viewport items (run at C1 while the app is visible). */
    val rank: Int,
)

public data class Seed(val fp: ContentFp, val node: String, val nodeKey: String, val rank: Int)

public data class Completion(
    val fp: ContentFp,
    val node: String,
    val nodeKey: String,
    val payloadRef: Long?,
    val outDigest: String?,
)

public data class CoverageCounts(val done: Int, val failed: Int, val total: Int)

/**
 * Durable progress (section 1.6). Idempotent by `node_key`; leases expire after a crashed runner;
 * crash attribution quarantines poison pills. Implementations: [InMemoryLedger] (tests,
 * single-process debug) and the Room ledger in :core:ml. All functions are main-safe.
 */
public interface WorkLedger {
    /** Inserts or updates assets. A revision/size change clears the fingerprint (re-analyse). */
    public suspend fun upsertAssets(items: List<BulkItem>)

    public suspend fun claimUnfingerprinted(
        limit: Int,
        leaseUntilMillis: Long,
        nowMillis: Long,
    ): List<BulkItem>

    public suspend fun setFingerprint(asset: AssetId, revision: Long, fp: ContentFp)

    /**
     * Inserts work rows. Same `node_key` already present: no-op (done stays done). Different key
     * (model upgrade, changed input digest): reset to queued.
     */
    public suspend fun seed(seeds: List<Seed>)

    /** Claims up to [limit] queued (or lease-expired running) items of [node], best rank first. */
    public suspend fun claim(
        node: String,
        limit: Int,
        leaseUntilMillis: Long,
        nowMillis: Long,
    ): List<ClaimedItem>

    public suspend fun complete(completions: List<Completion>)

    public suspend fun skip(fp: ContentFp, node: String, nodeKey: String, reason: String)

    /** Returns the resulting state (Queued for retry, Failed, or Quarantined). */
    public suspend fun fail(fp: ContentFp, node: String, crashAttributed: Boolean): WorkState

    /** Gives a claimed item back without counting an attempt (checkpoint, preemption). */
    public suspend fun release(fp: ContentFp, node: String)

    public suspend fun get(fp: ContentFp, node: String): WorkItem?

    public suspend fun fingerprintOf(asset: AssetId): ContentFp?

    public suspend fun assetsFor(fp: ContentFp): List<Long>

    public suspend fun pendingCount(node: String): Int

    public suspend fun unfingerprintedCount(): Int

    /** Distinct assets whose [node] row is done or skipped / failed or quarantined. */
    public suspend fun coverage(node: String): CoverageCounts

    /** Highest committed payload ref for [node] (vector WAL recovery truncates past it). */
    public suspend fun maxPayloadRef(node: String): Long

    /** Removes assets (deleted, revoked). Work rows stay while another asset shares the fp. */
    public suspend fun forget(assets: List<AssetId>)
}

/** Policy constants shared by every ledger implementation. */
public object LedgerPolicy {
    public const val MAX_ATTEMPTS: Int = 3
    public const val CRASHES_TO_QUARANTINE: Int = 2
    public const val LEASE_MILLIS: Long = 60_000L
}

/** In-memory ledger with the exact semantics of the Room one. */
public class InMemoryLedger : WorkLedger {
    private class AssetRow(var ref: AssetRef, var rank: Int, var fp: ContentFp?, var fpLease: Long)

    private val mutex = Mutex()
    private val assets = LinkedHashMap<Long, AssetRow>()
    private val items = HashMap<Pair<String, String>, WorkItem>()

    override suspend fun upsertAssets(items: List<BulkItem>): Unit = mutex.withLock {
        for (b in items) {
            val id = b.asset.id.value
            val row = assets[id]
            if (row == null) {
                assets[id] = AssetRow(b.asset, b.rank, null, 0)
            } else {
                if (row.ref.revision != b.asset.revision || row.ref.sizeBytes != b.asset.sizeBytes)
                    row.fp = null
                row.ref = b.asset
                row.rank = minOf(row.rank, b.rank)
            }
        }
    }

    override suspend fun claimUnfingerprinted(
        limit: Int,
        leaseUntilMillis: Long,
        nowMillis: Long,
    ): List<BulkItem> = mutex.withLock {
        assets.values
            .filter { it.fp == null && it.fpLease <= nowMillis }
            .sortedBy { it.rank }
            .take(limit)
            .onEach { it.fpLease = leaseUntilMillis }
            .map { BulkItem(it.ref, it.rank) }
    }

    override suspend fun setFingerprint(asset: AssetId, revision: Long, fp: ContentFp): Unit =
        mutex.withLock {
            val row = assets[asset.value] ?: return@withLock
            if (row.ref.revision == revision) {
                row.fp = fp
                row.fpLease = 0
            }
        }

    override suspend fun seed(seeds: List<Seed>): Unit = mutex.withLock {
        for (s in seeds) {
            val k = s.fp.hex to s.node
            val cur = items[k]
            if (cur != null && cur.nodeKey == s.nodeKey) {
                if (s.rank < cur.rank) items[k] = cur.copy(rank = s.rank)
                continue
            }
            items[k] =
                WorkItem(
                    s.fp,
                    s.node,
                    s.nodeKey,
                    WorkState.Queued,
                    0,
                    0,
                    0,
                    null,
                    null,
                    null,
                    s.rank,
                )
        }
    }

    override suspend fun claim(
        node: String,
        limit: Int,
        leaseUntilMillis: Long,
        nowMillis: Long,
    ): List<ClaimedItem> = mutex.withLock {
        val ready =
            items.values
                .filter {
                    it.node == node &&
                        (it.state == WorkState.Queued ||
                            (it.state == WorkState.Running && it.leaseUntilMillis <= nowMillis))
                }
                .sortedBy { it.rank }
        val out = ArrayList<ClaimedItem>(minOf(limit, ready.size))
        for (w in ready) {
            if (out.size >= limit) break
            val owners = assets.values.filter { it.fp == w.fp }
            if (owners.isEmpty()) continue
            items[w.fp.hex to node] =
                w.copy(state = WorkState.Running, leaseUntilMillis = leaseUntilMillis)
            out +=
                ClaimedItem(
                    w.fp,
                    node,
                    w.nodeKey,
                    owners.first().ref,
                    owners.map { it.ref.id.value },
                    w.rank,
                )
        }
        out
    }

    override suspend fun complete(completions: List<Completion>): Unit = mutex.withLock {
        for (c in completions) {
            val k = c.fp.hex to c.node
            val cur = items[k] ?: continue
            if (cur.nodeKey != c.nodeKey) continue // superseded by a newer key meanwhile
            items[k] =
                cur.copy(
                    state = WorkState.Done,
                    payloadRef = c.payloadRef,
                    outDigest = c.outDigest,
                    leaseUntilMillis = 0,
                )
        }
    }

    override suspend fun skip(fp: ContentFp, node: String, nodeKey: String, reason: String): Unit =
        mutex.withLock {
            val k = fp.hex to node
            val cur = items[k]
            items[k] =
                (cur
                        ?: WorkItem(
                            fp,
                            node,
                            nodeKey,
                            WorkState.Skipped,
                            0,
                            0,
                            0,
                            null,
                            null,
                            reason,
                            Int.MAX_VALUE,
                        ))
                    .copy(
                        nodeKey = nodeKey,
                        state = WorkState.Skipped,
                        skipReason = reason,
                        leaseUntilMillis = 0,
                    )
        }

    override suspend fun fail(fp: ContentFp, node: String, crashAttributed: Boolean): WorkState =
        mutex.withLock {
            val k = fp.hex to node
            val cur = items[k] ?: return@withLock WorkState.Failed
            val attempts = cur.attempts + 1
            val crashes = cur.crashes + if (crashAttributed) 1 else 0
            val next =
                when {
                    crashes >= LedgerPolicy.CRASHES_TO_QUARANTINE -> WorkState.Quarantined
                    attempts >= LedgerPolicy.MAX_ATTEMPTS -> WorkState.Failed
                    else -> WorkState.Queued
                }
            items[k] =
                cur.copy(state = next, attempts = attempts, crashes = crashes, leaseUntilMillis = 0)
            next
        }

    override suspend fun release(fp: ContentFp, node: String): Unit = mutex.withLock {
        val k = fp.hex to node
        val cur = items[k] ?: return@withLock
        if (cur.state == WorkState.Running)
            items[k] = cur.copy(state = WorkState.Queued, leaseUntilMillis = 0)
    }

    override suspend fun get(fp: ContentFp, node: String): WorkItem? = mutex.withLock {
        items[fp.hex to node]
    }

    override suspend fun fingerprintOf(asset: AssetId): ContentFp? = mutex.withLock {
        assets[asset.value]?.fp
    }

    override suspend fun assetsFor(fp: ContentFp): List<Long> = mutex.withLock {
        assets.values.filter { it.fp == fp }.map { it.ref.id.value }
    }

    override suspend fun pendingCount(node: String): Int = mutex.withLock {
        items.values.count {
            it.node == node && (it.state == WorkState.Queued || it.state == WorkState.Running)
        }
    }

    override suspend fun unfingerprintedCount(): Int = mutex.withLock {
        assets.values.count { it.fp == null }
    }

    override suspend fun coverage(node: String): CoverageCounts = mutex.withLock {
        var done = 0
        var failed = 0
        for (a in assets.values) {
            val fp = a.fp ?: continue
            when (items[fp.hex to node]?.state) {
                WorkState.Done,
                WorkState.Skipped -> done++
                WorkState.Failed,
                WorkState.Quarantined -> failed++
                else -> Unit
            }
        }
        CoverageCounts(done, failed, assets.size)
    }

    override suspend fun maxPayloadRef(node: String): Long = mutex.withLock {
        items.values
            .filter { it.node == node && it.state == WorkState.Done }
            .maxOfOrNull { it.payloadRef ?: -1L } ?: -1L
    }

    override suspend fun forget(assets: List<AssetId>): Unit = mutex.withLock {
        for (a in assets) {
            val row = this.assets.remove(a.value) ?: continue
            val fp = row.fp ?: continue
            if (this.assets.values.none { it.fp == fp }) items.keys.removeAll { it.first == fp.hex }
        }
    }
}
