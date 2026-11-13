package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One persisted memory story. [id] is stable and content-independent (`on_this_day:2026-11-14`), so
 * regeneration keeps read state and user edits. Window days are epoch days in the capture zone
 * already used by `media.day_taken`; for time-anchored stories they describe the *reference* day,
 * while each item keeps its own capture day.
 *
 * Revisions separate what invalidated a story: [catalogRevision] (media changes), [policyRevision]
 * (suppression), [modelRevision] (semantic groups) and [generationRevision] (automatic
 * regeneration). User edits live in [userEditedFields] and outlive all of them.
 */
@Entity(
    tableName = "memory_stories",
    indices =
        [
            Index("type", "window_start_day"),
            Index("window_start_day"),
            Index("is_deleted", "window_start_day"),
        ],
)
data class MemoryStoryEntity(
    @PrimaryKey val id: String,
    val type: Int,
    val subtype: Int = 0,
    @ColumnInfo(name = "window_start_day") val windowStartDay: Int,
    @ColumnInfo(name = "window_end_day") val windowEndDay: Int,
    @ColumnInfo(name = "window_kind") val windowKind: Int,
    @ColumnInfo(name = "anchor_year") val anchorYear: Int? = null,
    val title: String,
    @ColumnInfo(name = "title_source") val titleSource: Int,
    val subtitle: String? = null,
    @ColumnInfo(name = "ranking_value") val rankingValue: Int = 0,
    @ColumnInfo(name = "cover_media_id") val coverMediaId: Long? = null,
    @ColumnInfo(name = "cover_mode") val coverMode: Int = 0,
    @ColumnInfo(name = "cover_pinned") val coverPinned: Boolean = false,
    @ColumnInfo(name = "read_state_key") val readStateKey: String,
    @ColumnInfo(name = "generation_revision") val generationRevision: Long = 0,
    @ColumnInfo(name = "catalog_revision") val catalogRevision: Long = 0,
    @ColumnInfo(name = "policy_revision") val policyRevision: Long = 0,
    @ColumnInfo(name = "model_revision") val modelRevision: Long = 0,
    @ColumnInfo(name = "regeneration_state") val regenerationState: Int = 0,
    @ColumnInfo(name = "user_edited_fields") val userEditedFields: Int = 0,
    /** Provider-specific structured detail (geo/stats/theme), encoded as JSON. */
    @ColumnInfo(name = "detail_json") val detailJson: String? = null,
    @ColumnInfo(name = "is_deleted") val isDeleted: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
)

/**
 * Ordered membership. [position] is a sparse, monotonic rank (0, 1000, 2000 …) rather than an array
 * index: inserts and removals never renumber surviving items, which is what makes rank-based resume
 * stable. [role] is `MemoryItemRole`; the cover is a story column, not rank 0.
 */
@Entity(
    tableName = "memory_items",
    primaryKeys = ["story_id", "media_id"],
    indices = [Index("media_id"), Index("story_id", "position")],
)
data class MemoryItemEntity(
    @ColumnInfo(name = "story_id") val storyId: String,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    val position: Long,
    val role: Int = 0,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long = 5_000,
    @ColumnInfo(name = "added_at") val addedAtMillis: Long,
)

/**
 * One item seen in one story. [itemRevision] is the dedup key at the time: a replaced file (new
 * revision) is not treated as seen, mirroring Photos' `item_dedup_key` discipline without storing
 * file contents here.
 */
@Entity(tableName = "memory_read_items", primaryKeys = ["story_id", "media_id"])
data class MemoryReadItemEntity(
    @ColumnInfo(name = "story_id") val storyId: String,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "seen_at_ms") val seenAtMillis: Long,
    @ColumnInfo(name = "item_revision") val itemRevision: Long,
)

/** Per-story progress. [furthestRank] is the highest item rank the reader has reached. */
@Entity(tableName = "memory_story_state")
data class MemoryStoryStateEntity(
    @PrimaryKey @ColumnInfo(name = "story_id") val storyId: String,
    @ColumnInfo(name = "furthest_rank") val furthestRank: Long = -1,
    @ColumnInfo(name = "last_rank") val lastRank: Long = -1,
    @ColumnInfo(name = "last_viewed_at_ms") val lastViewedAtMillis: Long? = null,
    @ColumnInfo(name = "impression_count") val impressionCount: Int = 0,
    @ColumnInfo(name = "last_impression_at_ms") val lastImpressionAtMillis: Long? = null,
    @ColumnInfo(name = "dismissed_at_ms") val dismissedAtMillis: Long? = null,
    @ColumnInfo(name = "completed_at_ms") val completedAtMillis: Long? = null,
)

