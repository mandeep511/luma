package app.luma.core.ml.pipeline

import android.graphics.Bitmap
import app.luma.core.ml.models.OcrTextDetector
import app.luma.core.ml.models.OcrTextRecognizer
import app.luma.core.ml.models.ocr.DbParams
import app.luma.core.ml.models.ocr.DbPostProcess
import app.luma.core.ml.models.ocr.OcrCtc
import app.luma.core.ml.models.ocr.OcrGeometry
import app.luma.core.ml.models.ocr.OcrPreprocess
import app.luma.core.ml.models.ocr.OcrQuad
import app.luma.core.ml.models.ocr.OcrResultLine
import app.luma.core.ml.models.ocr.OcrWordBoxes
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.QuantumKind
import app.luma.core.ml.scheduler.QuantumScope
import app.luma.core.ml.scheduler.QuantumSpec

/**
 * Text-in-photos pipeline shared by the bulk `ocr.latin` node and the interactive `MlTask.Ocr`:
 * letterbox square 640 -> DB detection -> reading-order polygons -> min-area-rect perspective crops
 * -> recognition at 48 x 320 -> greedy CTC -> newline-joined searchable text.
 *
 * Every step is a quantum on its calibrated lane (preprocess/crop on Decode, detector on CpuBig,
 * recognition on CpuLittle, DB/CTC on CpuLittle) so the conductor can admit, cap and trace them
 * like any other model work. Pure geometry and CTC live in `models/ocr`; this class only moves
 * buffers and owns the model invocations.
 *
 * Truth states: the slots must already be leased by the caller. This class never checks disk
 * presence itself and never persists anything; the executors own both.
 */
