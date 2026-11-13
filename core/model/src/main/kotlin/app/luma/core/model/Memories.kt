package app.luma.core.model

/** Stable identity of a memory story. Content-independent, so regeneration keeps read state. */
@JvmInline public value class MemoryId(public val value: String)

/**
 * Our own story-type registry. One id space only: the Photos APK has two (`codn` render types and
 * `cznv` story types) and mixing them is a known source of confusion, so none of those integers
 * appear here.
 */
public enum class MemoryType {
    /** A calendar date in an earlier year. */
    OnThisDay,
    /** The last seven local days. */
    RecentWeek,
    /** A calendar month (complete, or month-to-date late in the month). */
    RecentMonth,
    /** One named person sampled across years. */
    PersonOverYears,
    /** A trip grouped from capture gaps and coordinates. */
    Trip,
    /** A place scope over existing place metadata. */
    Place,
    /** Temporally close, visually similar frames. */
    SimilarShots,
    /** The completed or in-progress calendar year, with deterministic counts. */
    AnnualRecap,
    /** A closed-vocabulary object/embedding theme. */
    Themed,
}

/** What the window days mean. Item capture days are separate and always kept on the item. */
public enum class MemoryWindowKind {
    /** A single reference day; the story is an anniversary claim. */
    SingleDay,
    /** A single reference day, but members come from a labelled nearby-date window. */
    NearbyDay,
    /** A rolling seven-day window. */
    Week,
    /** A calendar month, or the month-to-date late in the month. */
    Month,
    /** Content sampled across several years. */
    Years,
    /** A multi-day trip window. */
    Trip,
    /** A calendar year, or the year-to-date in December. */
    Year,
    /** A single capture moment (a burst), not a calendar day. */
    Moment,
}

/** Where a title came from. A user title is never overwritten by regeneration. */
public enum class MemoryTitleSource {
    Date,
    Person,
    Place,
    Fallback,
    Theme,
    User,
}

/** How to draw the cover. The cover is a story column, never "rank 0". */
public enum class MemoryCoverMode {
    Whole,
    Crop,
    FaceCrop,
}

/** Entry point that asked for a story. */
public enum class MemorySurface {
    Home,
    Widget,
    Notification,
}

/** Honest feed state: "not ready" is not "no memories". */
public enum class MemoriesState {
    /** Nothing has been materialized for the current catalog/policy/day yet. */
    NotReady,
    /** Materialization ran and produced no stories. */
    Empty,
    /** Materialization ran and produced at least one story. */
    Ready,
    /** The user disabled every creation type. */
    Disabled,
}

/** Two suppression levels, both reversible: block hides; show-less only lowers ranking. */
public enum class MemoryHideMode {
    Block,
    ShowLess,
}

/** User fields that survive regeneration; a bitmask so one edit does not freeze the others. */
public object MemoryEditedFields {
    public const val NONE: Int = 0
    public const val TITLE: Int = 1
    public const val COVER: Int = 2
    public const val MEMBERSHIP: Int = 4
    public const val ORDER: Int = 8
}

/** Role inside a story. The cover is independent, so a cover item is not special. */
public enum class MemoryItemRole {
    Normal,
    Cover,
    Thumbnail,
}

/** A capture-day range hidden from memories. It never changes media visibility or the file. */
public data class MemoryHiddenRange(
    val id: Long,
    val startDay: Int,
    val endDay: Int,
    val createdAtMillis: Long,
) {
    public fun contains(day: Int): Boolean = day in startDay..endDay
}

public data class MemoryPersonBlock(val personId: PersonId, val mode: MemoryHideMode)

/**
 * Structured geo detail for trip/place stories. Coordinates are the cluster centroid of the
 * members; [placeName] is only ever an existing catalog place name, never a guessed city.
 */
public data class MemoryGeo(
    /** Stable key used by place blocks; `name:<normalized>`, `geo:<lat>/<lon>` or `trip:…`. */
    val key: String,
    val latitude: Double,
    val longitude: Double,
    val placeName: String? = null,
)

