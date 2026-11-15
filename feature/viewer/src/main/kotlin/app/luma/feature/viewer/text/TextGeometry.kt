package app.luma.feature.viewer.text

import androidx.compose.runtime.Immutable
import app.luma.core.model.NormPoint
import app.luma.feature.viewer.details.TextLine
import kotlin.math.abs

/**
 * One selectable token: [start] until [end] in the line's characters and its estimated position
 * across 0..1 of the line box. The position comes from the producer's CTC word box, projected
 * through the line quad; the character range is exact.
 */
@Immutable data class TextWord(val start: Int, val end: Int, val left: Float, val right: Float)

/**
 * Token geometry for one OCR line.
 *
 * [sourced] is the honest distinction: true when the producer stored word boxes (some may have been
 * filtered by confidence), false when the row predates word geometry. A legacy line can still be
 * selected as a whole line; it is never guessed into words.
 */
@Immutable
data class LineWords(val line: Int, val words: List<TextWord>, val sourced: Boolean) {
    val isEmpty: Boolean
        get() = words.isEmpty()

    /** The token containing [x] (0..1 of the box), else the nearest one; -1 when there is none. */
    fun wordAt(x: Float): Int {
        if (words.isEmpty()) return -1
        var best = 0
        var bestDistance = Float.MAX_VALUE
        for (i in words.indices) {
            val w = words[i]
            if (x >= w.left && x <= w.right) return i
            val d = if (x < w.left) w.left - x else x - w.right
            if (d < bestDistance) {
                bestDistance = d
                best = i
            }
        }
        return best
    }
}

/**
 * What a press landed on. [Line] is a legacy row: the line is selectable, its words are not known.
 */
internal sealed interface TextHit {
    data class Word(val ref: WordRef) : TextHit

    data class Line(val line: Int) : TextHit
}

/** Pure text geometry: confidence filtering, hit tests and screen mapping. No measurement here. */
internal object TextGeometry {
    /**
     * Mean token probability below which a word is not a selectable target.
     *
     * The recognizer's token probability is a softmax probability over an 18 710-token vocabulary,
     * not a calibrated score. Below 0.40 the mean is closer to the model's uncertainty than to a
     * committed glyph, and copying it would put text on the clipboard that the producer did not
     * stand behind. A filtered word is left as a gap, never widened into a neighbour.
     */
    const val MIN_WORD_CONFIDENCE = 0.40f

    /** How far outside a line box a long-press still counts as that line, in line heights. */
    const val STRICT_TOLERANCE = 0.6f

    /** A word box narrower than this share of the photo is a rounding artefact, not a word. */
    const val MIN_WORD_EXTENT = 0.001f

    /** How far outside a line box a drag still clamps to it, in box widths. */
    private const val DRAG_X_TOLERANCE = 0.25f

    /** Builds the selectable token list from the stored word boxes, once per line. */
    fun layout(line: TextLine, index: Int): LineWords {
        if (line.words.isEmpty()) return LineWords(index, emptyList(), sourced = false)
        val width = (line.right - line.left).coerceAtLeast(1e-4f)
        val out = ArrayList<TextWord>(line.words.size)
        for (word in line.words) {
            if (!word.confidence.isFinite() || word.confidence < MIN_WORD_CONFIDENCE) continue
            if (word.end <= word.start || word.start < 0 || word.end > line.text.length) continue
            if (word.right - word.left < MIN_WORD_EXTENT) continue
            if (word.bottom - word.top < MIN_WORD_EXTENT) continue
            val left = ((word.left - line.left) / width).coerceIn(0f, 1f)
            val right = ((word.right - line.left) / width).coerceIn(0f, 1f)
            if (right <= left) continue
            out += TextWord(word.start, word.end, left, right)
        }
        // CTC emits tokens in reading order; the supported scripts are left-to-right, so character
        // order and screen order agree and wordAt can scan spans directly.
        out.sortBy { it.start }
        return LineWords(index, out, sourced = true)
    }

