package app.luma.core.ml.pipeline

import app.luma.core.ml.models.ObjectDetector
import app.luma.core.ml.models.RfDetrNanoDetector
import app.luma.core.ml.models.RfDetrPreprocess
import app.luma.core.ml.models.SlotIds
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.BulkNodeExecutor
import app.luma.core.ml.scheduler.BulkOutcome
import app.luma.core.ml.scheduler.ClaimedItem
import app.luma.core.ml.scheduler.CostModel
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.LaneCost
import app.luma.core.ml.scheduler.NodeKeys
import app.luma.core.ml.scheduler.NodeOutput
import app.luma.core.ml.scheduler.QuantumKind
import app.luma.core.ml.scheduler.QuantumScope
import app.luma.core.ml.scheduler.QuantumSpec
import app.luma.core.ml.scheduler.SkipReasons
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException

private const val DETECT_PRIOR_NANOS = 220_000_000L
private const val DETECT_COST_KEY = "detect.obj.rfdetr.bulk"

/**
 * Per-item failure isolation, as in `BulkExecutors.kt`: one unreadable photo fails alone and
 * cancellation always propagates so the runtime releases its leases.
 */
private inline fun isolate(item: ClaimedItem, block: () -> BulkOutcome): BulkOutcome =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: OutOfMemoryError) {
        FloatPool.clear()
        BulkOutcome.Fail(item.fp, crashAttributed = false, message = "oom")
    } catch (e: Exception) {
        BulkOutcome.Fail(item.fp, crashAttributed = false, message = e.javaClass.simpleName)
    }

private fun detectorDigest(block: (MessageDigest) -> Unit): String {
    val md = MessageDigest.getInstance("SHA-256")
    block(md)
    return NodeKeys.hex(md.digest(), 12)
}

/**
 * `detect.obj` for RF-DETR Nano: **square stretch** to 384 (decode lane, no letterbox padding),
 * ImageNet mean/std NCHW, two-graph invoke, then boxes normalized to the full frame.
 *
 * Differences from [DetectObjectsExecutor] (which stays the YOLO path):
 * - preprocessing is `Tensors.nchw` with ImageNet statistics, not `letterboxRgb01`;
 * - every box maps back by `/ size` instead of undoing a scale-and-pad, because the model saw the
 *   whole frame;
 * - the blob layout is unchanged (`count`, then `x1,y1,x2,y2,score,classId` per box) so the existing
 *   object surface keeps reading it;
 * - the digest is the same 1/50-grid early-cutoff form, so a re-run with unchanged pixels cuts off
 *   downstream work instead of re-indexing.
 *
 * The model must be the RF-DETR graphs ([RfDetrNanoDetector]): a YOLO slot would be fed normalized
 * NCHW and return nonsense, so the constructor rejects a different input side.
 */
class RfDetrObjectsExecutor(
    private val images: ImageSource,
    private val model: ObjectDetector,
    private val blobs: BlobStore,
    private val costs: CostModel,
) : BulkNodeExecutor {
    override val node: String = AnalysisDag.DETECT_OBJECTS

    init {
        check(model.inputSize == RfDetrNanoDetector.INPUT_SIZE) {
            "RfDetrObjectsExecutor needs the 384 RF-DETR graphs, got inputSize=${model.inputSize}"
        }
    }

    override fun predictedNanos(batch: Int): Long =
        costs.p95(DETECT_COST_KEY, DETECT_PRIOR_NANOS) * batch

    override suspend fun run(scope: QuantumScope, items: List<ClaimedItem>): List<BulkOutcome> {
        val lease =
            scope.acquire(SlotIds.Objects)
                ?: return items.map { BulkOutcome.Skip(it.fp, SkipReasons.MODEL_ABSENT) }
        val size = model.inputSize
        val input = FloatPool.take(RfDetrPreprocess.elements(size))
        fun norm(v: Float): Float = (v / size).coerceIn(0f, 1f)
        try {
            return items.map { item ->
                isolate(item) {
                    scope.quantum(
                        QuantumSpec.single(
                            QuantumKind.Decode,
                            Lane.Decode,
                            Priors.DECODE,
                            "decode.detect.rfdetr",
                        )
                    ) {
                        val bitmap = images.decode(item.asset, size)
                        try {
                            RfDetrPreprocess.fillFromBitmap(bitmap, input, size)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    val invoke = costs.p95(DETECT_COST_KEY, DETECT_PRIOR_NANOS)
                    val boxes =
                        scope.quantum(
                            QuantumSpec(
                                QuantumKind.Invoke,
                                listOf(
                                    LaneCost(Lane.CpuBig, invoke),
                                    // The same work on little cores is the admitted fallback when the
                                    // big-core lane is busy; it is a scheduling choice, not a claim.
                                    LaneCost(Lane.CpuLittle, invoke * 3),
                                ),
                                "detect.obj.rfdetr",
                                costKey = DETECT_COST_KEY,
                            )
                        ) {
                            synchronized(model) { model.detect(input) }
                        }
                    blobs.write(node, item.fp) { out ->
                        out.writeInt(boxes.size)
                        for (b in boxes) {
                            out.writeFloat(norm(b.x1))
                            out.writeFloat(norm(b.y1))
                            out.writeFloat(norm(b.x2))
                            out.writeFloat(norm(b.y2))
                            out.writeFloat(b.score)
                            out.writeInt(b.classId)
                        }
                    }
                    // Early-cutoff digest: class set + boxes on a 1/50 grid (~IoU 0.95).
                    val digest = detectorDigest { md ->
                        for (b in
                            boxes.sortedBy { it.classId * 10_000 + (norm(it.x1) * 50).toInt() }) {
                            md.update(b.classId.toByte())
                            md.update((norm(b.x1) * 50).toInt().toByte())
                            md.update((norm(b.y1) * 50).toInt().toByte())
                            md.update((norm(b.x2) * 50).toInt().toByte())
                            md.update((norm(b.y2) * 50).toInt().toByte())
                        }
                    }
                    BulkOutcome.Done(
                        item.fp,
                        NodeOutput(null, digest, mapOf("objects" to boxes.size)),
                    )
                }
            }
        } finally {
            FloatPool.give(input)
            lease.close()
        }
    }
}
