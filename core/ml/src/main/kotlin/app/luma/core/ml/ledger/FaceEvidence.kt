package app.luma.core.ml.ledger

import app.luma.core.ml.pipeline.BlobStore
import app.luma.core.ml.pipeline.FaceResults
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.WorkLedger
import app.luma.core.ml.vector.VectorIndex

/** What one face-evidence purge settled, for the single honest log line. */
data class FaceForgetReport(
    /** `detect.face` results returned to `Queued` — the re-detection backlog. */
    val requeuedFaces: Int,
    /** `face.embed` rows deleted (re-created by the next detection's completion). */
    val deletedEmbeddings: Int,
)

/**
 * The one owner of "the runtime no longer holds face evidence". A purge that deletes the catalog's
 * face data promises reprocessing; this is the runtime half of that promise, and it must run at
 * purge time — re-seeding cannot repair it later, because [WorkLedger.seed] keeps a same-key `Done`
 * row untouched and the result-aware re-seed adopts it.
 *
 * What is settled, in one pass:
 * - `detect.face` `Done` rows return to `Queued` under their **current** key, evidence cleared
 *   ([WorkLedger.requeueDone]). The claim rule treats `Queued` as work and `Done` as a result; the
 *   result's consumer no longer holds it, so the row returns to the state the evidence is in.
 *   Failed, quarantined and intentional-skip rows are untouched: they claim no evidence.
 * - `face.embed` rows are deleted outright ([WorkLedger.deleteNodeRows]): their key is derived from
 *   an input digest that is about to be recomputed, and the deleted rows were also the delivery
 *   cursor's page source — keeping them would replay purged identities back into the catalog on the
 *   next collection pass.
 * - `face.result` and `detect.face` blobs are deleted ([BlobStore.deleteNode]): the durable face
 *   records are the purged data itself.
 * - every live face vector is tombstoned ([VectorIndex.forgetAll]).
 *
 * Concurrency: a batch in flight when the purge runs completes against the same rows and re-writes
 * fresh evidence — a re-detection, never a resurrection of the purged generation. The order below
 * is the order of truth: the ledger first (claims stop), then the stores.
 */
class FaceEvidence(
    private val ledger: WorkLedger,
    private val blobs: BlobStore,
    private val faceIndex: VectorIndex,
) {
    suspend fun forget(): FaceForgetReport {
        val requeued = ledger.requeueDone(AnalysisDag.DETECT_FACES)
        val deleted = ledger.deleteNodeRows(AnalysisDag.EMBED_FACES)
        blobs.deleteNode(FaceResults.NODE)
        blobs.deleteNode(AnalysisDag.DETECT_FACES)
        faceIndex.forgetAll()
        return FaceForgetReport(requeued, deleted)
    }
}