class OcrEngine(
    private val detector: OcrTextDetector,
    private val recognizer: OcrTextRecognizer,
    private val params: DbParams = DbParams(),
    private val maxLines: Int = MAX_LINES,
) {
    /** [lines] are in reading order; [text] is those lines joined by newlines, untrimmed. */
    class Result(val lines: List<OcrResultLine>, val text: String)

    suspend fun run(scope: QuantumScope, bitmap: Bitmap): Result {
        val side = detector.inputSize
        val pass = detectPass(scope, bitmap, side)
        val quads =
            scope.quantum(
                QuantumSpec.single(
                    QuantumKind.Post,
                    Lane.CpuLittle,
                    Priors.OCR_POST,
                    "ocr.db",
                )
            ) {
                DbPostProcess.detect(pass.probabilities, side, side, params)
            }
        val ordered = OcrGeometry.sortReadingOrder(quads).take(maxLines)
        if (ordered.isEmpty()) return Result(emptyList(), "")
        val lines = ArrayList<OcrResultLine>(ordered.size)
        val inputSize = 3 * recognizer.inputHeight * recognizer.inputWidth
        withOcrBatches(ordered.size, inputSize) { start, count, buffers ->
            val crops =
                scope.quantum(
                    QuantumSpec.single(
                        QuantumKind.Decode,
                        Lane.Decode,
                        Priors.OCR_CROP * count,
                        "ocr.crop",
                    )
                ) {
                    buildList {
                        for (i in 0 until count) {
                            lineCrop(pass, ordered[start + i], buffers[i])?.let { add(it) }
                        }
                    }
                }
            for (crop in crops) {
                val recognition =
                    scope.quantum(
                        QuantumSpec.single(
                            QuantumKind.Invoke,
                            Lane.CpuLittle,
                            Priors.OCR_REC,
                            "ocr.rec",
                            costKey = "ocr.rec",
                        )
                    ) {
                        synchronized(recognizer) { recognizer.recognize(crop.input) }
                    }
                val ctc =
                    OcrCtc.decode(
                        recognition.probabilities,
                        recognition.steps,
                        recognition.classes,
                        recognizer.vocabulary,
                    )
                // Keep spaces and punctuation exactly as decoded; drop only lines with no tokens.
                if (ctc.text.isNotBlank()) {
                    val words =
                        OcrWordBoxes.build(
                            result = ctc,
                            vocabulary = recognizer.vocabulary,
                            steps = recognition.steps,
                            timeScale = crop.timeScale,
                            quad = crop.quad,
                            rotated = crop.rotated,
                        )
                    lines += OcrResultLine(ctc.text, ctc.confidence ?: 0f, crop.quad, words)
                }
            }
        }
        return Result(lines, lines.joinToString("\n") { it.text })
    }

    private class DetPass(
        val probabilities: FloatArray,
        val mapping: OcrPreprocess.Mapping,
        val pixels: IntArray,
        val width: Int,
        val height: Int,
    )

    private suspend fun detectPass(scope: QuantumScope, bitmap: Bitmap, side: Int): DetPass {
        val input = FloatPool.take(3 * side * side)
        try {
            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            val mapping =
                scope.quantum(
                    QuantumSpec.single(
                        QuantumKind.Preprocess,
                        Lane.Decode,
                        Priors.OCR_PRE,
                        "ocr.pre",
                    )
                ) {
                    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                    OcrPreprocess.detInput(pixels, width, height, side, input)
                }
            val probabilities =
                scope.quantum(
                    QuantumSpec.single(
                        QuantumKind.Invoke,
                        Lane.CpuBig,
                        Priors.OCR_DET,
                        "ocr.det",
                        costKey = "ocr.det",
                    )
                ) {
                    synchronized(detector) { detector.detect(input) }
                }
            return DetPass(probabilities, mapping, pixels, width, height)
        } finally {
            FloatPool.give(input)
        }
    }

    private class Crop(
        val input: FloatArray,
        val quad: FloatArray,
        val timeScale: Float,
        val rotated: Boolean,
    )

    /** Map one detection to bitmap pixels, re-fit its min-area rect, warp and normalize it. */
    private fun lineCrop(pass: DetPass, quad: OcrQuad, input: FloatArray): Crop? {
        val points = FloatArray(8)
        for (i in 0 until 4) {
            points[2 * i] = pass.mapping.normX(quad.x(i)) * pass.width
            points[2 * i + 1] = pass.mapping.normY(quad.y(i)) * pass.height
        }
        val ordered = OcrGeometry.orderQuad(points)
        val size = OcrGeometry.cropSize(ordered) ?: return null
        if (size.width < OcrGeometry.MIN_CROP_SIDE || size.height < OcrGeometry.MIN_CROP_SIDE) {
            return null
        }
        val normalized = FloatArray(8)
        for (i in 0 until 4) {
            normalized[2 * i] = (ordered[2 * i] / pass.width).coerceIn(0f, 1f)
            normalized[2 * i + 1] = (ordered[2 * i + 1] / pass.height).coerceIn(0f, 1f)
        }
        val crop =
            OcrPreprocess.warpQuad(
                pass.pixels,
                pass.width,
                pass.height,
                ordered,
                size.width,
                size.height,
            )
        val upright = if (size.rotateCcw) OcrPreprocess.rotateCcw(crop) else crop
        val recHeight = recognizer.inputHeight
        val recWidth = recognizer.inputWidth
        // Width choice: the narrowest exported head that covers the line at height 48. Only the
        // 320 head is pinned today, so a wider line is compressed rather than dropped (noted in
        // the executor's report; rec_640/rec_960 are drop-in heads later).
        val natural = OcrGeometry.naturalRecWidth(upright.width, upright.height, recHeight)
        val head = OcrGeometry.chooseRecWidth(natural, listOf(recWidth))
        val content = minOf(natural, head.width)
        OcrPreprocess.recInput(
            upright.argb,
            upright.width,
            upright.height,
            content,
            recWidth,
            recHeight,
            input,
        )
        return Crop(input, normalized, recWidth.toFloat() / content, size.rotateCcw)
    }

    companion object {
        /** Safety cap per image; the reading order makes the cut the least surprising one. */
        const val MAX_LINES: Int = 64
    }
}

/** A page owns at most one pool bucket. No crop escapes its batch or survives cancellation. */
internal inline fun withOcrBatches(
    lines: Int,
    inputSize: Int,
    consume: (start: Int, count: Int, buffers: List<FloatArray>) -> Unit,
) {
    if (lines <= 0) return
    val batch = minOf(lines, 4)
    val buffers = ArrayList<FloatArray>(batch)
    try {
        repeat(batch) { buffers.add(FloatPool.take(inputSize)) }
        for (start in 0 until lines step batch) {
            consume(start, minOf(batch, lines - start), buffers)
        }
    } finally {
        for (input in buffers) FloatPool.give(input)
    }
}
