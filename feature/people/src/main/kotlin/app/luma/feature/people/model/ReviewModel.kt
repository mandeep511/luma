package app.luma.feature.people.model

import androidx.compose.runtime.Immutable
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceId
import app.luma.core.model.FaceReviewCandidate
import app.luma.core.model.NormBox
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.feature.people.data.PersonCoverResolver
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The observation under review: the actual face in the actual photo (spec 08). */
@Immutable
data class ReviewItem(
    val faceId: Long,
    val mediaId: Long,
    val uri: String,
    val revision: Long,
    val box: NormBox,
    /** Who clustering thinks this is; null when it suggests a new person. */
    val suggested: PersonCard?,
    /** The group the face currently sits in, if any (context only: "Now in an unnamed group"). */
    val currentGroup: PersonCard?,
)

@Immutable
data class ReviewState(
    val loaded: Boolean,
    val current: ReviewItem?,
    /** 1-based position in this session ("2 of 4"). */
    val position: Int,
    val total: Int,
    val skipped: Int,
    /** The next item's photo, to warm while the user decides. */
    val next: ReviewItem?,
) {
    val done: Boolean
        get() = loaded && current == null

    companion object {
        val Loading = ReviewState(false, null, 0, 0, 0, null)
    }
}

/**
 * Review one ambiguous observation at a time (spec 08). A decision hides its item at once (the
 * repository commits locally and re-emits the queue a moment later); Undo brings the same item back
 * as the current one ("Cancel returns to the same candidate; Undo restores the previous
 * assignment").
 *
 * @param person null reviews everyone's queue (the People root banner); otherwise one person's.
 */