/** Deterministic year counts. Null counts mean "not derivable", never zero by default. */
public data class MemoryStats(
    val photoCount: Int,
    val videoCount: Int,
    val dayCount: Int,
    val placeCount: Int?,
    val personCount: Int?,
    /** Some sources are partial/revoked or some rows are inaccessible. */
    val partial: Boolean,
    /** Plain coverage sentence with the actual denominator. */
    val coverage: String,
) {
    val itemCount: Int
        get() = photoCount + videoCount
}

/** A closed-vocabulary theme. [confidence] is the average best object score of its members. */
public data class MemoryThemeInfo(val id: String, val label: String, val confidence: Float)

/** Provider-specific structured detail, stored as one JSON column and decoded for the UI. */
public data class MemoryDetail(
    val geo: MemoryGeo? = null,
    val stats: MemoryStats? = null,
    val theme: MemoryThemeInfo? = null,
    /** Members in the full basis when the story shows a bounded sample; null when equal. */
    val totalItems: Int? = null,
)

/** The complete suppression policy; the engine reads it through one gate. */
public data class MemoriesPolicy(
    val hiddenRanges: List<MemoryHiddenRange> = emptyList(),
    val disabledTypes: Set<MemoryType> = emptySet(),
    val personBlocks: List<MemoryPersonBlock> = emptyList(),
    val blockedPlaces: Set<String> = emptySet(),
    val revision: Long = 0,
) {
    public fun isTypeEnabled(type: MemoryType): Boolean = type !in disabledTypes

    public fun blockFor(personId: PersonId): MemoryHideMode? =
        personBlocks.firstOrNull { it.personId == personId }?.mode

    public fun hidesDay(day: Int): Boolean = hiddenRanges.any { it.contains(day) }

    public companion object {
        public val Empty: MemoriesPolicy = MemoriesPolicy()
    }
}

/**
 * A member as the reader receives it. [rank] is the stable sparse position; [isSeen] is true only
 * when the seen row matches [revision], so a replaced file is not treated as already seen.
 */
public data class MemoryItem(
    val mediaId: MediaId,
    val rank: Long,
    val uri: String,
    val kind: MediaKind,
    val revision: Long,
    val orientationDegrees: Int,
    val durationMillis: Long,
    val day: Int,
    val capturedAtMillis: Long,
    val isSeen: Boolean,
)

/**
 * One card. Counts are post-policy and real: [itemCount] is the number of members that passed the
 * gate, [seenCount] the number of those the reader has seen, and [resumeRank] the first unseen
 * rank. Never derive a count from pre-policy rows.
 */
public data class MemoryCard(
    val id: MemoryId,
    val type: MemoryType,
    val windowKind: MemoryWindowKind,
    val windowStartDay: Int,
    val windowEndDay: Int,
    val anchorYear: Int?,
    val title: String,
    val titleSource: MemoryTitleSource,
    val subtitle: String?,
    val ranking: Int,
    val coverMediaId: MediaId?,
    /**
     * Cover file details, resolved with the same policy gate as the cover id. Optional so a card
     * can be described without a story read; the page binds the cover from one snapshot.
     */
    val coverUri: String? = null,
    val coverRevision: Long = 0,
    val coverRotationDegrees: Int = 0,
    val coverMode: MemoryCoverMode,
    val itemCount: Int,
    val seenCount: Int,
    val resumeMediaId: MediaId?,
    val resumeRank: Long?,
    val furthestRank: Long,
    /** True when the window is a labelled nearby-date fallback, never an anniversary claim. */
    val approximateDate: Boolean,
    val isDismissed: Boolean,
    /** People or pets linked to the story, for per-person caps and title masking. */
    val subjects: List<PersonId>,
    /** Trip/place coordinates and the existing place name, when a provider supplied them. */
    val geo: MemoryGeo? = null,
    /** Annual recap counts and coverage. */
    val stats: MemoryStats? = null,
    /** Closed-vocabulary theme, with its confidence. */
    val theme: MemoryThemeInfo? = null,
    /** Full basis size when [itemCount] is a bounded sample (trip/place/theme). */
    val totalItemCount: Int? = null,
    /**
     * Distinct capture years among the post-policy members, newest first. Empty when unknown. A
     * card title may name one year; this is what a multi-year card states honestly.
     */
    val years: List<Int> = emptyList(),
)

