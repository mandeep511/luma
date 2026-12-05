package app.luma.core.data

import app.luma.core.model.Folder
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineItem
import app.luma.core.model.TimelineLayout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Keeps the catalog in step with the device's sources. Features read the catalog, never this. */
interface LibrarySync {
    val status: StateFlow<LibraryStatus>
    val version: StateFlow<CatalogVersion>

    /** Runtime permissions to request together for media access on this OS version. */
    val requestedPermissions: Array<String>

    /** Starts change observation and an initial pass. Idempotent. */
    fun start()

    /** Coalesced: any number of calls during a pass yield one follow-up pass. */
    fun requestSync()

    /** Re-reads the media grant (call on resume) and syncs when it changed. */
    fun refreshAccess()

    /** Debug/benchmark fixture: replaces the synthetic source with [count] generated items. */
    suspend fun seedSynthetic(count: Int)

    suspend fun clearSynthetic()
}

/**
 * Where an item sits in a sort order, independent of grid geometry: survives density changes,
 * rotation, new imports and process death (spec: "media ID plus local offset, not pixels").
 */
data class TimelineAnchor(val mediaId: Long, val day: Int, val sortKey: Long)

/** A block of consecutive media starting at ordinal [start]. */
class TimelineBlock(
    val start: Int,
    val items: List<TimelineItem>,
    /**
     * False when the rows no longer match the layout's day counts (the catalog changed under a
     * snapshot that has not been re-taken). The caller should re-snapshot.
     */
    val consistent: Boolean,
)

/**
 * The timeline read model behind All (and later folder/search timelines). Layouts come from the
 * precomputed day buckets; media rows are loaded in blocks by keyset, or by day seek for far jumps.
 */
interface TimelineRepository {
    suspend fun layout(sort: MediaSort): TimelineLayout

    /**
     * Loads media ordinals `[start, start + count)` of [layout]. Pass the item at `start - 1` as
     * [previous] when known: the load is then a pure keyset continuation. Otherwise it seeks to the
     * day containing [start] (one index probe plus an offset within that day).
     */
    suspend fun block(
        layout: TimelineLayout,
        start: Int,
        count: Int,
        previous: TimelineItem?,
    ): TimelineBlock

    /**
     * Media ordinal of [anchor] in [layout]: its day's start plus its rank within the day. When the
     * anchored item is gone this is the position of its nearest surviving neighbour.
     */
    suspend fun ordinalOf(layout: TimelineLayout, anchor: TimelineAnchor): Int

    /** The anchor of [id] under [sort] (for sort switches that keep the current photo). */
    suspend fun anchorOf(id: MediaId, sort: MediaSort): TimelineAnchor?
}

interface MediaRepository {
    suspend fun item(id: MediaId): MediaItem?

    /** Items for [ids] in the same order, skipping ids that are gone or no longer visible. */
    suspend fun items(ids: List<MediaId>): List<MediaItem> = ids.mapNotNull { item(it) }

    /** Content URIs of accessible items, for share. Unknown or hidden ids are skipped. */
    suspend fun uris(ids: Collection<MediaId>): List<String>

    /**
     * The catalog id for a content URI, or null before the next pass has ingested it. A file we just
     * wrote is in MediaStore before the catalog row exists, so “View” polls this briefly.
     *
     * Default null keeps simple test doubles source-compatible; only the catalog can answer.
     */
    suspend fun findByUri(uri: String): MediaId? = null
}

interface FolderRepository {
    /** Cached summaries; never triggers a storage walk. */
    fun observeFolders(): Flow<List<Folder>>
}
