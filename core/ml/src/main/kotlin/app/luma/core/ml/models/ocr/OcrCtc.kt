package app.luma.core.ml.models.ocr

/**
 * Greedy CTC for PP-OCRv6: argmax every timestep (padding included), collapse adjacent repeats,
 * drop the blank id 0, concatenate dictionary tokens. Spaces are kept and nothing is trimmed.
 * Confidence is the mean probability of the emitted tokens (null when nothing was emitted, which is
 * "undefined", not zero).
 *
 * Besides the text, every emitted token keeps the timestep and probability that produced it. That
 * is all a word box needs: bucket the tokens on the space token, map the step span through the
 * line's quad, and average the probabilities. It is derived geometry, not a detector word box.
 *
 * Pure and allocation-light enough for a Post quantum; no inference here.
 */
object OcrCtc {
    class Result(
        val text: String,
        val confidence: Float?,
        val tokens: IntArray,
        /** Timestep of each emitted token, parallel to [tokens]. */
        val tokenSteps: IntArray,
        /** Probability of each emitted token, parallel to [tokens]. */
        val tokenProbabilities: FloatArray,
    ) {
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
        val stepList = ArrayList<Int>(minOf(steps, 64))
        val probabilityList = ArrayList<Float>(minOf(steps, 64))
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
                stepList += t
                probabilityList += bestProbability
                sum += bestProbability
            }
            previous = best
        }
        val tokens = IntArray(tokenList.size) { tokenList[it] }
        if (tokens.isEmpty()) {
            return Result("", null, tokens, IntArray(0), FloatArray(0))
        }
        val text = StringBuilder(tokens.size)
        for (id in tokens) text.append(vocabulary[id])
        return Result(
            text = text.toString(),
            confidence = (sum / tokens.size).toFloat(),
            tokens = tokens,
            tokenSteps = IntArray(tokenList.size) { stepList[it] },
            tokenProbabilities = FloatArray(tokenList.size) { probabilityList[it] },
        )
    }

    private const val BLANK = 0
}
