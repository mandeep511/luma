package app.luma.core.model

/** Example-image query: a whole photo or a region of it (point-to-find). */
public data class ImageQuery(val mediaId: MediaId, val region: NormBox? = null)

/** AI provenance filter chip in Search (ai-image-provenance.md §6.3). */
public enum class AiFilter {
    MadeWithAi,
    EditedWithAi,
    HasContentCredentials,
    /** Any of AI_VERIFIED, AI_EDITED, AI_WATERMARK_USER, AI_TAGGED (and AI_LUMA). */
    AnyAi,
}

/** Editable scope chips and filters. Empty sets mean "any". */
public data class SearchScope(
    val people: Set<PersonId> = emptySet(),
    val time: TimeRange? = null,
    val sources: Set<SourceId> = emptySet(),
    val folders: Set<FolderId> = emptySet(),
    val kinds: Set<MediaKind> = emptySet(),
    val favoritesOnly: Boolean = false,
    val ai: AiFilter? = null,
    /** Include LIKELY_AI_CLASSIFIER estimates in [ai] matches. */
    val includeAiEstimates: Boolean = false,
    /**
     * Only photos with recognised text (the Documents space). A real OCR read of at least
     * [MinimumDocumentText] characters for the current file revision; an empty analysis is not
     * text.
     */
    val hasText: Boolean = false,
) {
    public companion object {
        /** Short strings ("OK", "IMG_2041") are noise, not a document. */
        public const val MinimumDocumentText: Int = 40
    }
}

/**
 * A search request. At least one of [text] or [image] is set. [text] is the committed text (no IME
 * composing span). [moreLike]/[lessLike] are example refinements (experimental).
 */
public data class SearchQuery(
    val text: String? = null,
    val image: ImageQuery? = null,
    val scope: SearchScope = SearchScope(),
    val moreLike: List<MediaId> = emptyList(),
    val lessLike: List<MediaId> = emptyList(),
) {
    public val isEmpty: Boolean
        get() = text.isNullOrBlank() && image == null
}

/** Confidence wording tiers; never shown as a percentage. */
public enum class MatchStrength {
    Strong,
    Good,
    Weak,
}

/** Why a result matched. Results always carry at least one piece of evidence. */
public sealed interface SearchEvidence {
    /** Visual (embedding) similarity to the query. */
    public data class Visual(val strength: MatchStrength) : SearchEvidence

    /** Exact text/OCR match; [snippet] is the matched line and [ranges] index into it. */
    public data class Text(val snippet: String, val ranges: List<IntRange>) : SearchEvidence

    public data class Person(val personId: PersonId, val faceBox: NormBox?) : SearchEvidence

    /**
     * A person is visible in this photo. This is information about the photo, not a reason it
     * matched: "Hide people" removes it and the photo stays if it matched by text or visuals.
     */
    public data class PersonInPhoto(val personId: PersonId) : SearchEvidence

    /** A detected object; [box] lets the viewer outline it. */
    public data class Thing(val label: String, val box: NormBox?) : SearchEvidence

    public data class Place(val placeName: String) : SearchEvidence

    /** Matched a date phrase ("August 2026"). */
    public data class Date(val range: TimeRange) : SearchEvidence

    /** File name, folder or caption metadata. */
    public data class Metadata(val field: String, val value: String) : SearchEvidence
}

public data class SearchHit(
    val mediaId: MediaId,
    val uri: String,
    val kind: MediaKind,
    val revision: Long,
    val orientationDegrees: Int,
    /** 0 for stills. */
    val durationMillis: Long,
    /** Ranking score, higher first; only for ordering, never displayed. */
    val score: Float,
    val evidence: List<SearchEvidence>,
)

public enum class SearchPhase {
    /** Fast first pass (exact text, metadata, coarse vectors). */
    Coarse,
    /** Re-ranked with full-precision vectors; may still grow. */
    Refined,
    /** Nothing more will arrive for this query. */
    Final,
}

/**
 * Verified on-disk presence of a search space's model. [Unknown] means the runtime has not reported
 * yet (disconnected); it must never be presented as "missing".
 */
public enum class SearchModelState {
    Unknown,
    Missing,
    OnDisk,
}

/**
 * One search space's real readiness. [indexed] counts committed results only; [skipped] is work a
 * gate resolved without a result and is never "understand" evidence. [queued] is durable work
 * waiting right now, which is how a downloaded model that has not produced vectors yet stays
 * honest.
 */
public data class SearchSpaceCoverage(
    val space: IndexSpace,
    val total: Int,
    val indexed: Int,
    val failed: Int = 0,
    val skipped: Int = 0,
    val queued: Int = 0,
    /** Skips whose reason was a missing model; they are re-armed, not understood. */
    val skippedForMissingModel: Int = 0,
    val model: SearchModelState = SearchModelState.Unknown,
    val consented: Boolean = true,
    /** False when no executor for the space exists on this build (e.g. OCR not shipped). */
    val supported: Boolean = true,
    /** Photos checked, including successful scans with no matching evidence. */
    val checked: Int? = null,
) {
    /** Work that needs no further scheduling (results, failures, intentional skips). */
    public val resolved: Int
        get() = (checked ?: indexed) + failed + skipped

    /** No unscheduled work remains. Never means every photo is searchable. */
    public val scheduled: Boolean
        get() = total > 0 && resolved >= total
}

