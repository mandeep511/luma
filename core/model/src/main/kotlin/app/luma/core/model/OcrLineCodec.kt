package app.luma.core.model

/**
 * Compact, lossless encoding of OCR line boxes inside the catalog's `media_text.lines` column.
 *
 * JSON would drag a parser into every details collection and a schema decision into every column;
 * this format is length-prefixed so line text may contain any character (including the delimiters)
 * and decode is a single bounded pass. Empty input means "the producer sent no line geometry"
 * (legacy rows); it never invents boxes.
 *
 * Current layout, marked so older rows stay readable: `v2|n|` then per line
 * `len:text|left,top,right,bottom,confidence|wordCount|` and per word
 * `start,end,left,top,right,bottom,confidence|`. Text-free input begins with the old
 * `n|len:text|box|...` shape and decodes with no word geometry. Decode rejects a malformed tail
 * rather than returning partial geometry.
 */
object OcrLineCodec {
    private const val PREFIX = "v2|"
    private const val MAX_LINES = 512
    private const val MAX_TEXT = 1024
    private const val MAX_WORDS = 64

    fun encode(lines: List<OcrLine>): String {
        if (lines.isEmpty()) return ""
        val out = StringBuilder(lines.size * 64)
        out.append(PREFIX).append(lines.size).append('|')
        for (line in lines) {
            val text = line.text.take(MAX_TEXT)
            out.append(text.length).append(':').append(text).append('|')
            out.append(line.box.left).append(',')
            out.append(line.box.top).append(',')
            out.append(line.box.right).append(',')
            out.append(line.box.bottom).append(',')
            out.append(line.confidence).append('|')
            val words = line.words.take(MAX_WORDS)
            out.append(words.size).append('|')
            for (word in words) {
                out.append(word.start).append(',')
                out.append(word.end).append(',')
                out.append(word.box.left).append(',')
                out.append(word.box.top).append(',')
                out.append(word.box.right).append(',')
                out.append(word.box.bottom).append(',')
                out.append(word.confidence).append('|')
            }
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

        val versioned = encoded.startsWith(PREFIX)
        if (versioned) i = PREFIX.length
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
            val words =
                if (versioned) {
                    val wordCountText = readUntil('|') ?: return emptyList()
                    val wordCount = wordCountText.toIntOrNull() ?: return emptyList()
                    if (wordCount !in 0..MAX_WORDS) return emptyList()
                    val list = ArrayList<OcrWord>(wordCount)
                    repeat(wordCount) {
                        val raw = readUntil('|') ?: return emptyList()
                        val w = raw.split(',')
                        if (w.size != 7) return emptyList()
                        val start = w[0].toIntOrNull() ?: return emptyList()
                        val end = w[1].toIntOrNull() ?: return emptyList()
                        if (start !in 0..text.length || end !in start..text.length)
                            return emptyList()
                        val box = FloatArray(4)
                        for (k in 0 until 4) box[k] = w[2 + k].toFloatOrNull() ?: return emptyList()
                        val confidence = w[6].toFloatOrNull() ?: return emptyList()
                        if (!box.all { it.isFinite() } || !confidence.isFinite()) return emptyList()
                        list +=
                            OcrWord(
                                start = start,
                                end = end,
                                box = NormBox(box[0], box[1], box[2], box[3]),
                                confidence = confidence,
                            )
                    }
                    list
                } else {
                    emptyList()
                }
            lines +=
                OcrLine(text, NormBox(values[0], values[1], values[2], values[3]), values[4], words)
        }
        return lines
    }
}
