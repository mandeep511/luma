package app.luma.core.data.api

import android.content.IntentSender
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.model.MediaId
import app.luma.core.model.UndoToken
import kotlinx.coroutines.flow.Flow

/**
 * The Locked folder's data contract. One implementation owns the atomic move in/out, the private
 * file directory and recovery; All, Folders and the Viewer call this, never a private file.
 *
 * Threading and failure conventions are the same as the other `core.data.api` interfaces: main-safe,
 * expected failures as [Outcome]/[WriteAttempt], cancellation propagates.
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

    /** Resolves interrupted moves. Idempotent; called at app start and after unlock. */
    suspend fun recover()
}

/** What a completed move-in produced. */
data class VaultMoveResult(
    val moved: Int,
    val skippedVideos: Int,
    val undo: UndoToken?,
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

/** Authentication availability, mapped to honest copy by the UI (no dead Unlock button). */
sealed interface VaultAuthAvailability {
    /** Biometric or device credential is enrolled. */
    data object Ready : VaultAuthAvailability

    /** No usable biometric but the device has a secure lock screen. */
    data object CredentialOnly : VaultAuthAvailability

    /** No biometric and no secure lock: Locked cannot be opened until one is set. */
    data object NoSecureLock : VaultAuthAvailability
}

/** Pure mapping from the platform's availability codes; unit tested. */
fun vaultAuthAvailability(
    biometricCode: Int,
    canUseCredential: Boolean,
): VaultAuthAvailability =
    when {
        biometricCode == 0 -> VaultAuthAvailability.Ready
        canUseCredential -> VaultAuthAvailability.CredentialOnly
        else -> VaultAuthAvailability.NoSecureLock
    }

/** User-facing outcome of the system prompt; copy is owned by the screen. */
sealed interface VaultAuthResult {
    data object Unlocked : VaultAuthResult

    data object Cancelled : VaultAuthResult

    /** Too many attempts; the device credential remains the platform's fallback. */
    data object LockedOut : VaultAuthResult

    /** Biometrics disabled by policy until the user unlocks with a credential/PIN. */
    data object PermanentlyLockedOut : VaultAuthResult

    data class Unavailable(val reason: String?) : VaultAuthResult

    data class Failed(val message: String?) : VaultAuthResult
}
