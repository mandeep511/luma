package app.luma.core.ml.service

import app.luma.core.ml.ledger.RoomWorkLedger
import app.luma.core.ml.pipeline.digestOf
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.NodeOutput

/** Read-only view of the active space's vector index, for the one-time certification. */
public interface ActiveVectorLookup {
    /** Distinct asset ids with a durable, live row in the active space. */
    public val liveAssets: Int

    /** Newest **durable** live row for [assetId] in the active space, or null. */
    public fun seqOf(assetId: Long): Long?

    /** Vector at exactly [row] in the active space, or null when absent/masked/unfsynced. */
    public fun vectorAt(row: Long): FloatArray?
}

/**
 * One-time, explicit recovery for the rows the launch reset damaged.
 *
 * The reset cleared `payload_ref`/`out_digest` on rows whose vectors were already durable, so the
 * drain would re-embed them. This class reads the vector back from the **active** space and writes
 * the committed result the row would have had.
 *
 * Why a readable row is proof: the index the drain appends to advances an in-memory `count` the
 * instant a row is written, so `count` alone would be a WAL tail. The recovery only asks for rows
 * below the index's fsynced watermark ([app.luma.core.ml.vector.VectorIndex.seqOf], advanced by
 * `recover` and by `flush` after `Segment.force()`). A row inside that watermark survived an fsync,
 * so certifying it cannot invent durability. This class never appends, flushes, tombstones or
 * deletes a vector — it only reads the index.
 *
 * It certifies a work row only when **every** asset sharing its fingerprint has a durable vector, so
 * it can never claim a partial fingerprint done. The original output digest was erased with the
 * reset; the replacement is derived from the durable stored vector at the exact row it validated
 * (the only output evidence left), and the texty fact is failed open so a certified photo is never
 * silently excluded from OCR.
 *
 * Not a scheduler behaviour: [awaitWindow] is the caller's pause/quiesce check, and a second run
 * certifies nothing. Before scanning, expired `Running` claims of the node return to `Queued` —
 * a dead process's rows are reclaimable work, so this run settles them instead of leaving them
 * to read as in flight until the drain re-claims them.
 */
public class VectorCertification(
    private val ledger: RoomWorkLedger,
    private val active: ActiveVectorLookup,
    private val awaitWindow: suspend () -> Boolean,
    private val log: (String) -> Unit = {},
) {
    public data class Report(
        val scanned: Int,
        val certified: Int,
        val skipped: Int,
        val queuedBefore: Int,
        val queuedAfter: Int,
        val vectorsBefore: Int,
        val vectorsAfter: Int,
        val refused: Boolean = false,
        val mismatch: Boolean = false,
    )

    public suspend fun run(nodeKey: String, pageSize: Int = 500): Report {
        if (!awaitWindow()) {
            val queued = ledger.queuedImageCount(nodeKey)
            val vectors = active.liveAssets
            log("certify refused reason=inflight")
            return Report(0, 0, 0, queued, queued, vectors, vectors, refused = true)
        }
        // A row whose lease expired is reclaimable work, not in-flight: settle it to Queued
        // before the counts are read, so it is scanned (and, when provable, certified) in this
        // run instead of waiting for a drain window that would re-embed a vector it already has.
        ledger.reclaimExpiredLeases(AnalysisDag.EMBED_IMAGE)
        val queuedBefore = ledger.queuedImageCount(nodeKey)
        val vectorsBefore = active.liveAssets
        var scanned = 0
        var certified = 0
        var skipped = 0
        var afterFp = ""
        while (true) {
            val page = ledger.queuedImageRows(nodeKey, afterFp, pageSize)
            if (page.isEmpty()) break
            val batch = ArrayList<Triple<ContentFp, Long, String>>(page.size)
            for (row in page) {
                scanned++
                val fp = ContentFp(row.assetFp)
                // Cheap in-memory rejection first: the common row has no vector at all.
                if (active.seqOf(row.assetId) == null) {
                    skipped++
                    continue
                }
                val ids = ledger.assetsFor(fp)
                if (ids.isEmpty()) {
                    skipped++
                    continue
                }
                val seqs = ids.map { it to active.seqOf(it) }
                if (seqs.any { it.second == null }) {
                    skipped++
                    continue
                }
                val best = seqs.maxByOrNull { it.second!! }!!
                val vector = active.vectorAt(best.second!!)
                if (vector == null) {
                    skipped++
                    continue
                }
                val digest =
                    digestOf { md ->
                        for (x in vector) md.update((x * 127f).toInt().toByte())
                    }
                val outDigest =
                    NodeOutput(
                        payloadRef = null,
                        digest = digest,
                        facts = mapOf(AnalysisDag.FACT_TEXTY to 1),
                    )
                        .encode()
                batch += Triple(fp, best.second!!, outDigest)
            }
            val applied = ledger.certifyQueuedImages(nodeKey, batch)
            certified += applied
            skipped += batch.size - applied
            afterFp = page.last().assetFp
            val queuedNow = ledger.queuedImageCount(nodeKey)
            val delta = queuedBefore - queuedNow
            if (delta != certified) {
                log("certify mismatch certified=$certified queuedDelta=$delta")
                return Report(
                    scanned = scanned,
                    certified = certified,
                    skipped = skipped,
                    queuedBefore = queuedBefore,
                    queuedAfter = queuedNow,
                    vectorsBefore = vectorsBefore,
                    vectorsAfter = active.liveAssets,
                    mismatch = true,
                )
            }
            if (page.size < pageSize) break
        }
        val queuedAfter = ledger.queuedImageCount(nodeKey)
        val vectorsAfter = active.liveAssets
        if (vectorsAfter != vectorsBefore) {
            log("certify mismatch vectorsBefore=$vectorsBefore vectorsAfter=$vectorsAfter")
            return Report(
                scanned = scanned,
                certified = certified,
                skipped = skipped,
                queuedBefore = queuedBefore,
                queuedAfter = queuedAfter,
                vectorsBefore = vectorsBefore,
                vectorsAfter = vectorsAfter,
                mismatch = true,
            )
        }
        log(
            "certify done scanned=$scanned certified=$certified skipped=$skipped " +
                "vectorsBefore=$vectorsBefore vectorsAfter=$vectorsAfter"
        )
        return Report(
            scanned = scanned,
            certified = certified,
            skipped = skipped,
            queuedBefore = queuedBefore,
            queuedAfter = queuedAfter,
            vectorsBefore = vectorsBefore,
            vectorsAfter = vectorsAfter,
        )
    }
}
