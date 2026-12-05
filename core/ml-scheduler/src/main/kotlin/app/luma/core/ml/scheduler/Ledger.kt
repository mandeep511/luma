package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkItem
import app.luma.core.model.IndexSpace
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

/**
 * Outcome counts for one node. [done] is real inference output; [skipped] is work a gate resolved
 * without a result (never "understood"); [pending] is queued or running work. [skippedByReason]
 * keeps the gate reason so policy can tell a model-absence skip from an intentional one.
 */
public data class CoverageCounts(
    val done: Int,
    val failed: Int,
    val total: Int,
    val skipped: Int = 0,
    val pending: Int = 0,
    val skippedByReason: Map<String, Int> = emptyMap(),
) {
    /** No further scheduling needed (done, failed or an intentional skip). */
    public val resolved: Int
        get() = done + failed + skipped
}

/** Stable skip-reason vocabulary shared by the DAG gates, executors, ledger and requeue policy. */
public object SkipReasons {
    /** The slot's weights were absent when the item was claimed. Re-armed when they arrive. */
    public const val MODEL_ABSENT: String = "model_absent"
    /** Gate: EmbeddingGemma's text probe says the photo has no meaningful text. */
    public const val NOT_TEXTY: String = "not_texty"
    /** Gate: the face detector found no useful face. */
    public const val NO_FACES: String = "no_faces"
    /** The asset could not be read (revoked, moved, corrupt). Intentional, never re-armed. */
    public const val UNREADABLE: String = "unreadable"
    public const val UNSUPPORTED_MEDIA: String = "unsupported_media"
}

/**
 * Durable progress (section 1.6). Idempotent by `node_key`; leases expire after a crashed runner;
 * crash attribution quarantines poison pills. Implementations: [InMemoryLedger] (tests,
 * single-process debug) and the Room ledger in :core:ml. All functions are main-safe.
 */
public interface WorkLedger {
    /** Reclassifies retryable video rows for image-only nodes without burning attempts. */
    public suspend fun skipUnsupportedMedia(nodes: Set<String>): Int = 0

    /** All registered IDs, including unfingerprinted assets, in ascending bounded pages. */
    public suspend fun assetIdsAfter(after: Long, limit: Int): List<Long>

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
     * (model upgrade, changed input digest): reset to queued. Ownerless fingerprints are ignored: a
     * late fingerprint or upstream result must not restore work after its last asset left.
     */
    public suspend fun seed(seeds: List<Seed>)

    /**
     * Moves an already-committed result to the key it is being re-seeded under, **without
     * re-running it**. This is the other half of [reseedRoots]: when a node's output is owned by
     * something other than its key (the semantic vector belongs to a vector space, not to the
     * model-version string), a key move must not discard a result that is still valid.
     *
     * Only rows already `Done` are touched; a queued, running, failed or missing row is left for
     * [seed]. The caller is responsible for proving the result is genuinely present in the space or
     * revision it will be consumed from — see [reseedRoots].
     */
    public suspend fun adoptResults(seeds: List<Seed>)

    /** Claims up to [limit] queued (or lease-expired running) items of [node], best rank first. */
    public suspend fun claim(
        node: String,
        limit: Int,
        leaseUntilMillis: Long,
        nowMillis: Long,
    ): List<ClaimedItem>

    public suspend fun complete(completions: List<Completion>)

    public suspend fun skip(fp: ContentFp, node: String, nodeKey: String, reason: String)

    /**
     * Returns skipped rows whose reason is one of [reasons] to Queued, clearing the reason. Used
     * when the slot a skip was waiting on is now verified on disk. Intentional gate skips
     * (`not_texty`, `no_faces`, `unreadable`) are never in that set and stay skipped.
     *
     * @return how many rows were re-armed.
     */
    public suspend fun requeueSkipped(node: String, reasons: Set<String>): Int

    /** Returns the resulting state (Queued for retry, Failed, or Quarantined). */
    public suspend fun fail(fp: ContentFp, node: String, crashAttributed: Boolean): WorkState

    /** Gives a claimed item back without counting an attempt (checkpoint, preemption). */
    public suspend fun release(fp: ContentFp, node: String)

    /**
     * Returns every `Done` row of [node] to `Queued` under its current key, clearing the evidence
     * it claimed (attempts, crashes, payload ref, output digest). The claim rule treats `Queued` as
     * work and `Done` as a result; when the consumer of that result no longer holds it (face data
     * purged from the catalog), the row must return to the state the evidence is in or no window
     * will ever re-run it — `seed` keeps a same-key `Done` row untouched forever.
     *
     * @return rows returned to `Queued`.
     */
    public suspend fun requeueDone(node: String): Int

    /**
     * Deletes every row of [node]. For a dependent whose key is derived from an input digest that
     * is about to be recomputed: the rows are re-created by the upstream's completion, so deletion
     * (unlike [requeueDone]) also erases the delivery cursor's page source.
     *
     * @return rows deleted.
     */
    public suspend fun deleteNodeRows(node: String): Int

