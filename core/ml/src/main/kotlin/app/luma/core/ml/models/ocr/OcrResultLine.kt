package app.luma.core.ml.models.ocr

import app.luma.core.model.NormBox
import app.luma.core.model.OcrLine
import app.luma.core.model.OcrWord
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

/**
 * One recognized text line: the decoded string (whitespace kept exactly as CTC produced it), the
 * mean CTC confidence, the quadrilateral in normalized displayed-image coordinates, ordered TL, TR,
 * BR, BL, and the derived word boxes inside it (empty when the producer had no usable step span).
 *
 * The transport DTO ([app.luma.core.model.OcrLine]) carries the axis-aligned line box and the word
 * boxes; the quad is kept in the durable store because it is what the word projection uses.
 */
class OcrResultLine(
    text: String,
    val confidence: Float,
    quad: FloatArray,
    words: List<OcrWord> = emptyList(),
) {
    val text: String = text
    val quad: FloatArray
    val words: List<OcrWord>

    init {
        require(quad.size == 8) { "quad needs four points" }
        require(quad.all { it.isFinite() }) { "non-finite quad" }
        require(words.size <= OcrResultLines.MAX_WORDS) { "too many words in a line" }
        this.quad = quad.copyOf()
        this.words = words.toList()
    }

    /** Axis-aligned box clipped to the frame, for [OcrLine] and `TextBlock`. */
    fun box(): NormBox {
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (i in 0 until 4) {
            val x = quad[2 * i].coerceIn(0f, 1f)
            val y = quad[2 * i + 1].coerceIn(0f, 1f)
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
        }
        return NormBox(left, top, right, bottom)
    }

    fun toOcrLine(): OcrLine = OcrLine(text, box(), confidence, words)
}

/**
 * Compact encoding of the per-line store: a format marker, then for every line the UTF-8 text,
 * eight normalized quad values, the confidence and its words (start, end, box, confidence).
 * Big-endian `Data*` primitives; the reader is the only consumer and enforces the bounds again.
 *
 * The marker makes the change additive: a blob written before word boxes has no marker and is read
 * with the old layout (line only), so an existing index keeps working and simply shows no word
 * granularity until those photos are read again. No schema version moves for this.
 */
object OcrResultLines {
    const val MAX_LINE_BYTES: Int = 4 * 1024
    const val MAX_LINES: Int = 512
    const val MAX_WORDS: Int = OcrWordBoxes.MAX_WORDS

    /** Negative so it can never be mistaken for the old leading line count. */
    private const val MAGIC: Int = -2

    fun encode(lines: List<OcrResultLine>): ByteArray {
        val out = ByteArrayOutputStream(64 + lines.size * 128)
        DataOutputStream(out).use { w ->
            w.writeInt(MAGIC)
            w.writeInt(lines.size)
            for (line in lines) {
                val bytes = line.text.toByteArray(StandardCharsets.UTF_8)
                require(bytes.size <= MAX_LINE_BYTES) { "ocr line too long" }
                w.writeInt(bytes.size)
                w.write(bytes)
                for (v in line.quad) w.writeFloat(v)
                w.writeFloat(line.confidence)
                require(line.words.size <= MAX_WORDS) { "too many words in a line" }
                w.writeInt(line.words.size)
                for (word in line.words) {
                    w.writeInt(word.start)
                    w.writeInt(word.end)
                    w.writeFloat(word.box.left)
                    w.writeFloat(word.box.top)
                    w.writeFloat(word.box.right)
                    w.writeFloat(word.box.bottom)
                    w.writeFloat(word.confidence)
                }
            }
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray, count: Int): List<OcrResultLine> {
        if (count <= 0) return emptyList()
        require(count <= MAX_LINES) { "too many ocr lines" }
        DataInputStream(ByteArrayInputStream(bytes)).use { r ->
            val head = r.readInt()
            val stored: Int
            val withWords: Boolean
            if (head == MAGIC) {
                stored = r.readInt()
                withWords = true
            } else {
                stored = head
                withWords = false
            }
            require(stored == count) { "ocr line count mismatch" }
            val out = ArrayList<OcrResultLine>(stored)
            repeat(stored) {
                val length = r.readInt()
                require(length in 0..MAX_LINE_BYTES) { "bad ocr line length" }
                val text = ByteArray(length)
                r.readFully(text)
                val decodedText = String(text, StandardCharsets.UTF_8)
                val quad = FloatArray(8) { r.readFloat() }
                val confidence = r.readFloat()
                val words =
                    if (withWords) {
                        val wordCount = r.readInt()
                        require(wordCount in 0..MAX_WORDS) { "too many words in a line" }
                        val list = ArrayList<OcrWord>(wordCount)
                        repeat(wordCount) {
                            val start = r.readInt()
                            val end = r.readInt()
                            val left = r.readFloat()
                            val top = r.readFloat()
                            val right = r.readFloat()
                            val bottom = r.readFloat()
                            val wordConfidence = r.readFloat()
                            require(
                                start in 0..decodedText.length && end in start..decodedText.length
                            ) {
                                "bad word range"
                            }
                            require(
                                listOf(left, top, right, bottom, wordConfidence).all {
                                    it.isFinite()
                                }
                            ) {
                                "non-finite word"
                            }
                            list +=
                                OcrWord(
                                    start = start,
                                    end = end,
                                    box = NormBox(left, top, right, bottom),
                                    confidence = wordConfidence,
                                )
                        }
                        list
                    } else {
                        emptyList()
                    }
                out += OcrResultLine(decodedText, confidence, quad, words)
            }
            return out
        }
    }
}
