package app.luma.feature.editor

import app.luma.core.model.MediaId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One serialized draft writer shared by the photo and video editors. */
internal class EditorDraftWriter<T : Any>(
    scope: CoroutineScope,
    private val write: suspend (MediaId, T) -> Unit,
    private val remove: suspend (MediaId) -> Unit,
    private val onFailure: () -> Unit,
) {
    data class Session internal constructor(val id: MediaId, internal val generation: Long)

    private data class Pending<T>(val session: Session, val draft: T?, val sequence: Long)

    private val queue = Channel<Pending<T>>(Channel.CONFLATED)
    private val storage = Mutex()
    private var generation = 0L
    private var active: Session? = null
    private var sequence = 0L
    private var savedThrough = 0L

    init {
        scope.launch {
            for (pending in queue) {
                try {
                    storage.withLock {
                        if (active == pending.session && pending.sequence > savedThrough) {
                            if (pending.draft == null) remove(pending.session.id)
                            else write(pending.session.id, pending.draft)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (active == pending.session) onFailure()
                }
                delay(250)
            }
        }
    }

    fun begin(id: MediaId): Session = Session(id, ++generation).also { active = it }

    fun submit(session: Session, draft: T) {
        if (active == session) queue.trySend(Pending(session, draft, ++sequence))
    }

    /** Ordered with edits: Undo back to the saved state removes its recovery draft. */
    fun submitRemoval(session: Session) {
        if (active == session) queue.trySend(Pending<T>(session, null, ++sequence))
    }

    /** A saved video needs no recovery draft, but subsequent edits still belong to this session. */
    suspend fun clearSaved(session: Session) {
        if (active != session) return
        savedThrough = sequence
        storage.withLock { if (active == session) remove(session.id) }
    }

    /** Invalidate callbacks first, then wait for an in-flight write before deleting its draft. */
    suspend fun clear(session: Session) {
        if (active != session) return
        active = null
        try {
            storage.withLock { remove(session.id) }
        } catch (e: Exception) {
            // A failed deletion is retryable; it must not silently turn the next exit into a no-op.
            if (active == null && generation == session.generation) active = session
            throw e
        }
    }
}
