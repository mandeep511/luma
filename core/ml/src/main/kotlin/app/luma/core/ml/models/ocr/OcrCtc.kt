package app.luma.core.ml.models.ocr

/**
 * Greedy CTC for PP-OCRv6: argmax every timestep (padding included), collapse adjacent repeats,
 * drop the blank id 0, concatenate dictionary tokens. Spaces are kept and nothing is trimmed.
 * Confidence is the mean probability of the emitted tokens (null when nothing was emitted, which
 * is "undefined", not zero).
 *
 * Pure and allocation-light enough for a Post quantum; no inference here.
 */
object OcrCtc {
    class Result(val text: String, val confidence: Float?, val tokens: IntArray) {
        val isEmpty: Boolean
            get() = tokens.isEmpty()
    }

    fun decode(
        probabilities: FloatArray,
        steps: Int,
        classes: Int,
        vocabulary: List<String>,
    ): Result {
        require(steps > 0 && classes > 0) { "empty recognizer output" }
        require(probabilities.size == steps * classes) { "recognizer output shape" }
        require(vocabulary.size == classes) {
            "vocabulary has ${vocabulary.size} tokens but the model has $classes classes"
        }
        val tokenList = ArrayList<Int>(minOf(steps, 64))
        var sum = 0.0
        var previous = -1
        for (t in 0 until steps) {
            val base = t * classes
            var best = 0
            var bestProbability = probabilities[base].takeIf { it.isFinite() } ?: 0f
            for (c in 1 until classes) {
                val p = probabilities[base + c]
                if (p.isFinite() && p > bestProbability) {
                    bestProbability = p
                    best = c
                }
            }
            if (best != previous && best != BLANK) {
                tokenList += best
                sum += bestProbability
            }
            previous = best
        }
        val tokens = IntArray(tokenList.size) { tokenList[it] }
        if (tokens.isEmpty()) return Result("", null, tokens)
        val text = StringBuilder(tokens.size)
        for (id in tokens) text.append(vocabulary[id])
        return Result(text.toString(), (sum / tokens.size).toFloat(), tokens)
    }

    private const val BLANK = 0
}
