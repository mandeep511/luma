package app.luma.core.media

import app.luma.core.model.SourceId
import kotlinx.coroutines.flow.Flow

/**
 * Coalesced change signals from sources (ContentObserver for MediaStore, grant checks for SAF).
 * Bursts (camera burst, bulk import, mass delete) must collapse into a few events; consumers then
 * run an incremental sync, not a rescan.
 */
interface MediaChangeObserver {
    val changes: Flow<MediaChange>
}

sealed interface MediaChange {
    val sourceId: SourceId

    /** Something changed; run incremental sync from the stored [SyncToken]. */
    data class Dirty(override val sourceId: SourceId) : MediaChange

    /** MediaStore version changed (e.g. volume reformatted): full resync with reconciliation. */
    data class VersionChanged(override val sourceId: SourceId) : MediaChange

    /** Permission scope changed. Hide inaccessible items; never treat as deletion. */
    data class AccessChanged(override val sourceId: SourceId) : MediaChange

    /** Volume attached or detached (SD card). Detached = unavailable, not deleted. */
    data class AvailabilityChanged(override val sourceId: SourceId, val available: Boolean) :
        MediaChange
}
