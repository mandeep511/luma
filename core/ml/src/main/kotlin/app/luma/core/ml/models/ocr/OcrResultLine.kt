package app.luma.core.ml.models.ocr

import app.luma.core.model.NormBox
import app.luma.core.model.OcrLine
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

/**
 * One recognized text line: the decoded string (whitespace kept exactly as CTC produced it), the
 * mean CTC confidence, and the quadrilateral in normalized displayed-image coordinates, ordered
 * TL, TR, BR, BL.
 *
 * The transport DTO ([app.luma.core.model.OcrLine]) carries the axis-aligned box only; the quad is
 * kept in the durable store because it is what a real text overlay needs later.
 */
class OcrResultLine(text: String, val confidence: Float, quad: FloatArray) {
    val text: String = text
    val quad: FloatArray

    init {
        require(quad.size == 8) { "quad needs four points" }
        require(quad.all { it.isFinite() }) { "non-finite quad" }
        this.quad = quad.copyOf()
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

    fun toOcrLine(): OcrLine = OcrLine(text, box(), confidence)
}

/**
 * Compact encoding of the per-line store: count, then for every line the UTF-8 text, eight
 * normalized quad values and the confidence. Big-endian `Data*` primitives; the reader is the only
 * consumer and enforces the bounds again.
 */
object OcrResultLines {
    const val MAX_LINE_BYTES: Int = 4 * 1024
    const val MAX_LINES: Int = 512

    fun encode(lines: List<OcrResultLine>): ByteArray {
        val out = ByteArrayOutputStream(64 + lines.size * 96)
        DataOutputStream(out).use { w ->
            w.writeInt(lines.size)
            for (line in lines) {
                val bytes = line.text.toByteArray(StandardCharsets.UTF_8)
                require(bytes.size <= MAX_LINE_BYTES) { "ocr line too long" }
                w.writeInt(bytes.size)
                w.write(bytes)
                for (v in line.quad) w.writeFloat(v)
                w.writeFloat(line.confidence)
            }
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray, count: Int): List<OcrResultLine> {
        if (count <= 0) return emptyList()
        require(count <= MAX_LINES) { "too many ocr lines" }
        DataInputStream(ByteArrayInputStream(bytes)).use { r ->
            val stored = r.readInt()
            require(stored == count) { "ocr line count mismatch" }
            val out = ArrayList<OcrResultLine>(stored)
            repeat(stored) {
                val length = r.readInt()
                require(length in 0..MAX_LINE_BYTES) { "bad ocr line length" }
                val text = ByteArray(length)
                r.readFully(text)
                val quad = FloatArray(8) { r.readFloat() }
                out += OcrResultLine(String(text, StandardCharsets.UTF_8), r.readFloat(), quad)
            }
            return out
        }
    }
}
