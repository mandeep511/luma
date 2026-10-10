package app.luma.feature.search.state

import app.luma.core.model.PersonId
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.TimeRange

/** Telemetry names follow `search.reformulate[kind]` (empty-edge-states.md §5). */
internal enum class ReformulationKind(val metric: String) {
    DropScope("drop_scope"),
    DropTerm("drop_term"),
    Synonym("synonym"),
    WidenDate("widen_date"),
}

/**
 * One candidate. [subject] is what the chip names: the dropped person id for [DropScope], the new
 * text for [DropTerm]/[Synonym]; [WidenDate] names the original range.
 */
internal data class Reformulation(
    val kind: ReformulationKind,
    val query: SearchQuery,
    val droppedPerson: PersonId? = null,
    val range: TimeRange? = null,
)

/** A candidate that returned something, with its count and best hits (the Closest strip). */
internal data class ReformulationResult(
    val reformulation: Reformulation,
    val count: Int,
    val top: List<SearchHit>,
)

/**
 * Builds the reformulation candidates for an empty result (empty-edge-states.md §5, "Search
 * reformulation rules"), at most four, in order:
 * 1. Drop the narrowest scope chip (place, then date, then person); a widened date (±1 month)
 *    replaces this step when the scope has a date.
 * 2. Drop the least informative term ([informativeness], IDF over the caption vocabulary when
 *    wired; ties drop the earliest term, so "red umbrella" becomes "umbrella").
 * 3. One synonym or hypernym from [lexicon].
 *
 * "Switch modality to exact text/OCR" (rule 4) needs a modality on `SearchQuery`; TODO(contract).
 * Pure and allocation-light; called once per empty `Final`.
 */
internal class Reformulator(
    private val informativeness: (String) -> Float = { 0f },
    private val lexicon: (String) -> String? = DefaultLexicon::lookup,
) {
    fun candidates(query: SearchQuery): List<Reformulation> {
        val out = ArrayList<Reformulation>(MAX)
        val scope = query.scope
        val time = scope.time
        if (time != null) {
            val widened =
                TimeRange(time.fromMillis?.minus(MONTH_MILLIS), time.toMillis?.plus(MONTH_MILLIS))
            out +=
                Reformulation(
                    ReformulationKind.WidenDate,
                    query.copy(scope = scope.copy(time = widened)),
                    range = time,
                )
        } else if (scope.people.isNotEmpty()) {
            val dropped = scope.people.last()
            out +=
                Reformulation(
                    ReformulationKind.DropScope,
                    query.copy(scope = scope.copy(people = scope.people - dropped)),
                    droppedPerson = dropped,
                )
        }
        val text = query.text?.trim().orEmpty()
        if (text.isNotEmpty()) {
            val words = text.split(WHITESPACE).filter { it.isNotEmpty() }
            val content = words.indices.filter { words[it].lowercase() !in STOPWORDS }
            if (content.size >= 2) {
                var drop = content.first()
                var least = informativeness(words[drop].lowercase())
                for (i in content) {
                    val w = informativeness(words[i].lowercase())
                    if (w < least) {
                        least = w
                        drop = i
                    }
                }
                val dropped = words.filterIndexed { i, _ -> i != drop }.joinToString(" ")
                out += Reformulation(ReformulationKind.DropTerm, query.copy(text = dropped))
            }
            for (i in content.asReversed()) {
                val synonym = lexicon(words[i].lowercase()) ?: continue
                val replaced =
                    words.mapIndexed { j, w -> if (j == i) synonym else w }.joinToString(" ")
                out += Reformulation(ReformulationKind.Synonym, query.copy(text = replaced))
                break
            }
        }
        // Removing the only scope chip must not turn Search into an unfiltered library query.
        return out.filterNot { it.query.isEmpty && it.query.scope == SearchScope() }
            .distinctBy { it.query }
            .take(MAX)
    }

    companion object {
        const val MAX = 4
        const val MONTH_MILLIS = 30L * 24 * 60 * 60 * 1000
        private val WHITESPACE = Regex("\\s+")
        private val STOPWORDS =
            setOf(
                "a",
                "an",
                "the",
                "in",
                "at",
                "on",
                "of",
                "with",
                "and",
                "or",
                "for",
                "to",
                "from",
                "my",
                "our",
                "is",
                "by",
                "near",
            )
    }
}

/**
 * Starter on-device lexicon until the caption-vocabulary lexicon ships with the model pack.
 *
 * TODO(ml): replace with the pack's synonym/hypernym table.
 */
internal object DefaultLexicon {
    private val table =
        mapOf(
            "umbrella" to "parasol",
            "beach" to "seaside",
            "sea" to "ocean",
            "ocean" to "sea",
            "car" to "vehicle",
            "dog" to "puppy",
            "puppy" to "dog",
            "cat" to "kitten",
            "kid" to "child",
            "kids" to "children",
            "food" to "meal",
            "dinner" to "meal",
            "sunset" to "dusk",
            "receipt" to "invoice",
            "invoice" to "receipt",
            "mountain" to "hill",
            "shirt" to "top",
            "jacket" to "coat",
            "party" to "celebration",
            "forest" to "woods",
        )

    fun lookup(word: String): String? = table[word]
}
