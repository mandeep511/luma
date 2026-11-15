package app.luma.feature.viewer.text

import androidx.compose.runtime.Immutable
import app.luma.feature.viewer.details.TextLine
import kotlin.math.max
import kotlin.math.min

/** A word position: an OCR line and a token within it. Comparable in reading order. */
@Immutable
data class WordRef(val line: Int, val word: Int) : Comparable<WordRef> {
    override fun compareTo(other: WordRef): Int =
        if (line != other.line) line.compareTo(other.line) else word.compareTo(other.word)
}

/**
 * How far a selection reaches. Long-press starts at [Word]; a double-tap on the selected words
 * steps to [Line] and then [Block] (a paragraph), and stops there.
 */
enum class TextUnit {
    Word,
    Line,
    Block,
}

/**
 * Contiguous runs of lines that read as one paragraph: close vertically and horizontally aligned.
 * The producer's line order is kept; OCR is expected to emit reading order and this never reorders
 * boxes behind its back.
 */
@Immutable
class TextBlocks
private constructor(
    private val lineBlock: List<Int>,
    private val starts: List<Int>,
    private val ends: List<Int>,
) {
    val size: Int
        get() = lineBlock.size

    fun startOf(line: Int): Int {
        if (size == 0) return 0
        return starts[lineBlock[line.coerceIn(0, lineBlock.lastIndex)]]
    }

    fun endOf(line: Int): Int {
        if (size == 0) return 0
        return ends[lineBlock[line.coerceIn(0, lineBlock.lastIndex)]]
    }

    /** How many paragraphs a line range touches; used for the block selection's readout. */
    fun countIn(range: IntRange): Int {
        if (range.isEmpty() || size == 0) return 0
        val first = blockOf(range.first)
        val last = blockOf(range.last)
        return last - first + 1
    }

    private fun blockOf(line: Int): Int = lineBlock[line.coerceIn(0, lineBlock.lastIndex)]

    companion object {
        val Empty = TextBlocks(emptyList(), emptyList(), emptyList())

        fun of(lines: List<TextLine>): TextBlocks {
            if (lines.isEmpty()) return Empty
            val lineBlock = ArrayList<Int>(lines.size)
            val starts = ArrayList<Int>(4)
            val ends = ArrayList<Int>(4)
            var current = 0
            lineBlock += 0
            starts += 0
            for (i in 1 until lines.size) {
                if (sameParagraph(lines[i - 1], lines[i])) {
                    lineBlock += current
                } else {
                    ends += i - 1
                    current++
                    starts += i
                    lineBlock += current
                }
            }
            ends += lines.lastIndex
            return TextBlocks(lineBlock, starts, ends)
        }

        /** Paragraph spacing is wider than line leading; columns must also overlap. */
        private fun sameParagraph(previous: TextLine, next: TextLine): Boolean {
            val height =
                ((previous.bottom - previous.top) + (next.bottom - next.top)).coerceAtLeast(1e-4f) /
                    2f
            val gap = next.top - previous.bottom
            if (gap > height * 0.9f) return false
            val overlap = min(previous.right, next.right) - max(previous.left, next.left)
            val narrower =
                min(previous.right - previous.left, next.right - next.left).coerceAtLeast(1e-4f)
            return overlap > 0f && overlap >= narrower * 0.25f
        }
    }
}

