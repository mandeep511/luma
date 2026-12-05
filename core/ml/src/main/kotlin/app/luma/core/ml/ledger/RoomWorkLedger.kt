package app.luma.core.ml.ledger

import androidx.room3.withWriteTransaction
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkItem
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.ClaimedItem
import app.luma.core.ml.scheduler.Completion
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.CoverageCounts
import app.luma.core.ml.scheduler.FingerprintedAsset
import app.luma.core.ml.scheduler.LedgerPolicy
import app.luma.core.ml.scheduler.ModelId
import app.luma.core.ml.scheduler.NodeDef
import app.luma.core.ml.scheduler.NodeKeys
import app.luma.core.ml.scheduler.NodeOutput
import app.luma.core.ml.scheduler.Seed
import app.luma.core.ml.scheduler.WallClock
import app.luma.core.ml.scheduler.WorkItem
import app.luma.core.ml.scheduler.WorkLedger
import app.luma.core.ml.scheduler.WorkState

/**
 * Room-backed [WorkLedger] with the exact semantics of `InMemoryLedger` (the scheduler's simulation
 * tests are the specification). Every multi-row change is one write transaction, so a crash leaves
 * either the old or the new state, never half of it.
 */
class RoomWorkLedger(private val db: MlDatabase, private val wall: WallClock = WallClock.System) :
    WorkLedger {
    private val dao = db.ledgerDao()

    override suspend fun upsertAssets(items: List<BulkItem>) {
        if (items.isEmpty()) return
        db.withWriteTransaction {
            val existing = dao.assets(items.map { it.asset.id.value }).associateBy { it.assetId }
            val incoming = items.associateBy { it.asset.id.value }
            val replaced =
                existing.values
                    .filter { old ->
                        val next = incoming.getValue(old.assetId).asset
                        next.revision != old.revision || next.sizeBytes != old.sizeBytes
                    }
                    .mapNotNull { it.fp }
                    .distinct()
            dao.upsertAssets(
                items.map { b ->
                    val old = existing[b.asset.id.value]
                    val changed =
                        old == null ||
                            old.revision != b.asset.revision ||
                            old.sizeBytes != b.asset.sizeBytes
                    b.asset.toEntity(
                        rank = if (old == null) b.rank else minOf(old.rank, b.rank),
                        fp = if (changed) null else old?.fp,
                        fpLease = if (changed) 0L else old?.fpLeaseUntil ?: 0L,
                    )
                }
            )
            // Resetting the last owner's fingerprint must also retire its old queue. Otherwise
            // pending counts include rows that ready() can never claim.
            for (fp in replaced) if (dao.firstAssetFor(fp) == null) dao.deleteItemsFor(fp)
        }
    }

    override suspend fun claimUnfingerprinted(
        limit: Int,
        leaseUntilMillis: Long,
        nowMillis: Long,
    ): List<BulkItem> = db.withWriteTransaction {
        val rows = dao.unfingerprinted(nowMillis, limit)
        if (rows.isNotEmpty()) dao.leaseFingerprints(rows.map { it.assetId }, leaseUntilMillis)
        rows.map { BulkItem(it.toRef(), it.rank) }
    }

    override suspend fun setFingerprint(asset: AssetId, revision: Long, fp: ContentFp) {
        db.withWriteTransaction {
            val owner = dao.asset(asset.value) ?: return@withWriteTransaction
            if (owner.revision != revision || owner.fp == fp.hex) return@withWriteTransaction
            val shared = dao.firstAssetFor(fp.hex) != null
            dao.setFingerprint(asset.value, revision, fp.hex)
            if (!shared) return@withWriteTransaction
            // A new owner can arrive after result readers passed this fingerprint. Publish the
            // shared blobs again with a fresh cursor, without repeating face/object inference.
            val now = wall.millis()
            for (node in listOf(AnalysisDag.EMBED_FACES, AnalysisDag.DETECT_OBJECTS)) {
                val row = dao.item(fp.hex, node) ?: continue
                if (row.state != WorkState.Done.code) continue
                val sequence =
                    maxOf(
                        now,
                        maxOf(
                            publicationFloor[node] ?: 0L,
                            dao.lastCommittedTime(node) ?: 0L,
                        ) + 1,
                    )
                dao.upsertItems(listOf(row.copy(updatedAt = sequence)))
                publicationFloor[node] = sequence
            }
            db.ocrResultDao().copyCommittedForOwner(fp.hex, asset.value, revision, now)
            // Image vectors are stored per asset. Re-run this one shared item so the new owner
            // gets its own WAL row; a Done row must not falsely certify a missing vector.
            dao.item(fp.hex, AnalysisDag.EMBED_IMAGE)
                ?.takeIf { it.state == WorkState.Done.code }
                ?.let {
                    dao.upsertItems(
                        listOf(
                            it.copy(
                                state = WorkState.Queued.code,
                                payloadRef = null,
                                outDigest = null,
                                skipReason = null,
                                attempts = 0,
                                crashes = 0,
                                leaseUntil = 0,
                                updatedAt = now,
                            )
                        )
                    )
                }
        }
    }

    override suspend fun seed(seeds: List<Seed>) {
        if (seeds.isEmpty()) return
        val now = wall.millis()
        db.withWriteTransaction {
            val owned = dao.ownedFingerprints(seeds.map { it.fp.hex }.distinct()).toHashSet()
            val rows = ArrayList<WorkItemEntity>(seeds.size)
            for (s in seeds) {
                if (s.fp.hex !in owned) continue
                val cur = dao.item(s.fp.hex, s.node)
                if (cur != null && cur.nodeKey == s.nodeKey) {
                    if (s.rank < cur.rank) rows += cur.copy(rank = s.rank)
                    continue
                }
                rows +=
                    WorkItemEntity(
                        s.fp.hex,
                        s.node,
                        s.nodeKey,
                        WorkState.Queued.code,
                        null,
                        0,
                        0,
                        0,
                        null,
                        null,
                        s.rank,
                        now,
                    )
            }
            if (rows.isNotEmpty()) dao.upsertItems(rows)
        }
    }

    override suspend fun adoptResults(seeds: List<Seed>) {
        if (seeds.isEmpty()) return
        val now = wall.millis()
        db.withWriteTransaction {
            for (s in seeds) dao.adoptKey(s.fp.hex, s.node, s.nodeKey, now)
        }
    }

    override suspend fun claim(
        node: String,
        limit: Int,
        leaseUntilMillis: Long,
        nowMillis: Long,
    ): List<ClaimedItem> = db.withWriteTransaction {
        val ready = dao.ready(node, nowMillis, limit)
        if (ready.isEmpty()) return@withWriteTransaction emptyList()
        dao.markRunning(node, ready.map { it.assetFp }, leaseUntilMillis, nowMillis)
        ready.mapNotNull { w ->
            val first = dao.firstAssetFor(w.assetFp) ?: return@mapNotNull null
            ClaimedItem(
                ContentFp(w.assetFp),
                node,
                w.nodeKey,
                first.toRef(),
                dao.assetsFor(w.assetFp),
                w.rank,
            )
        }
    }

    // Only the write transaction accesses this floor. It also covers the case
    // where all previously published rows were removed within the same service lifetime.
    private val publicationFloor = HashMap<String, Long>()

    override suspend fun complete(completions: List<Completion>) {
        if (completions.isEmpty()) return
        val now = wall.millis()
        db.withWriteTransaction {
            val published = HashMap<String, Long>()
            for (c in completions) {
                val sequence =
                    when (c.node) {
                        AnalysisDag.DETECT_OBJECTS,
                        AnalysisDag.EMBED_FACES -> {
                            val previous =
                                published[c.node]
                                    ?: maxOf(
                                        publicationFloor[c.node] ?: 0L,
                                        dao.lastCommittedTime(c.node) ?: 0L,
                                    )
                            maxOf(now, previous + 1).also { published[c.node] = it }
                        }
                        else -> now
                    }
                dao.complete(c.fp.hex, c.node, c.nodeKey, c.payloadRef, c.outDigest, sequence)
            }
            publicationFloor.putAll(published)
        }
    }

    override suspend fun skip(fp: ContentFp, node: String, nodeKey: String, reason: String) {
        val now = wall.millis()
        db.withWriteTransaction {
            if (dao.firstAssetFor(fp.hex) == null) return@withWriteTransaction
            val cur = dao.item(fp.hex, node)
            val row =
                (cur
                        ?: WorkItemEntity(
                            fp.hex,
                            node,
                            nodeKey,
                            WorkState.Skipped.code,
                            reason,
                            0,
                            0,
                            0,
                            null,
                            null,
                            Int.MAX_VALUE,
                            now,
                        ))
                    .copy(
                        nodeKey = nodeKey,
                        state = WorkState.Skipped.code,
                        skipReason = reason,
                        leaseUntil = 0,
                        updatedAt = now,
                    )
            dao.upsertItems(listOf(row))
        }
    }

    override suspend fun requeueSkipped(node: String, reasons: Set<String>): Int {
        if (reasons.isEmpty()) return 0
        return dao.requeueSkipped(node, reasons.toList(), wall.millis())
    }

    override suspend fun fail(fp: ContentFp, node: String, crashAttributed: Boolean): WorkState =
        db.withWriteTransaction {
            val cur = dao.item(fp.hex, node) ?: return@withWriteTransaction WorkState.Failed
            val attempts = cur.attempts + 1
            val crashes = cur.crashes + if (crashAttributed) 1 else 0
            val next =
                when {
                    crashes >= LedgerPolicy.CRASHES_TO_QUARANTINE -> WorkState.Quarantined
                    attempts >= LedgerPolicy.MAX_ATTEMPTS -> WorkState.Failed
                    else -> WorkState.Queued
                }
            dao.upsertItems(
                listOf(
                    cur.copy(
                        state = next.code,
                        attempts = attempts,
                        crashes = crashes,
                        leaseUntil = 0,
                        updatedAt = wall.millis(),
                    )
                )
            )
            next
        }

    override suspend fun release(fp: ContentFp, node: String) {
        dao.release(fp.hex, node)
    }

    override suspend fun get(fp: ContentFp, node: String): WorkItem? =
        dao.item(fp.hex, node)?.toItem()

    override suspend fun skipUnsupportedMedia(nodes: Set<String>): Int {
        if (nodes.isEmpty()) return 0
        return dao.skipUnsupportedMedia(
            nodes.toList(),
            listOf(0, 1, 3),
            5,
            app.luma.core.ml.scheduler.SkipReasons.UNSUPPORTED_MEDIA,
            wall.millis(),
        )
    }

    override suspend fun assetIdsAfter(after: Long, limit: Int): List<Long> =
        dao.assetIdsAfter(after, limit)

    override suspend fun fingerprintOf(asset: AssetId): ContentFp? =
        dao.fingerprintOf(asset.value)?.let { ContentFp(it) }

    override suspend fun assetsFor(fp: ContentFp): List<Long> = dao.assetsFor(fp.hex)

    override suspend fun fingerprintedAfter(after: Long, limit: Int): List<FingerprintedAsset> =
        dao.fingerprintedAfter(after, limit).map {
            FingerprintedAsset(it.assetId, ContentFp(requireNotNull(it.fp)), it.rank)
        }

    override suspend fun pendingCount(node: String): Int = dao.pending(node)

    override suspend fun unfingerprintedCount(): Int = dao.unfingerprintedCount()

    override suspend fun coverage(node: String): CoverageCounts {
        val skipped = dao.countAssetsIn(node, SKIPPED_STATES)
        return CoverageCounts(
            done = dao.countAssetsIn(node, DONE_STATES),
            failed = dao.countAssetsIn(node, FAILED_STATES),
            total = dao.assetCount(),
            skipped = skipped,
            pending = dao.countAssetsIn(node, PENDING_STATES),
            skippedByReason =
                if (skipped > 0) dao.skipReasons(node).associate { it.reason to it.n }
                else emptyMap(),
        )
    }

    override suspend fun maxPayloadRef(node: String): Long = dao.maxPayloadRef(node) ?: -1L

    override suspend fun forget(assets: List<AssetId>) {
        if (assets.isEmpty()) return
        val ids = assets.map { it.value }
        db.withWriteTransaction {
            for (a in assets) {
                val fp = dao.fingerprintOf(a.value)
                dao.deleteAsset(a.value)
                if (fp != null && dao.assetsFor(fp).isEmpty()) dao.deleteItemsFor(fp)
            }
            // Derived OCR text is personal data: it leaves with the asset.
            dao.deleteOcrForAssets(ids)
        }
    }

    /**
     * Backfills rows for dependent nodes that became available after their input was analysed. This
     * is the other half of re-arming: a pack verified while `:ml` is alive rebuilds the graph, but
     * assets whose upstream node already completed have no row for the new node and would never be
     * picked up by [requeueSkipped] (that only revives existing skips).
     *
     * Keys are computed exactly as `MlRuntime.commit` does (input digest + node identity), and the
     * node's own gate is applied here too: a non-texty photo gets an intentional `not_texty` skip,
     * not queued work and not a result. Bounded by [pageSize] per statement.
     *
     * @return rows created (queued or intentionally skipped).
     */
    suspend fun seedMissingDependents(
        dag: AnalysisDag,
        versionOf: (ModelId) -> String?,
        pageSize: Int = 2_000,
    ): Int {
        var created = 0
        for (node in dag.nodes.values) {
            // Every shipped dependent has one input; a multi-input node would need a join here.
            if (node.inputs.size != 1) continue
            val input = node.inputs[0]
            while (true) {
                val rows = dao.missingDependents(input, node.id, pageSize)
                if (rows.isEmpty()) break
                val seeds = ArrayList<Seed>(rows.size)
                val skips = ArrayList<WorkItemEntity>()
                val now = wall.millis()
                var handled = 0
                for (row in rows) {
                    val digest = NodeOutput.decodeDigest(row.outDigest) ?: continue
                    handled++
                    val facts = mapOf(input to NodeOutput.decodeFacts(row.outDigest))
                    val key = NodeKeys.key(node, node.model?.let(versionOf), listOf(digest))
                    val reason = node.gate(facts)
                    if (reason == null) {
                        seeds += Seed(ContentFp(row.assetFp), node.id, key, row.rank)
                    } else {
                        skips +=
                            WorkItemEntity(
                                assetFp = row.assetFp,
                                node = node.id,
                                nodeKey = key,
                                state = WorkState.Skipped.code,
                                skipReason = reason,
                                attempts = 0,
                                crashes = 0,
                                leaseUntil = 0,
                                payloadRef = null,
                                outDigest = null,
                                rank = row.rank,
                                updatedAt = now,
                            )
                    }
                }
                if (seeds.isNotEmpty()) seed(seeds)
                if (skips.isNotEmpty()) db.withWriteTransaction { dao.upsertItems(skips) }
                created += handled
                // A done row without a digest cannot be converted; stop instead of spinning.
                if (handled == 0 || rows.size < pageSize) break
            }
        }
        return created
    }

    /** Debug recovery only: one page of `Queued` `embed.image` rows at [nodeKey], one per fp. */
    suspend fun queuedImageRows(
        nodeKey: String,
        afterFp: String,
        limit: Int,
    ): List<QueuedImageRow> = dao.queuedImageRows(nodeKey, afterFp, limit)

    /** Debug recovery only: queued `embed.image` rows at the current DAG key. */
    suspend fun queuedImageCount(nodeKey: String): Int =
        dao.queuedRowsAt(AnalysisDag.EMBED_IMAGE, nodeKey)

    /**
     * Debug recovery only: `embed.image` claims that are genuinely in flight — `Running` with an
     * unexpired lease. A `Running` row whose lease has expired is reclaimable work (the claim query
     * takes it back), not a live writer, so a quiesce guard must not count it.
     */
    suspend fun runningImageCount(): Int =
        dao.runningWithLiveLease(AnalysisDag.EMBED_IMAGE, wall.millis())

    /**
     * Process-start recovery: every `Running` row returns to `Queued`. One writer process owns this
     * database, so at host start no claim can be live; rows still `Running` belong to the process
     * that died mid-batch. Without this pass a killed runner's claims read as in flight forever:
     * nothing releases them on boot, and a healthy drain re-claims them mid-window only to mark
     * them `Running` again with a fresh lease — a quiesce could never reach zero.
     *
     * Attempts are not burned, identical to the expired-lease reclaim path.
     *
     * @return rows returned to `Queued`.
     */
    suspend fun releaseOrphanedClaims(): Int = db.withWriteTransaction {
        dao.deleteUnownedItems()
        dao.releaseOrphanedRunning(wall.millis())
    }

    /**
     * Debug recovery only: expired `Running` claims of [node] return to `Queued` before the
     * certification scans, so rows a dead process left behind are settled in the same run. A live
     * lease is left to its owner.
     *
     * @return rows returned to `Queued`.
     */
    suspend fun reclaimExpiredLeases(node: String): Int =
        dao.reclaimExpiredLeases(node, wall.millis())

    /**
     * Debug recovery only: marks queued `embed.image` rows Done with results already durable in the
     * active index. One write transaction per page; the `state = 0` and key guards make a
     * concurrent claim/failure or a stale-key row a skip. Never touches the vector store.
     *
     * @return how many rows this call transitioned.
     */
    suspend fun certifyQueuedImages(
        nodeKey: String,
        rows: List<Triple<ContentFp, Long, String>>,
    ): Int {
        if (rows.isEmpty()) return 0
        val now = wall.millis()
        var certified = 0
        db.withWriteTransaction {
            for ((fp, payloadRef, outDigest) in rows) {
                certified += dao.certifyQueuedImage(nodeKey, fp.hex, payloadRef, outDigest, now)
            }
        }
        return certified
    }

    /**
     * Requeues committed rows whose node key no longer matches the current producer identity.
     *
     * A producer bump (for example a new face embedder) changes a dependent node's key, but its
     * upstream row is still `Done`, so [seedMissingDependents] sees an existing row and
     * `onComplete` never fires for an already-completed input. Without this pass, old embeddings
     * would stay `Done` forever and readers would simply hide them (a permanent hole rather than a
     * permanent failure).
     *
     * Roots are requeued first (their key is the producer identity alone). A re-run root writes a
     * new output digest and its completion seeds the dependent with the new key, so dependents of a
     * stale root are deliberately left alone in this pass. Dependents with one input are otherwise
     * keyed from the completed upstream digest, the same shape the shipped DAG uses.
     *
     * [hasResult] is the same result-aware seam as [WorkLedger.reseedRoots], for roots only: a
     * stale root whose output is still present for this asset in the space being written is
     * **adopted** (moved to the new key, kept `Done`) instead of re-queued. That is what makes a
     * producer-version bump cheap for `embed.image`: its vector belongs to a
     * [app.luma.core.ml.space.VectorSpace], not to the model-version string, so a key move must not
     * re-embed it. Dependents keep the key-is-the-result rule and are always re-queued when stale.
     *
     * Idempotent: a row already on the current key is left untouched. Bounded per page and run on
     * the runtime's IO/control path, never in a UI transaction.
     *
     * @return rows returned to Queued (adopted rows are not counted).
     */
    suspend fun requeueStaleKeys(
        dag: AnalysisDag,
        versionOf: (ModelId) -> String?,
        pageSize: Int = 2_000,
        hasResult: (node: String, assetId: Long) -> Boolean = { _, _ -> false },
    ): Int {
        var requeued = 0
        val nodes = dag.nodes.values.toList()
        // Roots first: re-running a root rewrites its output digest, and its completion then seeds
        // the dependent with the new key. Doing dependents first would embed stale upstream data
        // once and then throw the result away.
        for (node in nodes.filter { it.inputs.isEmpty() }) {
            requeued += requeueStaleRoots(node, versionOf, pageSize, hasResult)
        }
        for (node in nodes.filter { it.inputs.size == 1 }) {
            requeued += requeueStaleDependents(node, versionOf, pageSize)
        }
        return requeued
    }

    private suspend fun requeueStaleRoots(
        node: NodeDef,
        versionOf: (ModelId) -> String?,
        pageSize: Int,
        hasResult: (node: String, assetId: Long) -> Boolean,
    ): Int {
        val expected = NodeKeys.key(node, node.model?.let(versionOf), emptyList())
        var requeued = 0
        var afterFp = ""
        while (true) {
            val rows = dao.committedRoots(node.id, afterFp, pageSize)
            if (rows.isEmpty()) break
            val now = wall.millis()
            val stale = rows.filter { it.nodeKey != expected }
            if (stale.isNotEmpty()) {
                val keep = ArrayList<RootKeyRow>(stale.size)
                val redo = ArrayList<RootKeyRow>(stale.size)
                for (row in stale) {
                    val id = row.assetId
                    if (id != null && hasResult(node.id, id)) keep += row else redo += row
                }
                db.withWriteTransaction {
                    for (row in keep) dao.adoptKey(row.assetFp, node.id, expected, now)
                    for (row in redo) dao.requeueStale(row.assetFp, node.id, expected, now)
                }
                requeued += redo.size
            }
            afterFp = rows.last().assetFp
            if (rows.size < pageSize) break
        }
        return requeued
    }

    private suspend fun requeueStaleDependents(
        node: NodeDef,
        versionOf: (ModelId) -> String?,
        pageSize: Int,
    ): Int {
        val inputNode = node.inputs[0]
        var requeued = 0
        var afterFp = ""
        while (true) {
            val rows = dao.committedWithInput(inputNode, node.id, afterFp, pageSize)
            if (rows.isEmpty()) break
            val now = wall.millis()
            val stale = ArrayList<Pair<StaleKeyRow, String>>(rows.size)
            for (row in rows) {
                val digest = NodeOutput.decodeDigest(row.inputDigest) ?: continue
                val expected = NodeKeys.key(node, node.model?.let(versionOf), listOf(digest))
                if (expected != row.nodeKey) stale += row to expected
            }
            if (stale.isNotEmpty()) {
                db.withWriteTransaction {
                    for ((row, key) in stale) dao.requeueStale(row.assetFp, node.id, key, now)
                }
            }
            requeued += stale.size
            afterFp = rows.last().assetFp
            if (rows.size < pageSize) break
        }
        return requeued
    }

    /**
     * Debug qualification: front of the queue for a bounded asset subset. See
     * [LedgerDao.prioritize].
     */
    suspend fun prioritize(assetIds: List<Long>): Int {
        if (assetIds.isEmpty()) return 0
        dao.prioritize(assetIds, PRIORITY_RANK)
        return assetIds.size
    }

    /** Purge recovery; see [WorkLedger.requeueDone]. Same-key `Done` rows back to `Queued`. */
    override suspend fun requeueDone(node: String): Int = dao.requeueDone(node, wall.millis())

    /** Purge recovery; see [WorkLedger.deleteNodeRows]. */
    override suspend fun deleteNodeRows(node: String): Int = dao.deleteNodeRows(node)

    /** Fallback ref lookup for the `:ml` process (requests normally carry refs). */
    suspend fun ref(asset: AssetId): AssetRef? = dao.asset(asset.value)?.toRef()

    private companion object {
        /** Lower than any library rank (recent photos are usually small positive integers). */
        const val PRIORITY_RANK = -100_000

        val DONE_STATES = listOf(WorkState.Done.code)
        val FAILED_STATES = listOf(WorkState.Failed.code, WorkState.Quarantined.code)
        val SKIPPED_STATES = listOf(WorkState.Skipped.code)
        val PENDING_STATES = listOf(WorkState.Queued.code, WorkState.Running.code)
    }
}

private fun AssetRef.toEntity(rank: Int, fp: String?, fpLease: Long) =
    MlAssetEntity(
        assetId = id.value,
        uri = uri,
        revision = revision,
        sizeBytes = sizeBytes,
        modifiedMillis = modifiedMillis,
        orientation = orientationDegrees,
        mime = mimeType,
        thumb = thumbnailPath,
        screenshot = isScreenshot,
        width = width,
        height = height,
        likelyText = likelyText,
        rank = rank,
        fp = fp,
        fpLeaseUntil = fpLease,
    )

private fun MlAssetEntity.toRef() =
    AssetRef(
        AssetId(assetId),
        uri,
        revision,
        sizeBytes,
        modifiedMillis,
        orientation,
        mime,
        thumb,
        screenshot,
        width,
        height,
        likelyText,
    )

private fun WorkItemEntity.toItem() =
    WorkItem(
        fp = ContentFp(assetFp),
        node = node,
        nodeKey = nodeKey,
        state = WorkState.of(state),
        attempts = attempts,
        crashes = crashes,
        leaseUntilMillis = leaseUntil,
        payloadRef = payloadRef,
        outDigest = outDigest,
        skipReason = skipReason,
        rank = rank,
    )
