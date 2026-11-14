package app.luma.core.data.search

/**
 * Reranks the full-query candidate set with independent colour and garment signals.
 *
 * Each attribute is normalized against its own best candidate, then **both** ratios must clear
 * [FLOOR_RATIO]. On the owner's library that keeps a real black t-shirt with colour/item ratios
 * 0.92/0.94 and drops a teal t-shirt (0.86/1.00) and a black object (1.00/0.86). Ranking by the
 * minimum ratio rewards images that are strong on every signal instead of one.
 */
internal object AttributeRanker {
    /** Relative band: within 10% of the best candidate for that attribute. */
    internal const val FLOOR_RATIO = 0.90f

    internal data class Ranked(
        val mediaId: Long,
        val score: Float,
        val colourRatio: Float,
        val itemRatio: Float,
    )

    /** Raw cosines for one image. Exposed separately so the band rule is testable without a DB. */
    internal data class Score(
        val mediaId: Long,
        val full: Float,
        val colour: Float,
        val item: Float,
    )

    /**
     * [candidates] is the full-phrase top set. [vectors] must contain each candidate's normalized
     * stored vector; missing entries are skipped. [full], [colour] and [item] are unit query
     * vectors. Returns at most [limit] rows, strongest first.
     */
    internal fun rank(
        candidates: List<ScoredId>,
        vectors: Map<Long, FloatArray>,
        full: FloatArray,
        colour: FloatArray,
        item: FloatArray,
        limit: Int,
    ): List<Ranked> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()
        val scores =
            candidates.mapNotNull { c ->
                val v = vectors[c.mediaId] ?: return@mapNotNull null
                Score(c.mediaId, cosine(full, v), cosine(colour, v), cosine(item, v))
            }
        return rankScores(scores, limit)
    }

    /** Pure band/filter/order step; separate so calibration data can be asserted directly. */
    internal fun rankScores(scores: List<Score>, limit: Int): List<Ranked> {
        if (scores.isEmpty() || limit <= 0) return emptyList()
        val topFull = scores.maxOf { it.full }.coerceAtLeast(1e-3f)
        val topColour = scores.maxOf { it.colour }.coerceAtLeast(1e-3f)
        val topItem = scores.maxOf { it.item }.coerceAtLeast(1e-3f)
        return scores
            .mapNotNull { r ->
                val fullRatio = r.full / topFull
                val colourRatio = r.colour / topColour
                val itemRatio = r.item / topItem
                if (colourRatio < FLOOR_RATIO || itemRatio < FLOOR_RATIO) return@mapNotNull null
                Ranked(
                    mediaId = r.mediaId,
                    score = minOf(fullRatio, colourRatio, itemRatio).coerceIn(0f, 1f),
                    colourRatio = colourRatio,
                    itemRatio = itemRatio,
                )
            }
            .sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.mediaId })
            .take(limit)
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var acc = 0f
        for (i in 0 until n) acc += a[i] * b[i]
        return acc.coerceIn(-1f, 1f)
    }
}
