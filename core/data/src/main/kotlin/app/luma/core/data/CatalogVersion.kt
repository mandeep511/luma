package app.luma.core.data

import app.luma.core.model.MediaAccessLevel

/**
 * Monotonic description of committed catalog changes. A timeline snapshot remembers the [counter]
 * it was taken at; comparing against the current value tells it what happened since:
 * - `lastMutation > snapshot`: rows were updated, re-dated, hidden or removed. Showing the old
 *   arrangement would be wrong (deleted photos, wrong positions), so the timeline re-snapshots
 *   immediately, anchored on the photo the user is looking at.
 * - otherwise `counter > snapshot`: only new rows arrived. They can wait behind a quiet "New items"
 *   action while the user browses older dates (spec: the grid never jumps underneath a finger).
 */
data class CatalogVersion(val counter: Long, val lastMutation: Long) {
    fun hasMutationsSince(snapshot: Long): Boolean = lastMutation > snapshot

    fun hasInsertsSince(snapshot: Long): Boolean = counter > snapshot

    companion object {
        val Initial = CatalogVersion(0L, 0L)
    }
}

/** What the library can show and whether discovery is still running. */
data class LibraryStatus(
    val access: MediaAccessLevel,
    /** A sync pass is running (first discovery or an incremental update). */
    val syncing: Boolean,
    /** At least one full scan of every attached source has completed since install. */
    val discoveryComplete: Boolean,
    /** Attached removable volumes whose items are hidden because the volume is gone. */
    val unavailableSources: Int,
) {
    companion object {
        val Unknown =
            LibraryStatus(
                access = MediaAccessLevel.None,
                syncing = false,
                discoveryComplete = false,
                unavailableSources = 0,
            )
    }
}
