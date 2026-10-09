package app.luma.core.media

import app.luma.core.common.Outcome
import app.luma.core.model.MediaItem
import app.luma.core.model.Source

/**
 * Reads one source into catalog records in bounded batches. Implementations must never materialize
 * the whole source, must be cancellable between batches, and must not run on the main thread. The
 * `id` of returned items is unassigned (0); the catalog assigns stable ids.
 *
 * Batches are ordered newest-added first, so a first-ever discovery fills the top of the timeline
 * (what the user sees) before the long tail.
 */
interface MediaSourceAdapter {
    /** Identity, access scope and [Source.capabilities]; may change when grants change. */
    val source: Source

    /** Next batch after [cursor] (null = start). A null [SourceBatch.next] means done. */
    suspend fun scan(cursor: SourceCursor?, limit: Int): Outcome<SourceBatch>

    /** Opaque change token for incremental sync, or null when the source has none. */
    suspend fun syncToken(): SyncToken?

    /**
     * Every item key currently visible to the app, as numbers, sorted ascending. Used for deletion
     * reconciliation: a primitive array (8 bytes per item) instead of a list of records.
     */
    suspend fun presentKeys(): Outcome<LongArray>

    /** How many items the app can see; cheap compared with [presentKeys] (no ids cross IPC). */
    suspend fun presentCount(): Outcome<Int> =
        when (val keys = presentKeys()) {
            is Outcome.Success -> Outcome.Success(keys.value.size)
            is Outcome.Failure -> keys
        }
}

/**
 * MediaStore volume (`external_primary`, SD cards). Uses generation tokens for incremental sync.
 */
interface MediaStoreSourceAdapter : MediaSourceAdapter {
    /**
     * Items added or modified since [since] for this volume, paged like [scan]. Deletions are not
     * reported (MediaStore keeps no deletion log); the caller reconciles with [presentKeys].
     * Returns null when the platform has no generation support (API 29): run a full scan instead.
     */
    suspend fun changedSince(
        since: SyncToken,
        cursor: SourceCursor?,
        limit: Int,
    ): Outcome<SourceBatch>?
}

/** User-granted SAF tree. Per-file provider calls can be slow; batch queries, never walk twice. */
interface SafTreeSourceAdapter : MediaSourceAdapter {
    val treeUri: String

    /** False when the persisted grant was lost (moved/deleted tree, revoked). */
    suspend fun isGrantValid(): Boolean
}

@JvmInline value class SourceCursor(val value: String)

data class SourceBatch(val items: List<MediaItem>, val next: SourceCursor?)

/**
 * MediaStore: `version` changes require a full resync; `generation` orders incremental changes.
 * Other sources may encode their own token in [version] and leave [generation] at -1.
 */
data class SyncToken(val volume: String, val version: String, val generation: Long)
