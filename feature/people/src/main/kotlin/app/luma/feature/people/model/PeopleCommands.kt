package app.luma.feature.people.model

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.UndoToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Every write People makes, in one place: calls the repository, turns the outcome into a snackbar
 * message (with Undo when the operation is reversible) and runs Undo. The repository commits
 * locally and re-emits within a frame budget, so nothing here is optimistic except what the review
 * queue hides itself.
 */
class PeopleCommands(private val repo: PeopleRepository, private val scope: CoroutineScope) {
    private val channel = Channel<PeopleMessage>(Channel.BUFFERED)

    /** One consumer: the screen's snackbar host. */
    val messages: Flow<PeopleMessage> = channel.receiveAsFlow()

    fun post(message: PeopleMessage) {
        channel.trySend(message)
    }

    fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(block = block)

    /** Applies [correction]; posts [kind] with Undo on success. Returns the token, or null. */
    suspend fun correct(
        correction: PersonCorrection,
        kind: MessageKind,
        name: String? = null,
    ): UndoToken? =
        when (val outcome = repo.correct(correction)) {
            is Outcome.Success -> {
                post(PeopleMessage(kind, name, 1, PeopleUndo.Tokens(listOf(outcome.value))))
                outcome.value
            }
            is Outcome.Failure -> {
                fail(outcome.error)
                null
            }
        }

    /**
     * Creates a person and tags one face as a single reversible action. Same Undo contract as every
     * other correction: one snackbar with one token that restores both records.
     */
    suspend fun tagNewPerson(mediaId: MediaId, box: NormBox, name: String): Boolean =
        when (val outcome = repo.tagNewPerson(mediaId, box, name)) {
            is Outcome.Success -> {
                post(
                    PeopleMessage(
                        MessageKind.Tagged,
                        name,
                        1,
                        PeopleUndo.Tokens(listOf(outcome.value)),
                    )
                )
                true
            }
            is Outcome.Failure -> {
                fail(outcome.error)
                false
            }
        }

    /**
     * Applies several per-face corrections as one user action (one snackbar, one Undo that reverts
     * all of them). Stops at the first failure and keeps what succeeded undoable.
     */
    suspend fun correctAll(
        corrections: List<PersonCorrection>,
        kind: MessageKind,
        name: String? = null,
    ): Boolean {
        if (corrections.isEmpty()) return false
        val tokens = ArrayList<UndoToken>(corrections.size)
        var failure: LumaError? = null
        for (c in corrections) {
            when (val outcome = repo.correct(c)) {
                is Outcome.Success -> tokens += outcome.value
                is Outcome.Failure -> {
                    failure = outcome.error
                    break
                }
            }
        }
        if (tokens.isNotEmpty())
            post(PeopleMessage(kind, name, tokens.size, PeopleUndo.Tokens(tokens)))
        failure?.let(::fail)
        return failure == null
    }

    /**
     * "Not {name}" for a mixed selection: face cannot-links plus one durable nearby dismissal. One
     * snackbar, one Undo; [photos] is the number of photos the user acted on, not the number of
     * database tokens.
     */
    suspend fun removeFromPerson(
        faces: List<PersonCorrection>,
        nearby: List<MediaId>,
        person: PersonId,
        photos: Int,
    ): Boolean {
        val tokens = ArrayList<UndoToken>(faces.size + 1)
        var failure: LumaError? = null
        for (correction in faces) {
            when (val outcome = repo.correct(correction)) {
                is Outcome.Success -> tokens += outcome.value
                is Outcome.Failure -> {
                    failure = outcome.error
                    break
                }
            }
        }
        if (failure == null && nearby.isNotEmpty()) {
            when (val outcome = repo.excludeNearby(person, nearby)) {
                is Outcome.Success -> tokens += outcome.value
                is Outcome.Failure -> failure = outcome.error
            }
        }
        if (tokens.isNotEmpty())
            post(
                PeopleMessage(
                    MessageKind.RemovedFromPerson,
                    count = photos,
                    undo = PeopleUndo.Tokens(tokens),
                )
            )
        failure?.let(::fail)
        return failure == null
    }

    suspend fun rename(person: PersonId, name: String?): Boolean =
        when (val outcome = repo.rename(person, name)) {
            is Outcome.Success -> {
                val kind = if (name == null) MessageKind.NameCleared else MessageKind.Named
                post(PeopleMessage(kind, name, undo = PeopleUndo.Tokens(listOf(outcome.value))))
                true
            }
            is Outcome.Failure -> {
                fail(outcome.error)
                false
            }
        }

    suspend fun setHidden(person: PersonId, hidden: Boolean, name: String?): Boolean =
        when (val outcome = repo.setHidden(person, hidden)) {
            is Outcome.Success -> {
                val kind = if (hidden) MessageKind.Hidden else MessageKind.Unhidden
                post(PeopleMessage(kind, name, undo = PeopleUndo.Tokens(listOf(outcome.value))))
                true
            }
            is Outcome.Failure -> {
                fail(outcome.error)
                false
            }
        }

    /** Several people hidden at once (selection). */
    suspend fun hideAll(people: List<PersonCard>): Boolean {
        val tokens = ArrayList<UndoToken>(people.size)
        for (p in people) {
            when (val outcome = repo.setHidden(p.id, true)) {
                is Outcome.Success -> tokens += outcome.value
                is Outcome.Failure -> {
                    if (tokens.isNotEmpty())
                        post(
                            PeopleMessage(
                                MessageKind.Hidden,
                                null,
                                tokens.size,
                                PeopleUndo.Tokens(tokens),
                            )
                        )
                    fail(outcome.error)
                    return false
                }
            }
        }
        post(
            PeopleMessage(
                MessageKind.Hidden,
                people.singleOrNull()?.name,
                tokens.size,
                PeopleUndo.Tokens(tokens),
            )
        )
        return true
    }

    /** "This is me" (or clearing it). Undo restores [previous]. */
    suspend fun setMe(person: PersonId?, previous: PersonId?, name: String?): Boolean =
        when (val outcome = repo.setMe(person)) {
            is Outcome.Success -> {
                val kind = if (person == null) MessageKind.MeCleared else MessageKind.MeSet
                post(PeopleMessage(kind, name, undo = PeopleUndo.RestoreMe(previous)))
                true
            }
            is Outcome.Failure -> {
                fail(outcome.error)
                false
            }
        }

    suspend fun resetCover(person: PersonId): Boolean =
        when (val outcome = repo.setCover(person, null)) {
            is Outcome.Success -> {
                post(PeopleMessage(MessageKind.CoverReset))
                true
            }
            is Outcome.Failure -> {
                fail(outcome.error)
                false
            }
        }

    /** Runs an Undo. Silent on success (the snackbar was the feedback); says so when it can't. */
    fun undo(undo: PeopleUndo): Job = scope.launch {
        val ok =
            when (undo) {
                is PeopleUndo.Tokens ->
                    undo.tokens.asReversed().all { repo.undo(it) is Outcome.Success }
                is PeopleUndo.RestoreMe -> repo.setMe(undo.previous) is Outcome.Success
            }
        if (!ok) post(PeopleMessage(MessageKind.UndoFailed))
    }

    private fun fail(error: LumaError) {
        post(
            PeopleMessage(
                if (error == LumaError.AccessRevoked) MessageKind.NeedsConsent
                else MessageKind.Failed
            )
        )
    }
}
