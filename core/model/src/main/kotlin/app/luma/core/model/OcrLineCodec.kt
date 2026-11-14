package app.luma.core.model

/**
 * Compact, lossless encoding of OCR line boxes inside the catalog's `media_text.lines` column.
 *
 * JSON would drag a parser into every details collection and a schema decision into every column;
 * this format is length-prefixed so line text may contain any character (including the delimiters)
 * and decode is a single bounded pass. Empty input means "the producer sent no line geometry"
 * (legacy rows); it never invents boxes.
 *
 * Layout: `n|len:text|left,top,right,bottom,confidence|...` where `n` is the line count and each
 * length is the UTF-16 length of the following text. Decode rejects a malformed tail rather than
 * returning partial geometry.
 */
object OcrLineCodec {
    private const val MAX_LINES = 512
    private const val MAX_TEXT = 1024

    fun encode(lines: List<OcrLine>): String {
        if (lines.isEmpty()) return ""
        val out = StringBuilder(lines.size * 48)
        out.append(lines.size).append('|')
        for (line in lines) {
            val text = line.text.take(MAX_TEXT)
            out.append(text.length).append(':').append(text).append('|')
            out.append(line.box.left).append(',')
            out.append(line.box.top).append(',')
            out.append(line.box.right).append(',')
            out.append(line.box.bottom).append(',')
            out.append(line.confidence).append('|')
        }
        return out.toString()
    }

    fun decode(encoded: String): List<OcrLine> {
        if (encoded.isEmpty()) return emptyList()
        var i = 0
        fun readUntil(delimiter: Char): String? {
            val start = i
            while (i < encoded.length && encoded[i] != delimiter) i++
            if (i >= encoded.length) return null
            val s = encoded.substring(start, i)
            i++ // delimiter
            return s
        }
        val countText = readUntil('|') ?: return emptyList()
        val count = countText.toIntOrNull() ?: return emptyList()
        if (count !in 1..MAX_LINES) return emptyList()
        val lines = ArrayList<OcrLine>(count)
        repeat(count) {
            val lenText = readUntil(':') ?: return emptyList()
            val len = lenText.toIntOrNull() ?: return emptyList()
            if (len !in 0..MAX_TEXT || i + len > encoded.length) return emptyList()
            val text = encoded.substring(i, i + len)
            i += len
            if (i >= encoded.length || encoded[i] != '|') return emptyList()
            i++
            val numbers = readUntil('|') ?: return emptyList()
            val parts = numbers.split(',')
            if (parts.size != 5) return emptyList()
            val values = FloatArray(5)
            for (k in 0 until 5) values[k] = parts[k].toFloatOrNull() ?: return emptyList()
            if (!values.all { it.isFinite() }) return emptyList()
            lines +=
                OcrLine(
                    text = text,
                    box = NormBox(values[0], values[1], values[2], values[3]),
                    confidence = values[4],
                )
        }
        return lines
    }
}
