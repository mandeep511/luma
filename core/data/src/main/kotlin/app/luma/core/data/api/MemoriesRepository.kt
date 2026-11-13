package app.luma.core.data.api

import app.luma.core.common.Outcome
import app.luma.core.model.MediaId
import app.luma.core.model.MemoriesFeed
import app.luma.core.model.MemoriesPolicy
import app.luma.core.model.MemoryDebugDump
import app.luma.core.model.MemoryHideMode
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryNotification
import app.luma.core.model.MemoryStory
import app.luma.core.model.MemoryType
import app.luma.core.model.PersonId
import app.luma.core.model.UndoToken
import kotlinx.coroutines.flow.Flow

/**
 * Rediscovery: on-this-day, recent recaps, person chronologies and the policy that decides what may
 * resurface. Backend only; the UI agent owns screens, navigation and disclosure copy.
 *
 * Semantics:
 * - **Metadata first.** Every story here is derived from dates, visibility, favorites and (for
 *   person stories) the existing consented people groups. Nothing needs an ML pass to run.
 * - **Persisted selection.** [observeFeed] returns the list a previous materialization stored; it
 *   never recomputes on rotation. Call [materialize] when the surface opens and after a sync. A
 *   changed catalog, policy or local day is reported as [MemoriesFeed.state] `NotReady`, never as
 *   "no memories".
 * - **Policy is one gate.** Membership, cover, counts, titles, export and notification resolution
 *   all pass through the same rules: `media.accessible = 1`, `media.hidden = 0`, no hidden capture
 *   day, enabled creation type, and no blocked person. Hiding a date or a person never changes the
 *   original file or the timeline.
 * - **Stable identity.** [MemoryId] is content-independent. Read state and user edits survive
 *   regeneration; item ranks are sparse and never renumbered, so resume survives inserts/deletes.
 * - Threading: suspend calls are main-safe; flows do their work on IO/Default. A flow emits a
 *   complete immutable snapshot and does not write.
 */
interface MemoriesRepository {
    /** The persisted, ordered feed for the home surface. Cheap: reads story rows, not `media`. */
    fun observeFeed(): Flow<MemoriesFeed>

    /** One story with its ordered, policy-filtered items. Emits null when the story is gone. */
    fun observeStory(id: MemoryId): Flow<MemoryStory?>

    /** Current suppression policy (settings screens and debug). */
    fun observePolicy(): Flow<MemoriesPolicy>

    /**
     * Generates or refreshes stories for today. Cancellable and checkpointed: when the catalog,
     * policy and local day are unchanged since the last run it returns the stored selection without
     * recomputing. Bounded work; safe to call on every home open.
     */
    suspend fun materialize(): Outcome<MemoriesFeed>

    /** Snapshot for export/share and deep links. Only policy-passing items are returned. */
    suspend fun story(id: MemoryId): MemoryStory?

    /**
     * Marks one member seen. Updates the per-item row (keyed by the item revision) and the story's
     * furthest rank. Idempotent. Does not rematerialize the feed.
     */
    suspend fun markSeen(storyId: MemoryId, mediaId: MediaId): Outcome<Unit>

    /** Records that the surface showed [storyId]; drives cooldowns and per-person caps. */
    suspend fun recordImpression(storyId: MemoryId): Outcome<Unit>

    /** Dismisses a story. It stays stored (and read state survives) but leaves the feed. */
    suspend fun dismiss(storyId: MemoryId): Outcome<Unit>

    /** Reverses [dismiss]. */
    suspend fun restore(storyId: MemoryId): Outcome<Unit>

    /**
     * Clears read state and rank progress. Stories then open from the start again; photos and
     * policy rules are unchanged. Not undoable by design: it removes convenience, not content.
     */
    suspend fun clearSeen(): Outcome<Unit>

    /** Explicit cover override. Re-validated on every read; a suppressed cover falls back. */
    suspend fun setCover(storyId: MemoryId, cover: MediaId?): Outcome<UndoToken>

    /** User title. Null restores the generated, date-anchored title. */
    suspend fun setTitle(storyId: MemoryId, title: String?): Outcome<UndoToken>

    /** Removes one member from a story. Never deletes or hides the original. */
    suspend fun removeItem(storyId: MemoryId, mediaId: MediaId): Outcome<UndoToken>

    suspend fun undo(token: UndoToken): Outcome<Unit>

    /**
     * Hides capture days from memories. [startDay] and [endDay] are epoch days in the same capture
     * zone as `media.day_taken` (inclusive). Ranges compose: overlapping ranges keep a photo hidden
     * until the last covering range is removed.
     */
    suspend fun hideDateRange(startDay: Int, endDay: Int): Outcome<Long>

    /** Removes one range. Other overlapping ranges still apply. */
    suspend fun unhideDateRange(id: Long): Outcome<Unit>

    /** Creation switch. A disabled type is not generated and any stored story of it is hidden. */
    suspend fun setTypeEnabled(type: MemoryType, enabled: Boolean): Outcome<Unit>

    /** Block or show-less one person/pet. Null clears the decision. */
    suspend fun setPersonBlocked(personId: PersonId, mode: MemoryHideMode?): Outcome<Unit>

    /**
     * Block a place by its stable [MemoryGeo.key] (`name:…`, `geo:…` or `trip:…`). The whole
     * place/trip card drops; originals are untouched. A coordinate-only place needs no name.
     */
    suspend fun setPlaceBlocked(placeKey: String, blocked: Boolean): Outcome<Unit>

    /**
     * Unstack a similar-shots story without deleting anything: the story is hidden and the
     * membership edit survives regeneration. Undo restores it.
     */
    suspend fun unstack(storyId: MemoryId): Outcome<UndoToken>

    /**
     * Resolves a notification or deep link. Call at post time and again at tap time: the answer can
     * change between them. Never throws for a missing story.
     */
    suspend fun resolveNotification(storyId: MemoryId): MemoryNotification

    /**
     * Structured debug dump. Includes every recent story with the selection reason it was kept or
     * dropped, policy contents and bucket counts. [MemoryDebugDump.render] omits titles, names,
     * coordinates and paths; structured fields are for a local debug screen.
     */
    suspend fun dump(): MemoryDebugDump
}
