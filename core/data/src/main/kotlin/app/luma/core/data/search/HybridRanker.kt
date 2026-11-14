package app.luma.core.data.search

import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit

/**
 * Per-source trust in a lexical hit. Paths are deliberately last: a folder called `Camera` must
 * never outrank an OCR or file-name match.
 */
internal enum class LexicalSource(val weight: Float, val priority: Int) {
    Name(1.00f, 0),
    /** OCR on a photo the catalog has labelled a document. */
    OcrDocument(1.00f, 1),
    Ocr(0.90f, 2),
    Metadata(0.80f, 3),
    Path(0.35f, 4),
    Semantic(0.80f, 5),
}

internal enum class MatchKind(val factor: Float) {
    Exact(1.00f),
    Prefix(0.85f),
    Fuzzy(0.60f),
}

/** One ranked source list. [coverage] is the matched-query-token fraction per row. */
internal data class SourceList(
    val source: LexicalSource,
    val kind: MatchKind,
    val hits: List<SearchHit>,
    val coverage: List<Float> = List(hits.size) { 1f },
)

/**
 * Weighted reciprocal-rank fusion (RRF) over incomparable lexical and semantic scores.
 *
 * `score = Σ weight(source) * kindFactor / (K + rank)`, multiplied by
 * `0.5 + 0.5 * tokenCoverage` so a hit matching more query tokens wins. Exact lexical hits get a
 * small additive boost, never a raw-score sum. Final order is score desc, media id asc, which keeps
 * pagination and the viewer snapshot stable.
 */
internal object HybridRanker {
    private const val RRF_K = 60f
    private const val EXACT_BOOST = 0.0005f

    internal fun fuse(
        lexical: List<SourceList>,
        semantic: List<SearchHit>,
        limit: Int,
    ): List<SearchHit> {
        if (limit <= 0) return emptyList()
        val accumulated = LinkedHashMap<Long, Accumulated>()
        for (list in lexical) add(accumulated, list, semantic = false)
        if (semantic.isNotEmpty()) {
            add(
                accumulated,
                SourceList(LexicalSource.Semantic, MatchKind.Exact, semantic),
                semantic = true,
            )
        }
        return accumulated.values
            .map {
                it.prototype.copy(
                    score = it.score,
                    evidence = it.evidence.toList(),
                )
            }
            .filter { it.evidence.isNotEmpty() }
            .sortedWith(compareByDescending<SearchHit> { it.score }.thenBy { it.mediaId.value })
            .take(limit)
    }

    private fun add(
        accumulated: LinkedHashMap<Long, Accumulated>,
        list: SourceList,
        semantic: Boolean,
    ) {
        val weight = list.source.weight * list.kind.factor
        list.hits.forEachIndexed { rank, hit ->
            val acc = accumulated.getOrPut(hit.mediaId.value) { Accumulated(hit) }
            for (e in hit.evidence) acc.evidence.add(e)
            val coverage = list.coverage.getOrElse(rank) { 1f }.coerceIn(0f, 1f)
            var score = weight / (RRF_K + rank + 1) * (0.5f + 0.5f * coverage)
            if (!semantic && list.kind == MatchKind.Exact) score += EXACT_BOOST * weight
            acc.score += score
        }
    }

    private class Accumulated(val prototype: SearchHit) {
        val evidence = LinkedHashSet<SearchEvidence>(prototype.evidence)
        var score: Float = 0f
    }
}
