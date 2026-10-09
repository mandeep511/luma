package app.luma.feature.search.state

import androidx.compose.runtime.Immutable
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchUnavailable

/**
 * What the coverage line under the field says (first-run.md §9.4, empty-edge-states.md
 * `search_not_ready` / `model_missing`). Built from coarse coverage (at most ~1 Hz), so building
 * it allocates nothing on a hot path.
 */
@Immutable
internal sealed interface CoverageLine {
    /** No library yet (or coverage not reported): the line keeps its slot but reads nothing. */
    data object Unknown : CoverageLine

    /** Visual search still learning: "2,140 of 8,240 photos searchable". */
    data class Learning(val searchable: Int, val total: Int) : CoverageLine {
        val fraction: Float
            get() = if (total <= 0) 0f else (searchable.toFloat() / total).coerceIn(0f, 1f)
    }

    /** "All 8,240 photos searchable". */
    data class Done(val total: Int) : CoverageLine

    /** Describe-to-find is off or missing; dates, places, file names and text still work. */
    data class DescribeUnavailable(val reason: SearchUnavailable) : CoverageLine

    companion object {
        fun of(coverage: SearchCoverage, unavailable: SearchUnavailable?): CoverageLine =
            when {
                unavailable != null -> DescribeUnavailable(unavailable)
                coverage.total <= 0 -> Unknown
                coverage.visualIndexed >= coverage.total -> Done(coverage.total)
                else -> Learning(coverage.visualIndexed.coerceAtLeast(0), coverage.total)
            }
    }
}

