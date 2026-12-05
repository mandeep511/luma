package app.luma.core.data.action

import app.luma.core.common.Outcome
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.ShareFacts
import app.luma.core.data.api.ShareFactsRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.VaultRepository
import app.luma.core.model.MediaId
import app.luma.core.model.UndoToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * A surface's small window onto the one photo-action runner: the write it started, the system
 * consent dialog it needs launched, and the share facts it is about to hand to another app.
 *
 * All, Folders, People and Search share [PhotoActionRunner] (the write) and the design system's
 * copy; this class only owns the plumbing a screen needs to collect those outcomes while it is on
 * screen. It is deliberately not a second action model: the offers still come from
 * [app.luma.core.model.PhotoActions] and the consequences still come from the runner.
 *
 * Threading is the repository's: every method returns at once, the work runs in [scope] (a
 * ViewModel scope), and expected failures arrive as outcomes, never as exceptions.
 */
class PhotoActionSession(
    trash: TrashRepository,
    vault: VaultRepository,
    private val shareFactsReader: ShareFactsRepository,
    private val media: MediaRepository,
    private val scope: CoroutineScope,
) {
    private val runner = PhotoActionRunner(trash, vault)

    private val _outcomes = MutableSharedFlow<PhotoActionOutcome>(extraBufferCapacity = 16)
    /** Finished writes (a consent request is not finished; it arrives on [consentRequests]). */
    val outcomes: SharedFlow<PhotoActionOutcome> = _outcomes.asSharedFlow()

    private val _consentRequests =
        MutableSharedFlow<PhotoConsentRequest>(extraBufferCapacity = 4)
    /** System dialogs the surface must launch, one at a time. */
    val consentRequests: SharedFlow<PhotoConsentRequest> = _consentRequests.asSharedFlow()

    private var busy = false

    /** Trash [ids] reversibly. A completed write carries the token Undo needs. */
    fun trash(ids: LongArray) {
        if (ids.isEmpty()) return
        run { runner.trash(ids.map(::MediaId)) }
    }

    /** A move into Locked, with the same consent handshake as trash. */
    fun moveToLocked(ids: LongArray) {
        if (ids.isEmpty()) return
        run { runner.moveToLocked(ids.map(::MediaId)) }
    }

    /** The user answered the system dialog opened for [ticket]. */
    fun onConsent(ticket: Long, granted: Boolean) {
        scope.launch {
            deliver(runner.onConsent(ticket, granted))
        }
    }

    suspend fun shareFacts(ids: LongArray): ShareFacts =
        shareFactsReader.facts(ids.map(::MediaId))

    /** Content URIs for a library share, in selection order. Hidden or gone ids are skipped. */
    suspend fun shareUris(ids: LongArray): List<String> =
        media.uris(ids.map(::MediaId))

    suspend fun undoTrash(token: UndoToken): Outcome<Unit> = runner.undoTrash(token)

    suspend fun undoVault(token: UndoToken): Outcome<Unit> = runner.undoVault(token)

    private fun run(write: suspend () -> PhotoActionOutcome) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                deliver(write())
            } finally {
                busy = false
            }
        }
    }

    private suspend fun deliver(outcome: PhotoActionOutcome) {
        when (outcome) {
            is PhotoActionOutcome.NeedsConsent -> _consentRequests.emit(outcome.request)
            else -> _outcomes.emit(outcome)
        }
    }
}
