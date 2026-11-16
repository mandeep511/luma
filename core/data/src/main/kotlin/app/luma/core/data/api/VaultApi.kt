package app.luma.core.data.api

import android.content.IntentSender
import app.luma.core.common.Outcome
import app.luma.core.model.MediaId
import app.luma.core.model.UndoToken
import kotlinx.coroutines.flow.Flow

/**
 * The Locked folder's data contract. One implementation owns the atomic move in/out, the private
 * file directory and recovery; All, Folders and the Viewer call this, never a private file.
 *
 * Threading and failure conventions are the same as the other `core.data.api` interfaces:
 * main-safe, expected failures as [Outcome]/[WriteAttempt], cancellation propagates.
 */
interface VaultRepository {
    /** Committed locked photos (a MOVING row is not counted). */
    fun observeCount(): Flow<Int>

    /**
     * Copies and hides [ids]. Each photo either stays in the library (on any failure) or becomes a
     * Locked photo. Videos are skipped and reported in [VaultMoveResult.skippedVideos].
     *
     * A [WriteAttempt.NeedsConsent] means the bytes are already private and hidden, and the source
     * still needs the system delete dialog; the caller launches it and reports the result with
     * [onMoveConsent]. Declining rolls the move back.
     */
    suspend fun moveIn(ids: List<MediaId>): WriteAttempt<VaultMoveResult>

    /** Completes the delete-consent step for [ticket]. */
    suspend fun onMoveConsent(ticket: Long, granted: Boolean): WriteAttempt<VaultMoveResult>

    /** Restores Locked photos to the library. Confirmed by the caller; not silent. */
    suspend fun moveOut(ids: List<MediaId>): Outcome<Int>

    /** Permanently removes Locked photos and their private files. Not undoable by contract. */
    suspend fun delete(ids: List<MediaId>): Outcome<Int>

    /** Undo for the snackbar after a move in or out. */
    suspend fun undo(token: UndoToken): Outcome<Unit>

    /**
     * Copies [ids] into a private share cache and returns absolute file paths. The caller wraps
     * them in the app's FileProvider with a one-shot read grant. Only the user's explicit Share
     * creates a readable copy; [purgeShareCache] removes them when the session locks.
     */
    suspend fun prepareShare(ids: List<MediaId>): Outcome<List<String>>

    /** Removes every temporary share copy. */
    suspend fun purgeShareCache()

    /**
     * Puts every entry back into the library, one at a time, with its original name, date and
     * folder. READY entries are restored; MOVING entries are discarded (their source was never
     * touched). This is the non-UI recovery path: a locked folder whose door is broken must never
     * be a one-way trip.
     */
    suspend fun restoreAll(): VaultRestoreReport

    /** Resolves interrupted moves. Idempotent; called at app start and after unlock. */
    suspend fun recover()
}

/** What a completed move-in produced. */
data class VaultMoveResult(
    val moved: Int,
    val skippedVideos: Int,
    val undo: UndoToken?,
)

/**
 * What a recovery run did, one line per entry. Used by the debug broadcast and by the honest log;
 * never shown as a fabricated "all good".
 */
data class VaultRestoreReport(
    /** READY entries whose bytes went back into MediaStore and whose row is gone. */
    val restored: Int,
    /** MOVING entries discarded (their source was never touched). */
    val discarded: Int,
    /** Entries that could not be restored and were left exactly as they were. */
    val failed: Int,
    val details: List<String>,
    /** Restores that reused the still-existing source row instead of inserting a copy. */
    val reused: Int = 0,
)

/** The user's answer for a source delete that needs the system dialog. */
class VaultConsentRequest(val intentSender: IntentSender, val ticket: Long)

/**
 * Process-lifetime unlock state. Deliberately not persisted: a process death closes the door, and
 * the UI locks on `ON_STOP`. `isUnlocked` is the single authority read by the vault surface.
 */
interface VaultSession {
    val isUnlocked: Boolean

    fun unlock()

    fun lock()
}
