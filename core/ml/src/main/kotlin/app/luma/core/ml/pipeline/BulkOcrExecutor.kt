package app.luma.core.ml.pipeline

import app.luma.core.ml.ledger.OcrResultStore
import app.luma.core.ml.models.OcrProducer
import app.luma.core.ml.models.OcrTextDetector
import app.luma.core.ml.models.OcrTextRecognizer
import app.luma.core.ml.models.SlotIds
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.BulkNodeExecutor
import app.luma.core.ml.scheduler.BulkOutcome
import app.luma.core.ml.scheduler.ClaimedItem
import app.luma.core.ml.scheduler.CostModel
import app.luma.core.ml.scheduler.CpuStages
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.NodeOutput
import app.luma.core.ml.scheduler.QuantumKind
import app.luma.core.ml.scheduler.QuantumScope
import app.luma.core.ml.scheduler.QuantumSpec
import app.luma.core.ml.scheduler.SkipReasons
import java.nio.charset.StandardCharsets

/**
 * `ocr.latin`: photos the Visual pass judged texty -> PP-OCRv6 detection + recognition -> durable
 * per-asset OCR rows in the `:ml` database and a committed ledger row.
 *
 * Contract with the runtime:
 * - both engine slots are leased before any decode; if either weights file is absent the whole
 *   batch is skipped with [SkipReasons.MODEL_ABSENT] (re-armed by `rearmSkippedWork` when the text
 *   pack verifies). The pack-gate slot is what puts this node in the DAG at all.
 * - results are written before returning, so the ledger commit that follows is the publication
 *   boundary: rows that never got a commit are invisible to [app.luma.core.ml.ledger.OcrResultStore.page].
 * - a completed analysis with no text still writes a row (empty text, zero lines). "Done" with no
 *   text is a real result; a skip is not.
 *
 * The combined text and the producer version ([OcrProducer.PP_OCRV6_SMALL]) are persisted with the
 * lines; the version is also part of the node key, so a new pin re-analyses instead of mixing.
 */
class BulkOcrExecutor(
    private val images: ImageSource,
    private val detector: OcrTextDetector,
    private val recognizer: OcrTextRecognizer,
    private val results: OcrResultStore,
    private val costs: CostModel,
) : BulkNodeExecutor {
    override val node: String = AnalysisDag.OCR_LATIN

    private val engine = OcrEngine(detector, recognizer)

    override fun predictedNanos(batch: Int): Long =
        costs.p95(
            "ocr.latin.bulk",
            Priors.OCR_PRE + Priors.OCR_DET + Priors.OCR_POST + Priors.OCR_REC * 8,
        ) * batch

    override suspend fun run(scope: QuantumScope, items: List<ClaimedItem>): List<BulkOutcome> {
        val detectorLease =
            scope.acquire(SlotIds.OcrDet)
                ?: return items.map { BulkOutcome.Skip(it.fp, SkipReasons.MODEL_ABSENT) }
        try {
            val recognizerLease =
                scope.acquire(SlotIds.OcrRec)
                    ?: return items.map { BulkOutcome.Skip(it.fp, SkipReasons.MODEL_ABSENT) }
            try {
                return items.map { item ->
                    outcome(item) {
                        val itemStart = System.nanoTime()
                        val decodeStart = System.nanoTime()
                        val bitmap =
                            scope.quantum(
                                QuantumSpec.single(
                                    QuantumKind.Decode,
                                    Lane.Decode,
                                    Priors.DECODE * 2,
                                    "decode.ocr",
                                )
                            ) {
                                images.decode(item.asset, MAX_SIDE)
                            }
                        CpuStages.record("ocr.latin.decode", System.nanoTime() - decodeStart)
                        val result =
                            try {
                                val ocrStart = System.nanoTime()
                                engine.run(scope, bitmap).also {
                                    CpuStages.record(
                                        "ocr.latin.engine",
                                        System.nanoTime() - ocrStart,
                                    )
                                }
                            } finally {
                                bitmap.recycle()
                            }
                        val persistStart = System.nanoTime()
                        results.record(
                            assetIds = item.assetIds,
                            fp = item.fp,
                            node = node,
                            nodeKey = item.nodeKey,
                            version = OcrProducer.PP_OCRV6_SMALL,
                            text = result.text,
                            lines = result.lines,
                        )
                        val digest = digestOf { md ->
                            md.update(result.text.toByteArray(StandardCharsets.UTF_8))
                            for (line in result.lines) {
                                for (v in line.quad) md.update((v * 8192f).toInt().toByte())
                            }
                        }
                        CpuStages.record("ocr.latin.persist", System.nanoTime() - persistStart)
                        CpuStages.record("ocr.latin.item", System.nanoTime() - itemStart)
                        BulkOutcome.Done(
                            item.fp,
                            NodeOutput(
                                payloadRef = null,
                                digest = digest,
                                facts =
                                    mapOf(
                                        "lines" to result.lines.size,
                                        "chars" to result.text.length,
                                    ),
                            ),
                        )
                    }
                }
            } finally {
                recognizerLease.close()
            }
        } finally {
            detectorLease.close()
        }
    }

    private companion object {
        /** Text is small; decode at most this side so a 50 MP photo cannot blow the heap. */
        const val MAX_SIDE = 1280
    }
}