/** Index readiness per space, shown as Coverage ("Search ready for 8,240 of 12,300"). */
public data class SearchCoverage(
    val total: Int,
    val visualIndexed: Int,
    val textIndexed: Int,
    val facesIndexed: Int,
    /** Photos with at least one current object label. */
    val objectsIndexed: Int = 0,
    /** Per-space truth for the Coverage sheet. Empty only for legacy/simple callers. */
    val spaces: List<SearchSpaceCoverage> = emptyList(),
) {
    public val complete: Boolean
        get() = visualIndexed >= total && textIndexed >= total

    /** The space's real readiness; falls back to the aggregate counts when none was supplied. */
    public fun space(space: IndexSpace): SearchSpaceCoverage {
        spaces
            .firstOrNull { it.space == space }
            ?.let {
                return it
            }
        val indexed =
            when (space) {
                IndexSpace.Visual -> visualIndexed
                IndexSpace.Text -> textIndexed
                IndexSpace.Faces -> facesIndexed
                IndexSpace.Objects -> objectsIndexed
                else -> 0
            }
        return SearchSpaceCoverage(
            space = space,
            total = total,
            indexed = indexed,
            supported =
                space == IndexSpace.Visual ||
                    space == IndexSpace.Text ||
                    space == IndexSpace.Objects,
        )
    }

    public companion object {
        public val Empty: SearchCoverage = SearchCoverage(0, 0, 0, 0)
    }
}

/**
 * One emission of a streaming search: always a complete replacement snapshot of the ordered hits,
 * never a delta. Hits already shown keep their relative order when possible so items under the
 * finger don't jump.
 */
public data class SearchResult(
    val query: SearchQuery,
    val phase: SearchPhase,
    val hits: List<SearchHit>,
    val coverage: SearchCoverage,
    /** True when the result may be incomplete because indexing is partial (distinct from none). */
    val partial: Boolean,
    /** Set when visual search is unavailable (model missing, consent off); text still works. */
    val unavailableReason: SearchUnavailable?,
)

public enum class SearchUnavailable {
    ModelMissing,
    IndexNotStarted,
    DeviceUnsupported,

    /**
     * The semantic encoder is still loading (first use, or after an eviction). Nothing is wrong and
     * nothing is being held back on purpose: the load is running detached from this query, so the
     * next query uses it. Exact text/OCR/metadata results are complete; this is transient.
     */
    Preparing,

    /**
     * The embedding runtime was busy (a first load, a reload or a long invoke) past the query
     * deadline. The query itself already searched everything that is embedded: this is a note about
     * a refinement the query skipped, never a reason to say "only exact results". The coverage line
     * keeps reporting how much was searched.
     */
    RuntimeBusy,

    /** The ML process is reconnecting; exact sources remain available. */
    Restarting,

    /** Device thermal or power limits currently prevent semantic work. */
    Throttled,

    /** The runtime failed to load or execute. Never disguise this as contention. */
    RuntimeFailure,

    /**
     * The visual index is being rebuilt into a new embedding space (or its accelerator went away
     * and the stream is paused). Visual ranking is withheld on purpose so two spaces are never
     * compared; exact text/OCR/metadata/file-name results are complete and still shown.
     */
    Rebuilding,

    /**
     * The embedding runtime accepted the query and then failed (an engine/executor error, not
     * contention). Distinct from [RuntimeBusy] on purpose: a failure that is reported as "busy"
     * hides a real defect and tells the user to wait for something that will never finish.
     */
    RuntimeError,

    /**
     * The example photo itself cannot be read as an image (deleted, hidden, locked or undecodable).
     * The corpus is fine; this source is not. Never phrased as "no similar photos".
     */
    ReferenceUnavailable,

    /**
     * The query itself did not finish inside its bound (a stalled runtime, a frozen process, a
     * database that stopped answering). The surface stops waiting and shows what it has; this is
     * the one reason that must never be dressed up as a spinner.
     */
    TimedOut,
}

public enum class SuggestionKind {
    Person,
    Place,
    Thing,
    Date,
    Recent,
    Collection,
}

/**
 * Query-field suggestion. Excluded/locked sources never contribute suggestions.
 *
 * [id] is the suggestion's own identity, never its display label: two people may share a name and
 * two recents may share their text with a different scope. Lazy lists key by this value.
 */
public data class SearchSuggestion(
    val kind: SuggestionKind,
    val label: String,
    /** The query to run when chosen. */
    val query: SearchQuery,
    /** Stable identity for list keys. Producers with a real row id must pass it. */
    val id: String = "${kind.name}:${label.lowercase()}",
)

@JvmInline public value class SpaceId(public val value: String)

public enum class ExploreSpaceKind {
    People,
    Wardrobe,
    Documents,
    Things,
    Collections,
    /** A saved live collection pinned as its own space. */
    LiveCollection,
    Cleanup,
    Places,
}

/** A task space in Explore. Unconfigured or unavailable spaces are not listed as empty cards. */
public data class ExploreSpace(
    val id: SpaceId,
    val kind: ExploreSpaceKind,
    val title: String,
    /** One-line caption ("Items and outfits", "412 photos"). */
    val subtitle: String?,
    val pinned: Boolean,
    /** Order among pinned spaces, ascending. */
    val order: Int,
    /** Up to 4 preview items. */
    val previewMediaIds: List<MediaId>,
    /** For [ExploreSpaceKind.People]: preview people (Asha/Rohan/Meera). */
    val previewPeople: List<PersonId>,
    val count: Int?,
    /** For [ExploreSpaceKind.LiveCollection]. */
    val collectionId: CollectionId?,
)

/**
 * One COCO label in the Things space: how many photos have it and the best-scored previews. Built
 * from `media_objects` rows whose revision still matches the file, never from a skip.
 */
public data class ThingSummary(
    val label: String,
    val classId: Int,
    val photoCount: Int,
    /** Up to a few photos, best match first, for the label's preview. */
    val previewMediaIds: List<MediaId> = emptyList(),
)
