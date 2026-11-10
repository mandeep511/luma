package app.luma.feature.people.model

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.FaceId
import app.luma.core.model.MediaId
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.TimelineItem
import app.luma.feature.people.data.PersonCoverResolver
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The person page header. [loaded] with a null [card] means the person is gone (merged, hidden
 * elsewhere, consent off).
 */
@Immutable
data class PersonHeader(val card: PersonCard?, val loaded: Boolean) {
    val gone: Boolean
        get() = loaded && card == null

    companion object {
        val Loading = PersonHeader(null, loaded = false)
    }
}

/**
 * One person page: header, photos (keyset pages, newest first), whole-group merge hints, and the
 * page's corrections. Lives in its own child scope of the ViewModel; [close] cancels it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonDetailModel(
    val id: PersonId,
    private val repo: PeopleRepository,
    private val covers: PersonCoverResolver,
    private val commands: PeopleCommands,
    parent: CoroutineScope,
    cpu: CoroutineDispatcher,
) {
    private val scope =
        CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))

    val header: StateFlow<PersonHeader> =
        repo
            .observePerson(id)
            .transformLatest { p ->
                if (p == null) {
                    emit(PersonHeader(null, loaded = true))
                    return@transformLatest
                }
                emit(PersonHeader(PersonCard.of(p, covers.peek(p)), loaded = true))
                if (p.coverMediaId != null && covers.peek(p) == null) {
                    covers.cover(p)?.let { emit(PersonHeader(PersonCard.of(p, it), loaded = true)) }
                }
            }
            .distinctUntilChanged()
            .flowOn(cpu)
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_MS), PersonHeader.Loading)

    val photos = PersonPhotos(id, repo, scope)

    /** Everyone else, for "Merge with…" and "Move to…". */
    val others: StateFlow<ImmutableList<PersonCard>> =
        peopleCards(repo, covers, includeHidden = false)
            .map { all -> all.filter { it.id != id }.toImmutableList() }
            .distinctUntilChanged()
            .flowOn(cpu)
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_MS), persistentListOf())

    private val dismissed = MutableStateFlow<Set<Long>>(emptySet())

    /**
     * Ambiguous faces suggested for this person that clustering put in another, unnamed group: a
     * whole-group "same person?" hint. Named groups are never offered (identity is the user's
     * call); one hint per other group.
     */
    val suggestions: StateFlow<ImmutableList<MergeSuggestion>> =
        combine(repo.observeReviewQueue(id), others, dismissed) { queue, others, dismissed ->
                val byId = others.associateBy { it.key }
                val seen = HashSet<Long>()
                buildList {
                    for (c in queue) {
                        val owner = c.face.personId?.value ?: continue
                        if (owner == id.value || owner in dismissed || !seen.add(owner)) continue
                        val other = byId[owner] ?: continue
                        if (other.named) continue
                        add(MergeSuggestion(other, c.face.id.value))
                    }
                }
                    .toImmutableList()
            }
            .distinctUntilChanged()
            .flowOn(cpu)
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_MS), persistentListOf())

    init {
        // Corrections change membership: reload what is loaded (stable keys keep the scroll).
        scope.launch {
            repo
                .observePerson(id)
                .map { it?.photoCount }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    photos.refresh()
                }
        }
    }

    private val name: String?
        get() = header.value.card?.name

    fun rename(input: String) = commands.launch {
        val clean = NameRules.clean(input)
        if (clean == name) return@launch
        commands.rename(id, clean)
    }

    fun setHidden(hidden: Boolean) = commands.launch { commands.setHidden(id, hidden, name) }

    fun setMe(me: Boolean) = commands.launch {
        val previous = repo.observeMe().first()?.id
        val next = if (me) id else null
        if (previous == next) return@launch
        commands.setMe(next, previous, name)
    }

    fun resetCover() = commands.launch { commands.resetCover(id) }

    /** Fold [others] into this person. */
    fun mergeIn(others: List<PersonCard>) = commands.launch {
        val from = others.map { it.id }.filter { it != id }
        if (from.isEmpty()) return@launch
        commands.correct(
            PersonCorrection.Merge(from, id),
            MessageKind.Merged,
            name ?: others.firstNotNullOfOrNull { it.name },
        )
    }

    /** Fold this person into [target] (this page then reports gone). */
    fun mergeInto(target: PersonCard) = commands.launch {
        if (target.id == id) return@launch
        commands.correct(
            PersonCorrection.Merge(listOf(id), target.id),
            MessageKind.Merged,
            target.name ?: name,
        )
    }

    fun acceptSuggestion(s: MergeSuggestion) {
        dismissed.update { it + s.key }
        commands.launch {
            if (
                commands.correct(
                    PersonCorrection.Merge(listOf(s.other.id), id),
                    MessageKind.Merged,
                    name,
                ) == null
            ) {
                dismissed.update { it - s.key }
            }
        }
    }

    /** "Not the same": a cannot-link on the face that produced the hint. */
    fun rejectSuggestion(s: MergeSuggestion) {
        dismissed.update { it + s.key }
        commands.launch {
            commands.correct(
                PersonCorrection.NotThisPerson(FaceId(s.faceId), id),
                MessageKind.NotThisPerson,
                name,
            )
        }
    }

    /** Selected photos leave this person as one new (unnamed) person: one Split, one Undo. */
    fun splitOff(mediaIds: Collection<Long>) = commands.launch {
        val faces = facesOf(mediaIds)
        if (faces.isEmpty()) return@launch
        commands.correct(
            PersonCorrection.Split(id, faces, newName = null),
            MessageKind.SplitOff,
            null,
        )
    }

    /** "Not {name}" on selected photos: per-face cannot-link, one snackbar, one Undo. */
    fun removeFrom(mediaIds: Collection<Long>) = commands.launch {
        val faces = facesOf(mediaIds)
        commands.correctAll(
            faces.map { PersonCorrection.NotThisPerson(it, id) },
            MessageKind.RemovedFromPerson,
            name,
        )
    }

    /** Moves the selected photos' faces of this person to [to] (never merges identities). */
    fun moveTo(mediaIds: Collection<Long>, to: PersonCard) = commands.launch {
        val faces = facesOf(mediaIds)
        commands.correctAll(
            faces.map { PersonCorrection.MoveFace(it, to.id) },
            MessageKind.Moved,
            to.name,
        )
    }

    /** This person's faces in [mediaIds] (only theirs: other people in a group photo stay put). */
    private suspend fun facesOf(mediaIds: Collection<Long>): List<FaceId> = mediaIds.flatMap { m ->
        repo.observeFacesIn(MediaId(m)).first().filter { it.personId == id }.map { it.id }
    }

    fun close() = scope.cancel()

    private companion object {
        const val STOP_MS = 5_000L
    }
}