class ReviewModel(
    val person: PersonId?,
    private val repo: PeopleRepository,
    private val covers: PersonCoverResolver,
    private val commands: PeopleCommands,
    parent: CoroutineScope,
    cpu: CoroutineDispatcher,
) {
    private val scope =
        CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))

    /**
     * Session bookkeeping. [resolved]: decided, still in the repository's last emission.
     * [committed]: decided and gone from the queue (watched so an Undo can bring it back).
     */
    private data class Session(
        val skipped: Set<Long> = emptySet(),
        val resolved: Set<Long> = emptySet(),
        val committed: Set<Long> = emptySet(),
        val pinned: Long? = null,
        val reviewed: Int = 0,
    )

    private val session = MutableStateFlow(Session())

    private val queue: StateFlow<List<FaceReviewCandidate>?> =
        repo.observeReviewQueue(person).stateIn(scope, SharingStarted.Eagerly, null)

    /** People to move a face to (named first), excluding hidden ones. */
    private val directory: StateFlow<ImmutableList<PersonCard>?> =
        peopleCards(repo, covers, includeHidden = false)
            .map { it.toImmutableList() }
            .distinctUntilChanged()
            .flowOn(cpu)
            .stateIn(scope, SharingStarted.Eagerly, null)

    val people: StateFlow<ImmutableList<PersonCard>> =
        directory.filterNotNull().stateIn(scope, SharingStarted.Eagerly, persistentListOf())

    val consent: StateFlow<FaceGroupingConsent?> =
        repo.consent.stateIn(scope, SharingStarted.Eagerly, null)

    val state: StateFlow<ReviewState> =
        combine(queue, directory, session) { q, people, s ->
                if (people == null) ReviewState.Loading else derive(q, people, s)
            }
            .distinctUntilChanged()
            .flowOn(cpu)
            .stateIn(scope, SharingStarted.Eagerly, ReviewState.Loading)

    init {
        scope.launch {
            queue.collect { list ->
                if (list == null) return@collect
                val present = HashSet<Long>(list.size * 2)
                for (c in list) present += c.face.id.value
                session.update { s ->
                    val gone = s.resolved.filterTo(HashSet()) { it !in present }
                    val back = s.committed.filter { it in present }
                    if (gone.isEmpty() && back.isEmpty()) s
                    else
                        s.copy(
                            resolved = s.resolved - gone,
                            committed = (s.committed + gone) - back.toSet(),
                            pinned = back.lastOrNull() ?: s.pinned,
                            reviewed = (s.reviewed - back.size).coerceAtLeast(0),
                        )
                }
            }
        }
    }

    private fun derive(
        q: List<FaceReviewCandidate>?,
        people: List<PersonCard>,
        s: Session,
    ): ReviewState {
        if (q == null) return ReviewState.Loading
        val byId = people.associateBy { it.key }
        val open = q.filter { it.face.id.value !in s.resolved }
        val waiting = open.filter { it.face.id.value !in s.skipped }
        val current =
            s.pinned?.let { p -> open.firstOrNull { it.face.id.value == p } }
                ?: waiting.firstOrNull()
        val next = waiting.firstOrNull { it !== current }
        // Undo brings a decided item back into the queue one emission before the collector clears
        // it from [Session.committed]. Subtract those here so the counter never shows an item that
        // is already on screen as the next position for a frame.
        val cameBack = s.committed.count { id -> q.any { it.face.id.value == id } }
        val reviewed = (s.reviewed - cameBack).coerceAtLeast(0)
        return ReviewState(
            loaded = true,
            current = current?.toItem(byId),
            position = reviewed + 1,
            total = reviewed + open.size,
            skipped = s.skipped.count { id -> open.any { it.face.id.value == id } },
            next = next?.toItem(byId),
        )
    }

    private fun FaceReviewCandidate.toItem(byId: Map<Long, PersonCard>) =
        ReviewItem(
            faceId = face.id.value,
            mediaId = face.mediaId.value,
            uri = mediaUri,
            revision = mediaRevision,
            box = face.box,
            suggested = suggestedPersonId?.let { byId[it.value] },
            currentGroup =
                face.personId?.let { byId[it.value] }?.takeIf { it.id != suggestedPersonId },
        )

    private val current: ReviewItem?
        get() = state.value.current

    /** "Not sure": later in this session; never forced into a binary answer. */
    fun skip() {
        val item = current ?: return
        session.update { it.copy(skipped = it.skipped + item.faceId, pinned = null) }
    }

    fun reviewSkipped() = session.update { it.copy(skipped = emptySet()) }

    /** "Yes, it's {name}". */
    fun confirm() {
        val item = current ?: return
        val to = item.suggested ?: return
        decide(
            item,
            PersonCorrection.Confirm(FaceId(item.faceId), to.id),
            MessageKind.Confirmed,
            to.name,
        )
    }

    /** "Not {name}, leave unnamed": a cannot-link, the face stays unassigned. */
    fun notThisPerson() {
        val item = current ?: return
        val who = item.suggested ?: return
        decide(
            item,
            PersonCorrection.NotThisPerson(FaceId(item.faceId), who.id),
            MessageKind.NotThisPerson,
            who.name,
        )
    }

    fun stranger() {
        val item = current ?: return
        decide(item, PersonCorrection.Stranger(FaceId(item.faceId)), MessageKind.Stranger, null)
    }

    fun notAFace() {
        val item = current ?: return
        decide(item, PersonCorrection.NotAFace(FaceId(item.faceId)), MessageKind.NotAFace, null)
    }

    /** Moves this one observation (never the whole group). */
    fun moveTo(person: PersonCard) {
        val item = current ?: return
        decide(
            item,
            PersonCorrection.MoveFace(FaceId(item.faceId), person.id),
            MessageKind.Moved,
            person.name,
        )
    }

    fun moveToNewPerson(name: String) {
        val item = current ?: return
        val clean = NameRules.clean(name)
        decide(
            item,
            PersonCorrection.MoveFaceToNewPerson(FaceId(item.faceId), clean),
            MessageKind.MovedToNew,
            clean,
        )
    }

    private fun decide(
        item: ReviewItem,
        correction: PersonCorrection,
        kind: MessageKind,
        name: String?,
    ) {
        val id = item.faceId
        session.update {
            it.copy(
                resolved = it.resolved + id,
                reviewed = it.reviewed + 1,
                pinned = if (it.pinned == id) null else it.pinned,
            )
        }
        commands.launch {
            if (commands.correct(correction, kind, name) == null) {
                // Failed: put it back exactly where it was.
                session.update {
                    it.copy(
                        resolved = it.resolved - id,
                        reviewed = (it.reviewed - 1).coerceAtLeast(0),
                        pinned = id,
                    )
                }
            }
        }
    }

    fun close() = scope.cancel()
}