    /**
     * What the finger is on. [strict] rejects a press more than a line height away (long-press must
     * land on the words); a drag uses the nearest line instead so it can run past the last line
     * without losing the selection.
     */
    fun hit(
        lines: List<TextLine>,
        words: List<LineWords>,
        x: Float,
        y: Float,
        strict: Boolean,
    ): TextHit? {
        val line = lineAt(lines, x, y, strict) ?: return null
        val lineWords = words.getOrNull(line) ?: return null
        if (!lineWords.sourced) return TextHit.Line(line)
        if (lineWords.isEmpty) return null
        val fraction =
            ((x - lines[line].left) / (lines[line].right - lines[line].left).coerceAtLeast(1e-4f))
                .coerceIn(0f, 1f)
        val word = lineWords.wordAt(fraction)
        if (word < 0) return null
        return TextHit.Word(WordRef(line, word))
    }

    /**
     * The reference a drag extends to: a word when the line has measurable words, the whole line
     * when it predates them, null when the line had words but none passed the confidence gate.
     */
    fun refAt(
        lines: List<TextLine>,
        words: List<LineWords>,
        x: Float,
        y: Float,
    ): WordRef? {
        val line = lineAt(lines, x, y, strict = false) ?: return null
        val lineWords = words.getOrNull(line) ?: return null
        if (!lineWords.sourced) return WordRef(line, 0)
        if (lineWords.isEmpty) return null
        val fraction =
            ((x - lines[line].left) / (lines[line].right - lines[line].left).coerceAtLeast(1e-4f))
                .coerceIn(0f, 1f)
        val word = lineWords.wordAt(fraction)
        if (word < 0) return null
        return WordRef(line, word)
    }

    /** Nearest line index by vertical distance, in reading order (first containing line wins). */
    fun lineAt(lines: List<TextLine>, x: Float, y: Float, strict: Boolean): Int? {
        if (lines.isEmpty()) return null
        var best = -1
        var bestDistance = Float.MAX_VALUE
        for (i in lines.indices) {
            val line = lines[i]
            val width = (line.right - line.left).coerceAtLeast(1e-4f)
            val tolerance = width * DRAG_X_TOLERANCE
            if (x < line.left - tolerance || x > line.right + tolerance) continue
            val distance =
                when {
                    y < line.top -> line.top - y
                    y > line.bottom -> y - line.bottom
                    else -> 0f
                }
            if (distance < bestDistance) {
                bestDistance = distance
                best = i
                if (distance == 0f) break
            }
        }
        if (best < 0) return null
        if (strict && bestDistance > (lines[best].bottom - lines[best].top) * STRICT_TOLERANCE)
            return null
        return best
    }

    /**
     * Screen point to normalized photo point through the same fit + zoom transform the photo and
     * the boxes use. Unlike [app.luma.feature.viewer.zoom.ViewerZoomState.imagePoint] this keeps
     * points outside the photo: a tap in the letterbox must dismiss, not be swallowed.
     */
    fun screenToNorm(
        x: Float,
        y: Float,
        fitLeft: Float,
        fitTop: Float,
        fitWidth: Float,
        fitHeight: Float,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        out: FloatArray,
    ): NormPoint? {
        if (fitWidth <= 0f || fitHeight <= 0f || scale <= 0f) return null
        val centreX = fitLeft + fitWidth / 2f
        val centreY = fitTop + fitHeight / 2f
        out[0] = (x - centreX - offsetX) / (fitWidth * scale) + 0.5f
        out[1] = (y - centreY - offsetY) / (fitHeight * scale) + 0.5f
        return NormPoint(out[0], out[1])
    }

    /** Vertical centre distance; used by tooling and tests to describe a "near line" press. */
    fun centreDistance(line: TextLine, y: Float): Float = abs((line.top + line.bottom) / 2f - y)
}