/**
 * Keyset pages of one person's photos. State changes once per page; the grid keys cells by media
 * id, so appending or a refresh never re-keys what is on screen.
 */
@Stable
class PersonPhotos(
    private val person: PersonId,
    private val repo: PeopleRepository,
    private val scope: CoroutineScope,
) {
    var items: PersistentList<TimelineItem> by mutableStateOf(persistentListOf())
        private set

    var endReached: Boolean by mutableStateOf(false)
        private set

    var loading: Boolean by mutableStateOf(false)
        private set

    /** First page has arrived (even if empty). */
    var started: Boolean by mutableStateOf(false)
        private set

    private var job: Job? = null
    /** Bumped by [refresh]; a superseded load neither publishes nor clears [loading]. */
    private var generation = 0

    fun loadMore() {
        if (loading || endReached) return
        load(after = items.lastOrNull(), limit = PAGE, replace = false)
    }

    /** Re-reads as many photos as are loaded now, in one query. */
    fun refresh() {
        generation++
        job?.cancel()
        load(after = null, limit = maxOf(PAGE, items.size), replace = true)
    }

    private fun load(after: TimelineItem?, limit: Int, replace: Boolean) {
        val gen = generation
        loading = true
        job = scope.launch {
            try {
                val page = repo.mediaPage(person, after, limit)
                if (gen != generation) return@launch
                items = if (replace) page.toPersistentList() else items.addAll(page)
                endReached = page.size < limit
                started = true
            } finally {
                if (gen == generation) loading = false
            }
        }
    }

    companion object {
        const val PAGE = 120
    }
}
