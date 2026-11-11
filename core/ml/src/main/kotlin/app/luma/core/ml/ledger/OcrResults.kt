package app.luma.core.ml.ledger

import androidx.room3.withWriteTransaction
import app.luma.core.ml.models.ocr.OcrResultLine
import app.luma.core.ml.models.ocr.OcrResultLines
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.WallClock
import app.luma.core.model.AnalysisCursor
import app.luma.core.model.OcrPage
import app.luma.core.model.OcrRecord

/**
 * Durable OCR output in the `:ml` ledger database.
 *
 * Write order mirrors the vector WAL contract: the executor records the rows *before* the runtime
 * commits the ledger row for the node. A crash in between leaves rows that join nothing and are
 * invisible; a completed analysis becomes visible in one read that joins the committed row. Rows
 * are keyed by `(asset_id, revision, node, version)`, so a revision change or a producer-version
 * bump cannot expose an old string.
 */
class OcrResultStore(
    private val db: MlDatabase,
    private val wall: WallClock = WallClock.System,
) {
    private val dao = db.ocrResultDao()

    /**
     * Records [lines] for every asset that shares the analysed fingerprint. Each row takes the
     * asset's *current* revision from the ledger, so a duplicate whose MediaStore revision differs
     * is stored under its own revision and only surfaces while that revision is still current.
     * Unknown ids are skipped: the page is a join against `ml_asset` anyway.
     */
    suspend fun record(
        assetIds: List<Long>,
        fp: ContentFp,
        node: String,
        nodeKey: String,
        version: String,
        text: String,
        lines: List<OcrResultLine>,
    ) {
        if (assetIds.isEmpty()) return
        val revisions = dao.assetRevisions(assetIds).associate { it.assetId to it.revision }
        if (revisions.isEmpty()) return
        val encoded = OcrResultLines.encode(lines)
        val now = wall.millis()
        val rows =
            assetIds.distinct().mapNotNull { assetId ->
                val revision = revisions[assetId] ?: return@mapNotNull null
                OcrResultEntity(
                    assetId = assetId,
                    revision = revision,
                    assetFp = fp.hex,
                    node = node,
                    nodeKey = nodeKey,
                    version = version,
                    text = text,
                    lines = encoded,
                    lineCount = lines.size,
                    createdAt = now,
                )
            }
        if (rows.isEmpty()) return
        db.withWriteTransaction { dao.insert(rows) }
    }

    /**
     * One bounded page of results that still join a committed ledger row for [node]. Returns
     * [after] unchanged when nothing is ready, so a polling caller can distinguish "no news" from
     * a cursor reset without special cases.
     */
    suspend fun page(
        node: String,
        after: AnalysisCursor,
        limit: Int = PAGE_RECORDS,
    ): OcrPage {
        val rows = dao.committedPage(node, after.sequence, after.assetId, limit.coerceIn(1, PAGE_RECORDS))
        return OcrPageAssembly.build(rows, after)
    }

    suspend fun forget(assetIds: List<Long>) {
        if (assetIds.isEmpty()) return
        db.withWriteTransaction { dao.deleteForAssets(assetIds) }
    }

    companion object {
        /** Matches `Wire.MAX_OCR_RECORDS`; a page is bounded by both sides. */
        const val PAGE_RECORDS: Int = 32
    }
}

/**
 * Pure assembly of a transport page from already-joined rows. Kept separate so cursor ordering and
 * idempotence are testable without Room: rows arrive ordered by `(seq, asset_id)`, and the new
 * cursor is the last row's position (or the input cursor when the page is empty).
 */
object OcrPageAssembly {
    /**
     * Cursor predicate: after `(sequence, assetId)` in a total order. Mirrors the `WHERE` clause of
     * `OcrResultDao.committedPage` (which also filters in SQL so `LIMIT` bounds the read); applying
     * it here again makes a caller that passes stale rows safe rather than silently re-delivering.
     */
    fun isAfter(seq: Long, assetId: Long, after: AnalysisCursor): Boolean =
        seq > after.sequence || (seq == after.sequence && assetId > after.assetId)

    fun build(rows: List<CommittedOcrRow>, after: AnalysisCursor): OcrPage {
        val accepted = rows.filter { isAfter(it.seq, it.assetId, after) }
        val records = ArrayList<OcrRecord>(accepted.size)
        for (row in accepted) {
            val lines = OcrResultLines.decode(row.lines, row.lineCount)
            records +=
                OcrRecord(
                    assetId = row.assetId,
                    revision = row.revision,
                    text = row.text,
                    lines = lines.map { it.toOcrLine() },
                    version = row.version,
                )
        }
        val cursor =
            accepted.lastOrNull()?.let { AnalysisCursor(it.seq, it.assetId) } ?: after
        return OcrPage(cursor, records)
    }
}
