package app.luma.core.ml.models.ocr

import app.luma.core.model.NormBox
import app.luma.core.model.OcrWord
import kotlin.math.max
import kotlin.math.min

/**
 * Word boxes from the CTC step span of each token. The recognizer emits one distribution per
 * timestep across the *input* width; only [timeScale] = inputWidth / content of that width carries
 * the line (the rest is right padding), so a step maps to `step / steps * timeScale` of the line.
 * The span is then projected through the line's quad, which is what makes it follow rotation and
 * perspective instead of pretending the line is an axis-aligned box.
 *
 * Derived, not native: buckets on the vocabulary's space token, averages token probabilities.
 * Returns no words rather than guessing when the vocabulary has no space or the line is degenerate.
 */
object OcrWordBoxes {
    /** A long line of dense text is bounded; beyond this the overlay falls back to whole lines. */
    const val MAX_WORDS: Int = 64

    /**
     * @param result greedy CTC output with token steps and probabilities
     * @param vocabulary the recognizer's token table (id -> string)
     * @param steps total timesteps in the recognizer output
     * @param timeScale inputWidth / content width; >= 1 when the line is right-padded
     * @param quad the line's quad (TL, TR, BR, BL) in normalized displayed-image coordinates
     */
    fun build(
        result: OcrCtc.Result,
        vocabulary: List<String>,
        steps: Int,
        timeScale: Float,
        quad: FloatArray,
        /** True when the recogniser crop was rotated 90° (a tall line): x runs down the quad. */
        rotated: Boolean = false,
    ): List<OcrWord> {
        if (result.tokens.isEmpty()) return emptyList()
        if (steps <= 0 || quad.size != 8) return emptyList()
        if (!timeScale.isFinite() || timeScale <= 0f) return emptyList()
        val out = ArrayList<OcrWord>(minOf(MAX_WORDS, 16))
        var char = 0
        var startChar = 0
        var endChar = 0
        var startStep = -1
        var endStep = -1
        var sum = 0f
        var count = 0

        fun close() {
            if (startStep >= 0 && count > 0 && out.size < MAX_WORDS) {
                val from = startChar.coerceIn(0, result.text.length)
                val to = endChar.coerceIn(from, result.text.length)
                if (hasLetterOrDigit(result.text, from, to)) {
                    val x0 = fraction(startStep, steps, timeScale)
                    val x1 = fraction(endStep + 1, steps, timeScale)
                    val box = quadBox(quad, x0, x1, rotated)
                    if (box != null) {
                        out += OcrWord(from, to, box, (sum / count).coerceIn(0f, 1f))
                    }
                }
            }
            startStep = -1
            endStep = -1
            count = 0
            sum = 0f
        }

        for (k in result.tokens.indices) {
            val token = vocabulary.getOrNull(result.tokens[k]).orEmpty()
            val tokenStart = char
            char += token.length
            if (token.isBlank()) {
                close()
                startChar = char
                endChar = char
                continue
            }
            if (startStep < 0) {
                startStep = result.tokenSteps[k]
                startChar = tokenStart
            }
            endStep = result.tokenSteps[k]
            endChar = char
            sum += result.tokenProbabilities[k]
            count++
        }
        close()
        return out
    }

    /** Conservative geometry: two nearly coincident steps produce no selectable box. */
    private fun quadBox(quad: FloatArray, x0: Float, x1: Float, rotated: Boolean): NormBox? {
        val a = x0.coerceIn(0f, 1f)
        val b = x1.coerceIn(a, 1f)
        // Quad order is TL, TR, BR, BL. A normal line runs TL→TR along the top and BL→BR along the
        // bottom. A tall line was rotated CCW before recognition, so its time axis runs TL→BL down
        // the left edge and TR→BR down the right.
        val edge0From = 0
        val edge0To = if (rotated) 3 else 1
        val edge1From = if (rotated) 1 else 3
        val edge1To = 2
        val ax0 = lerp(quad[2 * edge0From], quad[2 * edge0To], a)
        val ay0 = lerp(quad[2 * edge0From + 1], quad[2 * edge0To + 1], a)
        val ax1 = lerp(quad[2 * edge0From], quad[2 * edge0To], b)
        val ay1 = lerp(quad[2 * edge0From + 1], quad[2 * edge0To + 1], b)
        val bx0 = lerp(quad[2 * edge1From], quad[2 * edge1To], a)
        val by0 = lerp(quad[2 * edge1From + 1], quad[2 * edge1To + 1], a)
        val bx1 = lerp(quad[2 * edge1From], quad[2 * edge1To], b)
        val by1 = lerp(quad[2 * edge1From + 1], quad[2 * edge1To + 1], b)
        val left = min(min(ax0, ax1), min(bx0, bx1)).coerceIn(0f, 1f)
        val top = min(min(ay0, ay1), min(by0, by1)).coerceIn(0f, 1f)
        val right = max(max(ax0, ax1), max(bx0, bx1)).coerceIn(0f, 1f)
        val bottom = max(max(ay0, ay1), max(by0, by1)).coerceIn(0f, 1f)
        if (right - left < MIN_EXTENT || bottom - top < MIN_EXTENT) return null
        return NormBox(left, top, right, bottom)
    }

    private fun fraction(step: Int, steps: Int, timeScale: Float): Float =
        (step.toFloat() / steps * timeScale).coerceIn(0f, 1f)

    private fun lerp(from: Float, to: Float, t: Float): Float = from + (to - from) * t

    private fun hasLetterOrDigit(text: String, start: Int, end: Int): Boolean {
        var i = start
        while (i < end) {
            val cp = text.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /** ~0.05 % of the frame: below this a box is a rounding artefact, not a word. */
    private const val MIN_EXTENT = 0.0005f
}