    public suspend fun get(fp: ContentFp, node: String): WorkItem?

    public suspend fun fingerprintOf(asset: AssetId): ContentFp?

    public suspend fun assetsFor(fp: ContentFp): List<Long>

    public suspend fun pendingCount(node: String): Int

    public suspend fun unfingerprintedCount(): Int

    /** Distinct assets by outcome for [node]; skips and failures are never reported as done. */
    public suspend fun coverage(node: String): CoverageCounts

    /** Highest committed payload ref for [node] (vector WAL recovery truncates past it). */
    public suspend fun maxPayloadRef(node: String): Long

    /** Removes assets (deleted, revoked). Work rows stay while another asset shares the fp. */
    public suspend fun forget(assets: List<AssetId>)

    /** One page of fingerprinted assets in ascending asset-id order (deterministic re-seeding). */
    public suspend fun fingerprintedAfter(after: Long, limit: Int): List<FingerprintedAsset>

    /**
     * Re-seeds every root row for the DAG's **current** keys from durable fingerprints. Used when a
     * node's key changes wholesale (a space migration, a producer bump) and no app-issued plan can
     * be relied on: the ledger re-queues the corpus itself, ordered by asset id, in bounded pages.
     *
     * [hasResult] is the result-aware seam. It answers "is this node's output already present for
     * this asset in the space/revision being written?" A present result is [adoptResults]ed to the
     * current key and never queued; a missing one is [seed]ed. The default answers false, so a
     * caller with no result store keeps the original seed-everything behaviour. A result from a
     * **different space** or an **older revision** must answer false, and a failed row must never
     * be reported as present: only a durable result counts.
     *
     * Idempotent — [seed] leaves a row with the same key untouched and [adoptResults] only moves a
     * `Done` row — so a crash mid-reseed replays harmlessly. Returns the number of root rows seeded
     * (missing results only).
     */
    public suspend fun reseedRoots(
        dag: AnalysisDag,
        spaces: Set<IndexSpace>,
        pageSize: Int = 500,
        hasResult: suspend (node: String, asset: FingerprintedAsset) -> Boolean = { _, _ -> false },
    ): Int {
        var seeded = 0
        var after = 0L
        while (true) {
            val page = fingerprintedAfter(after, pageSize)
            if (page.isEmpty()) break
            val present = ArrayList<Seed>(page.size)
            val missing = ArrayList<Seed>(page.size)
            for (row in page) {
                for (seed in dag.rootSeeds(row.fp, row.rank, spaces)) {
                    if (hasResult(seed.node, row)) present += seed else missing += seed
                }
            }
            if (present.isNotEmpty()) adoptResults(present)
            if (missing.isNotEmpty()) seed(missing)
            seeded += missing.size
            after = page.last().id
            if (page.size < pageSize) break
        }
        return seeded
    }
}