/**
 * A user-hidden capture-day range. Ranges compose: a photo covered by two ranges has two
 * [MemoryHiddenRefEntity] rows and stays hidden until both are removed. The range hides content
 * from memories only; it never changes `media.hidden`, `accessible` or the file.
 */
@Entity(
    tableName = "memory_hidden_ranges",
    indices = [Index("start_day", "end_day")],
)
data class MemoryHiddenRangeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "start_day") val startDay: Int,
    @ColumnInfo(name = "end_day") val endDay: Int,
    val source: Int = 0,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
)

/** Materialized membership of a photo in a hidden range; the refcount is `COUNT(*)`. */
@Entity(
    tableName = "memory_hidden_refs",
    primaryKeys = ["media_id", "range_id"],
    indices = [Index("range_id")],
)
data class MemoryHiddenRefEntity(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "range_id") val rangeId: Long,
)

/** Creation-type switch. A row is written only when the user changes the default (enabled). */
@Entity(tableName = "memory_type_prefs")
data class MemoryTypePrefEntity(
    @PrimaryKey val type: Int,
    val enabled: Boolean,
)

/** A person/pet suppression decision. 1 = block, 2 = show less (ranking only). */
@Entity(tableName = "memory_person_blocks")
data class MemoryPersonBlockEntity(
    @PrimaryKey @ColumnInfo(name = "person_id") val personId: Long,
    val mode: Int,
)

/** A blocked place, keyed by `MemoryGeo.key` (normalized name or coordinate cell). */
@Entity(tableName = "memory_place_blocks")
data class MemoryPlaceBlockEntity(
    @PrimaryKey @ColumnInfo(name = "place_key") val placeKey: String,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
)

/** People (or pets) linked to a story, so hiding a person removes a subject, not the story. */
@Entity(
    tableName = "memory_subjects",
    primaryKeys = ["story_id", "person_id"],
    indices = [Index("person_id")],
)
data class MemorySubjectEntity(
    @ColumnInfo(name = "story_id") val storyId: String,
    @ColumnInfo(name = "person_id") val personId: Long,
    val role: Int = 0,
)

/** What a surface showed and why; feeds cooldowns, per-person caps and the debug dump. */
@Entity(
    tableName = "memory_surface_log",
    indices = [Index("shown_at_ms"), Index("story_id", "shown_at_ms")],
)
data class MemorySurfaceLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "story_id") val storyId: String,
    val surface: Int,
    @ColumnInfo(name = "shown_at_ms") val shownAtMillis: Long,
    @ColumnInfo(name = "reason_code") val reasonCode: Int,
)

/** The exact ordered list a surface was given, so rotation never recomputes or reorders it. */
@Entity(tableName = "memory_selection_cache", primaryKeys = ["surface", "snapshot_revision"])
data class MemorySelectionCacheEntity(
    val surface: Int,
    @ColumnInfo(name = "snapshot_revision") val snapshotRevision: Long,
    @ColumnInfo(name = "story_ids") val storyIds: String,
    @ColumnInfo(name = "generated_at_ms") val generatedAtMillis: Long,
    val state: Int,
)

/**
 * Flashback candidate index, the reusable Snapchat shape: one row per (eligibility kind, local day)
 * with a count. An anniversary is a point lookup (`kind = 1 AND day = ?`) instead of a scan over
 * the library. [kind] is `MemoryBucketKind`; see the feature doc for why ours classifies media
 * rather than copying Snapchat's featured-story ids.
 */
@Entity(tableName = "memory_buckets", primaryKeys = ["kind", "day"])
data class MemoryBucketEntity(
    val kind: Int,
    val day: Int,
    val count: Int,
) {
    companion object {
        // These must match the BUCKET_* constants in CatalogTriggers (they are SQL literals there).
        /** Visible, non-trashed media of any kind. */
        const val KIND_ELIGIBLE: Int = 1

        /** The eligible subset that is video. */
        const val KIND_VIDEO: Int = 2

        /** The eligible subset the user favorited. */
        const val KIND_FAVORITE: Int = 3
    }
}
