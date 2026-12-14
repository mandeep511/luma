package app.luma.feature.search.state

import androidx.compose.runtime.Immutable
import app.luma.core.model.IndexSpace
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchModelState
import app.luma.core.model.SearchSpaceCoverage
import app.luma.core.model.SearchUnavailable

/**
 * What the coverage line under the field says (first-run.md §9.4, empty-edge-states.md
 * `search_not_ready` / `model_missing`). Built from coarse coverage (at most ~1 Hz), so building it
 * allocates nothing on a hot path.
 *
 * The line reads Visual space truth only. It never claims a skipped photo is searchable, and a
 * verified model with no committed vectors yet says "queued" instead of looking broken or done.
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

    /** Model verified on this phone, work queued, nothing committed yet: "%1$s queued". */
    data class Queued(val queued: Int, val total: Int) : CoverageLine

    /** Describe-to-find is off or missing; dates, places, file names and text still work. */
    data class DescribeUnavailable(val reason: SearchUnavailable) : CoverageLine

    companion object {
        fun of(coverage: SearchCoverage, unavailable: SearchUnavailable?): CoverageLine {
            val visual = coverage.space(IndexSpace.Visual)
            // Contention is not a state of the corpus. A query that shared the encoder with an
            // indexing batch still ranked every photo that is embedded, so the line reports how
            // much
            // was searched instead of a wall ("Visual search is busy. Showing exact matches now").
            // Only a genuine unavailable state keeps its own language.
            val reason =
                when (unavailable) {
                    null,
                    SearchUnavailable.RuntimeBusy -> null
                    else -> unavailable
                }
                    ?: when {
                        !visual.consented -> SearchUnavailable.IndexNotStarted
                        visual.model == SearchModelState.Missing && visual.indexed == 0 ->
                            SearchUnavailable.ModelMissing
                        else -> null
                    }
            return when {
                reason != null -> DescribeUnavailable(reason)
                coverage.total <= 0 -> Unknown
                visual.indexed >= coverage.total -> Done(coverage.total)
                visual.indexed == 0 &&
                    visual.queued > 0 &&
                    visual.model == SearchModelState.OnDisk -> Queued(visual.queued, coverage.total)
                else -> Learning(visual.indexed, coverage.total)
            }
        }
    }
}

/**
 * What the end of the results grid may honestly say. Semantic results only ever come from committed
 * image vectors, so a partial index means the list is bounded by [partial], never by the library: a
 * query can look "exhausted" after a few tiles when 97% of the photos were never embedded.
 */
@Immutable
internal sealed interface ResultsEnd {
    /** Nothing to say: the results are literal/metadata hits, or readiness is unknown. */
    data object None : ResultsEnd

    /** Every searchable photo was considered; the list ended on relevance, not on coverage. */
    data object Complete : ResultsEnd

    /** The semantic list came from [searchable] of [total] photos. */
    data class Partial(val searchable: Int, val total: Int) : ResultsEnd
}

/**
 * [line] is the same Visual-only coverage the status slot shows. A semantic list under a partial
 * index must say so at its end; a literal list has no coverage claim to make.
 */
internal fun resultsEnd(line: CoverageLine, hasVisualResults: Boolean): ResultsEnd =
    if (!hasVisualResults) ResultsEnd.None
    else
        when (line) {
            is CoverageLine.Learning -> ResultsEnd.Partial(line.searchable, line.total)
            is CoverageLine.Done -> ResultsEnd.Complete
            else -> ResultsEnd.None
        }

/** The three spaces the Coverage sheet shows, in display order. */
@Immutable
internal enum class CoverageSpace {
    Visual,
    Text,
    People,
}

/**
 * What each Coverage row actually counts, in the row's own words. People counts photos with
 * committed face rows and Text counts photos with committed text rows - both are current evidence,
 * so a deletion is visible immediately and neither is ever phrased as scanning history ("checked"),
 * which the ML ledger would let survive a deletion. Only Visual commits a searchable image vector,
 * so only its number may be called photos understood/searchable.
 */
@Immutable
internal enum class CoverageMeasure {
    PhotosSearchable,
    PhotosWithText,
    PhotosWithFaces,
}

internal fun coverageMeasure(space: CoverageSpace): CoverageMeasure =
    when (space) {
        CoverageSpace.Visual -> CoverageMeasure.PhotosSearchable
        CoverageSpace.Text -> CoverageMeasure.PhotosWithText
        CoverageSpace.People -> CoverageMeasure.PhotosWithFaces
    }

/**
 * Honest per-space state. [Queued] and [Indexing] carry real durable queue depth; [Complete] means
 * every visible photo has a committed result; [Resolved] means the rest needed no result (for
 * example photos with no text) - it is never phrased as "understood". [indexed] is live catalog
 * evidence: it falls when derived data is deleted, which is exactly what the user did.
 */
@Immutable
internal sealed interface CoverageRowState {
    /** Nothing to do and nothing done yet (e.g. waiting for the first pass). */
    data object Waiting : CoverageRowState

    /** No executor for this space on this build. */
    data object NotSupported : CoverageRowState

    /** The user has not allowed this space (People without face grouping). */
    data object ConsentOff : CoverageRowState

    /** Weights are not downloaded and verified on this phone. */
    data object ModelMissing : CoverageRowState

    /** Model on this phone; [queued] durable items are waiting, no committed result yet. */
    data class Queued(val queued: Int) : CoverageRowState

    /** The model arrived and earlier `model_absent` skips are being re-armed; no vectors yet. */
    data object Resuming : CoverageRowState

    /** Results are landing and [queued] more are waiting. */
    data class Indexing(val indexed: Int, val queued: Int) : CoverageRowState