/** One selected rectangle in normalized photo coordinates, one per selected line. */
@Immutable
data class TextSpan(
    val line: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/**
 * One selection over the committed lines: [anchor] is where the gesture started, [focus] is where
 * it is now. A drag past the anchor is not inverted; everything reads from [start] to [end].
 */
@Immutable
data class TextSelection(val unit: TextUnit, val anchor: WordRef, val focus: WordRef) {
    val start: WordRef
        get() = if (anchor <= focus) anchor else focus

    val end: WordRef
        get() = if (anchor <= focus) focus else anchor

    /** Lines whose boxes the selection covers, in reading order (empty for no lines). */
    fun lineRange(blocks: TextBlocks): IntRange {
        if (blocks.size == 0) return IntRange.EMPTY
        return when (unit) {
            TextUnit.Word,
            TextUnit.Line -> start.line..end.line
            TextUnit.Block -> blocks.startOf(start.line)..blocks.endOf(end.line)
        }
    }

    fun lineCount(blocks: TextBlocks): Int = lineRange(blocks).count()

    /** Selected token count for the word-level readout; 0 for line and block selections. */
    fun wordCount(words: List<LineWords>, blocks: TextBlocks): Int {
        if (unit != TextUnit.Word) return 0
        var count = 0
        for (i in lineRange(blocks)) {
            val size = words.getOrNull(i)?.words?.size ?: 0
            count +=
                when {
                    i == start.line && i == end.line ->
                        (end.word - start.word + 1).coerceIn(0, size)
                    i == start.line -> (size - start.word).coerceAtLeast(0)
                    i == end.line -> (end.word + 1).coerceAtMost(size)
                    else -> size
                }
        }
        return count
    }

    /** True when [ref] belongs to this selection; used to tell a widening tap from a dismiss. */
    fun contains(ref: WordRef, blocks: TextBlocks): Boolean =
        when (unit) {
            TextUnit.Word -> ref in start..end
            TextUnit.Line,
            TextUnit.Block -> ref.line in lineRange(blocks)
        }

    /**
     * The exact committed characters, not a re-joined guess: a word span keeps the original spacing
     * inside the line, whole lines are trimEnd'ed, and lines are joined with "\n".
     */
    fun selectedText(
        lines: List<TextLine>,
        words: List<LineWords>,
        blocks: TextBlocks,
    ): String {
        val range = lineRange(blocks)
        if (range.isEmpty() || lines.isEmpty()) return ""
        if (unit != TextUnit.Word) {
            return range
                .mapNotNull { lines.getOrNull(it)?.text?.trimEnd() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
        }
        val out = StringBuilder()
        for (i in range) {
            val text = lines.getOrNull(i)?.text ?: continue
            val lineWords = words.getOrNull(i)?.words.orEmpty()
            val from =
                if (i == start.line)
                    lineWords.getOrNull(start.word)?.start?.coerceIn(0, text.length) ?: 0
                else 0
            val to =
                if (i == end.line)
                    lineWords.getOrNull(end.word)?.end?.coerceIn(0, text.length) ?: text.length
                else text.length
            val piece =
                if (from == 0 && to >= text.length) text.trimEnd() else text.substring(from, to)
            if (out.isNotEmpty()) out.append('\n')
            out.append(piece)
        }
        return out.toString().trim()
    }

    /**
     * The boxes to draw: full line boxes for line and block selection, and the word's estimated
     * span on the first and last line for word selection (everything between is a whole line).
     */
    fun spans(
        lines: List<TextLine>,
        words: List<LineWords>,
        blocks: TextBlocks,
    ): List<TextSpan> {
        val range = lineRange(blocks)
        if (range.isEmpty()) return emptyList()
        val out = ArrayList<TextSpan>(range.count())
        for (i in range) {
            val line = lines.getOrNull(i) ?: continue
            var left = line.left
            var right = line.right
            if (unit == TextUnit.Word) {
                val lineWords = words.getOrNull(i)?.words.orEmpty()
                val width = line.right - line.left
                if (i == start.line) {
                    lineWords.getOrNull(start.word)?.let { left = line.left + width * it.left }
                }
                if (i == end.line) {
                    lineWords.getOrNull(end.word)?.let { right = line.left + width * it.right }
                }
            }
            out +=
                TextSpan(
                    line = i,
                    left = min(left, right),
                    top = line.top,
                    right = max(left, right),
                    bottom = line.bottom,
                )
        }
        return out
    }

    companion object {
        fun word(ref: WordRef): TextSelection = TextSelection(TextUnit.Word, ref, ref)

        fun all(lines: List<TextLine>): TextSelection {
            if (lines.isEmpty()) return TextSelection(TextUnit.Line, WordRef(0, 0), WordRef(0, 0))
            return TextSelection(TextUnit.Line, WordRef(0, 0), WordRef(lines.lastIndex, 0))
        }
    }
}
