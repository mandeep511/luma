package app.luma.core.media

import app.luma.core.common.Outcome
import app.luma.core.model.MediaItem
import app.luma.core.model.Source

/**
 * Reads one source into catalog records in bounded batches. Implementations must never materialize
 * the whole source, must be cancellable between batches, and must not run on the main thread. The
 * `id` of returned items is unassigned (0); the catalog assigns stable ids.
 */
interface MediaSourceAdapter {
    /** Identity, access scope and [Source.capabilities]; may change when grants change. */
    val source: Source

    /** Next batch after [cursor] (null = start). A null [SourceBatch.next] means done. */
    suspend fun scan(cursor: SourceCursor?, limit: Int): Outcome<SourceBatch>

    /** Opaque change token for incremental sync, or null when the source has none. */
    suspend fun syncToken(): SyncToken?
}

/**
 * MediaStore volume (`external_primary`, SD cards). Uses generation tokens for incremental sync.
 */
interface MediaStoreSourceAdapter : MediaSourceAdapter {
    /** Items added or modified since [since] for this volume. Deletions need reconciliation. */
    suspend fun changedSince(since: SyncToken, limit: Int): Outcome<SourceBatch>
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