/** One fingerprinted asset as the ledger knows it, for deterministic root re-seeding. */
public data class FingerprintedAsset(val id: Long, val fp: ContentFp, val rank: Int)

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
    private val ownerCounts = HashMap<ContentFp, Int>()
    private val items = HashMap<Pair<String, String>, WorkItem>()

    override suspend fun upsertAssets(items: List<BulkItem>): Unit = mutex.withLock {
        val replaced = HashSet<ContentFp>()
        for (b in items) {
            val id = b.asset.id.value
            val row = assets[id]
            if (row == null) {
                assets[id] = AssetRow(b.asset, b.rank, null, 0)
            } else {
                if (
                    row.ref.revision != b.asset.revision || row.ref.sizeBytes != b.asset.sizeBytes
                ) {
                    row.fp?.let(replaced::add)
                    row.fp = null
                    row.fpLease = 0
                }
                row.ref = b.asset
                row.rank = minOf(row.rank, b.rank)
            }
        }
        ownerCounts.clear()
        for (asset in assets.values) asset.fp?.let { ownerCounts[it] = (ownerCounts[it] ?: 0) + 1 }
        val owned = ownerCounts.keys
        this.items.keys.removeAll {
            ContentFp(it.first) in replaced && ContentFp(it.first) !in owned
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
                val shared = row.fp != fp && (ownerCounts[fp] ?: 0) > 0
                if (row.fp != fp) {
                    row.fp?.let { old ->
                        val left = (ownerCounts[old] ?: 1) - 1
                        if (left == 0) ownerCounts.remove(old) else ownerCounts[old] = left
                    }
                    ownerCounts[fp] = (ownerCounts[fp] ?: 0) + 1
                }
                row.fp = fp
                row.fpLease = 0
                if (shared) {
                    val key = fp.hex to AnalysisDag.EMBED_IMAGE
                    items[key]
                        ?.takeIf { it.state == WorkState.Done }
                        ?.let {
                            items[key] =
                                it.copy(
                                    state = WorkState.Queued,
                                    payloadRef = null,
                                    outDigest = null,
                                    skipReason = null,
                                    attempts = 0,
                                    crashes = 0,
                                    leaseUntilMillis = 0,
                                )
                        }
                }
            }
        }

    override suspend fun seed(seeds: List<Seed>): Unit = mutex.withLock {
        val owned = ownerCounts.keys
        for (s in seeds) {
            if (s.fp !in owned) continue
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

    override suspend fun adoptResults(seeds: List<Seed>): Unit = mutex.withLock {
        for (s in seeds) {
            val k = s.fp.hex to s.node
            val cur = items[k] ?: continue
            if (cur.state != WorkState.Done || cur.nodeKey == s.nodeKey) continue
            items[k] = cur.copy(nodeKey = s.nodeKey)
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
            if (fp !in ownerCounts) return@withLock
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

    override suspend fun requeueSkipped(node: String, reasons: Set<String>): Int = mutex.withLock {
        if (reasons.isEmpty()) return@withLock 0
        var n = 0
        for ((k, w) in items) {
            if (w.node != node || w.state != WorkState.Skipped) continue
            if (w.skipReason !in reasons) continue
            items[k] =
                w.copy(
                    state = WorkState.Queued,
                    skipReason = null,
                    leaseUntilMillis = 0,
                )
            n++
        }
        n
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

    override suspend fun requeueDone(node: String): Int = mutex.withLock {
        var n = 0
        for ((k, w) in items) {
            if (w.node != node || w.state != WorkState.Done) continue
            items[k] =
                w.copy(
                    state = WorkState.Queued,
                    attempts = 0,
                    crashes = 0,
                    leaseUntilMillis = 0,
                    payloadRef = null,
                    outDigest = null,
                )
            n++
        }
        n
    }

    override suspend fun deleteNodeRows(node: String): Int = mutex.withLock {
        val before = items.size
        items.keys.removeAll { items[it]?.node == node }
        before - items.size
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

    override suspend fun fingerprintedAfter(after: Long, limit: Int): List<FingerprintedAsset> =
        mutex.withLock {
            assets.entries
                .filter { it.key > after && it.value.fp != null }
                .sortedBy { it.key }
                .take(limit)
                .map { FingerprintedAsset(it.key, requireNotNull(it.value.fp), it.value.rank) }
        }

    override suspend fun pendingCount(node: String): Int = mutex.withLock {
        val owned = ownerCounts.keys
        items.values.count {
            it.node == node &&
                it.fp in owned &&
                (it.state == WorkState.Queued || it.state == WorkState.Running)
        }
    }

    override suspend fun unfingerprintedCount(): Int = mutex.withLock {
        assets.values.count { it.fp == null }
    }

    override suspend fun coverage(node: String): CoverageCounts = mutex.withLock {
        var done = 0
        var failed = 0
        var skipped = 0
        var pending = 0
        val reasons = HashMap<String, Int>()
        for (a in assets.values) {
            val fp = a.fp ?: continue
            val item = items[fp.hex to node]
            when (item?.state) {
                WorkState.Done -> done++
                WorkState.Failed,
                WorkState.Quarantined -> failed++
                WorkState.Skipped -> {
                    skipped++
                    val reason = item?.skipReason
                    if (reason != null) reasons[reason] = (reasons[reason] ?: 0) + 1
                }
                WorkState.Queued,
                WorkState.Running -> pending++
                null -> Unit
            }
        }
        CoverageCounts(done, failed, assets.size, skipped, pending, reasons)
    }

    override suspend fun maxPayloadRef(node: String): Long = mutex.withLock {
        items.values
            .filter { it.node == node && it.state == WorkState.Done }
            .maxOfOrNull { it.payloadRef ?: -1L } ?: -1L
    }

    override suspend fun skipUnsupportedMedia(nodes: Set<String>): Int = mutex.withLock {
        val video =
            assets.values
                .filter { it.ref.mimeType?.startsWith("video/", true) == true }
                .mapNotNull { it.fp?.hex }
                .toSet()
        var changed = 0
        for ((key, row) in items.toMap()) {
            if (
                key.first in video &&
                    row.node in nodes &&
                    row.state in setOf(WorkState.Queued, WorkState.Running, WorkState.Failed)
            ) {
                items[key] =
                    row.copy(
                        state = WorkState.Skipped,
                        skipReason = SkipReasons.UNSUPPORTED_MEDIA,
                        leaseUntilMillis = 0,
                    )
                changed++
            }
        }
        changed
    }

    override suspend fun assetIdsAfter(after: Long, limit: Int): List<Long> = mutex.withLock {
        assets.keys.asSequence().filter { it > after }.sorted().take(limit).toList()
    }

    override suspend fun forget(assets: List<AssetId>): Unit = mutex.withLock {
        for (a in assets) {
            val row = this.assets.remove(a.value) ?: continue
            val fp = row.fp ?: continue
            val left = (ownerCounts[fp] ?: 1) - 1
            if (left == 0) {
                ownerCounts.remove(fp)
                items.keys.removeAll { it.first == fp.hex }
            } else ownerCounts[fp] = left
        }
    }
}