    /** Some results exist and nothing is queued right now. */
    data class Partial(val indexed: Int) : CoverageRowState

    /** Every visible photo has a committed result for this space. */
    data class Complete(val total: Int) : CoverageRowState

    /** Real failures; no results for this space yet. */
    data class Failed(val failed: Int) : CoverageRowState

    /** No queued work and no results for the rest because they were intentionally skipped. */
    data class Resolved(val indexed: Int) : CoverageRowState
}

@Immutable
internal data class CoverageRow(
    val space: CoverageSpace,
    val state: CoverageRowState,
    val indexed: Int,
    val total: Int,
    val queued: Int,
    val failed: Int,
    val checked: Int? = null,
)

internal fun coverageRows(coverage: SearchCoverage): List<CoverageRow> =
    listOf(
        coverageRow(CoverageSpace.Visual, coverage.space(IndexSpace.Visual)),
        coverageRow(CoverageSpace.Text, coverage.space(IndexSpace.Text)),
        coverageRow(CoverageSpace.People, coverage.space(IndexSpace.Faces)),
    )

/**
 * Spaces whose executor ships with the app itself. The runtime removes a node from the analysis
 * graph when its weights are not on disk, so `supported == false` with consent granted means the
 * pack is missing, not that the build lacks the feature. Text is deliberately excluded: OCR may
 * genuinely not ship on a build, and that is what "Not available on this build" is for.
 */
private fun CoverageSpace.shipsExecutor(): Boolean =
    this == CoverageSpace.Visual || this == CoverageSpace.People

/**
 * Pure mapping from one space's real counts to the card state. Consent is checked before model
 * presence (People with grouping off reads "off", never "broken"); model presence is checked before
 * counts so a missing pack is not disguised as slow progress.
 *
 * The emulator walk (12 November 2026) caught the People contradiction: consent was on, but the
 * runtime had removed the face nodes because the pack was absent, so `supported` was false and the
 * sheet said "Not available on this build". A shipped space with consent on and no runnable
 * executor is a missing pack ("Model not downloaded"), never a build limitation. The model state is
 * `Unknown` here because the node was removed, not because the runtime is disconnected: a reported
 * `supported = false` is itself runtime evidence, so this is not the "Unknown means disconnected"
 * case the model enum warns about.
 */
internal fun coverageRow(space: CoverageSpace, s: SearchSpaceCoverage): CoverageRow {
    val state =
        when {
            !s.consented -> CoverageRowState.ConsentOff
            s.model == SearchModelState.Missing && s.indexed == 0 && s.queued == 0 ->
                CoverageRowState.ModelMissing
            !s.supported && s.indexed == 0 && s.queued == 0 ->
                when {
                    // A shipped executor whose pack is absent: the DAG node was removed.
                    space.shipsExecutor() && s.model != SearchModelState.OnDisk ->
                        CoverageRowState.ModelMissing
                    // Weights verified but the graph has not caught up: never "not on this build".
                    space.shipsExecutor() -> CoverageRowState.Waiting
                    else -> CoverageRowState.NotSupported
                }
            s.total > 0 && s.indexed >= s.total -> CoverageRowState.Complete(s.total)
            s.queued > 0 && s.indexed == 0 -> CoverageRowState.Queued(s.queued)
            s.queued > 0 -> CoverageRowState.Indexing(s.indexed, s.queued)
            s.model == SearchModelState.OnDisk &&
                s.skippedForMissingModel > 0 &&
                s.indexed < s.total -> CoverageRowState.Resuming
            s.scheduled && s.indexed < s.total -> CoverageRowState.Resolved(s.indexed)
            s.failed > 0 && s.indexed == 0 -> CoverageRowState.Failed(s.failed)
            s.indexed > 0 -> CoverageRowState.Partial(s.indexed)
            else -> CoverageRowState.Waiting
        }
    return CoverageRow(
        space = space,
        state = state,
        indexed = s.indexed,
        total = s.total,
        queued = s.queued,
        failed = s.failed,
        checked = if (s.consented) s.checked?.coerceIn(0, s.total.coerceAtLeast(0)) else null,
    )
}

/** The exact sentence a card uses; one copy state per honest situation. */
internal enum class CoverageCopy {
    Waiting,
    NotSupported,
    ConsentOff,
    PeopleConsentOff,
    ModelMissing,
    Queued,
    Resuming,
    Indexing,
    Partial,
    Complete,
    Failed,
    Resolved,
    /**
     * The scan settled and not one row of evidence exists. "The rest have no faces" would claim
     * per-photo knowledge the catalog no longer holds after "Delete face data"; this states only
     * what is on the phone.
     */
    ResolvedNone,
}

internal fun coverageCopy(row: CoverageRow): CoverageCopy =
    when (row.state) {
        CoverageRowState.Waiting -> CoverageCopy.Waiting
        CoverageRowState.NotSupported -> CoverageCopy.NotSupported
        CoverageRowState.ConsentOff ->
            if (row.space == CoverageSpace.People) CoverageCopy.PeopleConsentOff
            else CoverageCopy.ConsentOff
        CoverageRowState.ModelMissing -> CoverageCopy.ModelMissing
        is CoverageRowState.Queued -> CoverageCopy.Queued
        CoverageRowState.Resuming -> CoverageCopy.Resuming
        is CoverageRowState.Indexing -> CoverageCopy.Indexing
        is CoverageRowState.Partial -> CoverageCopy.Partial
        is CoverageRowState.Complete -> CoverageCopy.Complete
        is CoverageRowState.Failed -> CoverageCopy.Failed
        is CoverageRowState.Resolved ->
            if (row.space == CoverageSpace.People && row.indexed == 0) CoverageCopy.ResolvedNone
            else CoverageCopy.Resolved
    }
