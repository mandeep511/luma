package app.luma.core.ml.models.ocr

import java.nio.charset.StandardCharsets

/**
 * The pinned PP-OCRv6 `characters.json` vocabulary: a JSON array of 18,710 tokens where index 0 is
 * the CTC blank and the last token is a space. The model output columns map 1:1 onto this list, so
 * nothing is prepended or appended here.
 *
 * Parsed by hand (no JSON dependency in `:core:ml`) on the slot's lane thread during a Load
 * quantum, never on the main thread. Handles the standard JSON escapes including surrogate pairs.
 */
object OcrVocabulary {
    fun parse(bytes: ByteArray): List<String> = parse(String(bytes, StandardCharsets.UTF_8))

    fun parse(json: String): List<String> {
        val out = ArrayList<String>(18710)
        var i = 0
        val n = json.length

        fun skipWhitespace() {
            while (i < n && json[i].isWhitespace()) i++
        }

        fun fail(reason: String): Nothing =
            throw IllegalArgumentException("characters.json: $reason (at $i)")

        skipWhitespace()
        if (i >= n || json[i] != '[') fail("expected '['")
        i++
        skipWhitespace()
        if (i < n && json[i] == ']') return out
        while (true) {
            skipWhitespace()
            if (i >= n || json[i] != '"') fail("expected a string token")
            i++
            val token = StringBuilder(4)
            while (true) {
                if (i >= n) fail("unterminated string")
                val c = json[i++]
                if (c == '"') break
                if (c != '\\') {
                    token.append(c)
                    continue
                }
                if (i >= n) fail("trailing escape")
                when (val escape = json[i++]) {
                    '"' -> token.append('"')
                    '\\' -> token.append('\\')
                    '/' -> token.append('/')
                    'b' -> token.append('\b')
                    'f' -> token.append('\u000C')
                    'n' -> token.append('\n')
                    'r' -> token.append('\r')
                    't' -> token.append('\t')
                    'u' -> {
                        if (i + 4 > n) fail("short unicode escape")
                        val code =
                            json.substring(i, i + 4).toIntOrNull(radix = 16)
                                ?: fail("bad unicode escape")
                        token.append(code.toChar())
                        i += 4
                    }
                    else -> fail("bad escape '\\$escape'")
                }
            }
            out += token.toString()
            skipWhitespace()
            if (i >= n) fail("expected ',' or ']'")
            val delimiter = json[i++]
            when (delimiter) {
                ']' -> return out
                ',' -> Unit
                else -> fail("expected ',' or ']'")
            }
        }
    }

    /** Shape check used before opening the recognizer; the card fixes blank first, space last. */
    fun isValid(vocabulary: List<String>): Boolean =
        vocabulary.size > 2 && vocabulary.first() == "blank" && vocabulary.last() == " "
}