/** A card plus its ordered, policy-filtered members. */
public data class MemoryStory(
    val card: MemoryCard,
    val items: List<MemoryItem>,
    val readStateKey: String,
    val generationRevision: Long,
    val catalogRevision: Long,
    val policyRevision: Long,
    val modelRevision: Long,
    val userEditedFields: Int,
)

/** The persisted ordered list a surface was given. [snapshotRevision] identifies the catalog. */
public data class MemoriesFeed(
    val state: MemoriesState,
    val cards: List<MemoryCard>,
    val snapshotRevision: Long,
    val policyRevision: Long,
    val generatedAtMillis: Long,
    val todayDay: Int,
)

/** Why a story is not deliverable to an out-of-app surface. */
public enum class MemorySuppression {
    TypeDisabled,
    PersonBlocked,
    PlaceBlocked,
    EmptyAfterPolicy,
    DateHidden,
    Dismissed,
}

/**
 * Notification/deep-link resolution. Called at post time and again at tap time; a story can be
 * suppressed in between. [Ready.neutralTitle] is safe for a lock screen and never names a person or
 * place.
 */
public sealed interface MemoryNotification {
    public data class Ready(
        val card: MemoryCard,
        val neutralTitle: String,
        val items: List<MemoryItem>,
    ) : MemoryNotification

    public data class Suppressed(val reason: MemorySuppression) : MemoryNotification

    public data object Expired : MemoryNotification

    public data object NotFound : MemoryNotification
}

/** One bucket row from the flashback candidate index. */
public data class MemoryBucketCount(val kind: Int, val day: Int, val count: Int)

/** One story as the debug dump shows it, including why it is absent from the feed. */
public data class MemoryDebugStory(
    val id: MemoryId,
    val type: MemoryType,
    val windowStartDay: Int,
    val windowEndDay: Int,
    val ranking: Int,
    val itemCount: Int,
    val seenCount: Int,
    val approximateDate: Boolean,
    val reasons: List<String>,
)

/**
 * Everything the debug dump exposes. [render] is plain text with no titles, names, coordinates or
 * file paths; structured fields are for a local debug screen.
 */
public data class MemoryDebugDump(
    val generatedAtMillis: Long,
    val todayDay: Int,
    val catalogRevision: Long,
    val policyRevision: Long,
    val state: MemoriesState,
    val feed: List<MemoryCard>,
    val stories: List<MemoryDebugStory>,
    val policy: MemoriesPolicy,
    val buckets: List<MemoryBucketCount>,
    val coverage: String,
) {
    public fun render(): String = buildString {
        appendLine("memories debug")
        appendLine("generated=$generatedAtMillis todayDay=$todayDay")
        appendLine("catalogRevision=$catalogRevision policyRevision=$policyRevision state=$state")
        appendLine("coverage=$coverage")
        appendLine(
            "policy: hiddenRanges=${policy.hiddenRanges.size} " +
                "disabledTypes=${policy.disabledTypes.joinToString { it.name }} " +
                "personBlocks=${policy.personBlocks.size}"
        )
        appendLine("feed=${feed.size}")
        feed.forEach { card ->
            appendLine(
                "  ${card.id.value} ${card.type.name} ${card.windowStartDay}..${card.windowEndDay} " +
                    "rank=${card.ranking} items=${card.itemCount} seen=${card.seenCount} " +
                    "approx=${card.approximateDate}"
            )
        }
        appendLine("stories=${stories.size}")
        stories.forEach { story ->
            appendLine(
                "  ${story.id.value} ${story.type.name} items=${story.itemCount} " +
                    "seen=${story.seenCount} reasons=${story.reasons.joinToString(",")}"
            )
        }
        appendLine("buckets=${buckets.size}")
        buckets.take(24).forEach { bucket ->
            appendLine("  kind=${bucket.kind} day=${bucket.day} count=${bucket.count}")
        }
    }
}
