package app.luma.feature.people.model

import app.luma.core.common.Outcome
import app.luma.core.data.api.FoldersRepository
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FolderId
import app.luma.core.model.Person
import app.luma.core.model.PersonCorrection
import app.luma.feature.people.data.FaceIndexProgress
import app.luma.feature.people.data.PeopleIndexing
import app.luma.feature.people.data.PersonCoverResolver
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/**
 * The People root: consent, the list (visible plus hidden), the review total and the face pass
 * progress. Each is its own flow so a progress tick never rebuilds the list, and a list change
 * never touches the status line.
 */
class PeopleRootModel(
    private val repo: PeopleRepository,
    private val folders: FoldersRepository,
    private val covers: PersonCoverResolver,
    private val indexing: PeopleIndexing,
    private val commands: PeopleCommands,
    scope: CoroutineScope,
    cpu: CoroutineDispatcher,
) {
    /** Null until the first answer (draw nothing rather than flash the consent gate). */
    val consent: StateFlow<FaceGroupingConsent?> =
        repo.consent.stateIn(scope, SharingStarted.WhileSubscribed(STOP_MS), null)

    val list: StateFlow<PeopleList> =
        peopleCards(repo, covers, includeHidden = true)
            .map { all ->
                PeopleList(
                    people = all.filter { !it.hidden }.toImmutableList(),
                    hidden = all.filter { it.hidden }.toImmutableList(),
                    loaded = true,
                )
            }
            .distinctUntilChanged()
            .flowOn(cpu)
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_MS), PeopleList.Loading)

    /**
     * The AI folder scope. Only folders that actually have photos are offered; an excluded folder
     * is already not in the library, so it is not a choice here. Emits on any folder preference
     * change, so a switch never has to be re-read from a second source.
     */
    val indexScope: StateFlow<IndexScopeState> =
        folders
            .observeFolders()
            .map { all ->
                IndexScopeState(
                    folders =
                        all.filter { it.available && !it.excluded && it.folder.itemCount > 0 }
                            .toImmutableList(),
                    loaded = true,
                )
            }
            .distinctUntilChanged()
            .flowOn(cpu)
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_MS), IndexScopeState.Loading)

    /** Display-only nearby photos on person pages. Off by default; persists across sessions. */
    val nearbyEnabled: StateFlow<Boolean> =
        repo.observeNearbyEnabled()
            .distinctUntilChanged()
            .flowOn(cpu)
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_MS), false)

    /** "Review 4 matches". */
    val reviewCount: StateFlow<Int> =
        repo
            .observeReviewQueue(null)
            .map { it.size }
            .distinctUntilChanged()
            .flowOn(cpu)
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_MS), 0)

    /** Coarse already (contract); read it in a leaf only. */
    val progress: StateFlow<FaceIndexProgress>
        get() = indexing.faces

    /**
     * The two-stage status (detection vs learning), from the runtime's photo coverage and the
     * catalog's real face counts. Recomputed at the runtime's coarse tick, never per frame.
     */
    val stages: StateFlow<PeopleStage> =
        combine(indexing.faces, repo.observeFaceLearning()) { p, faces -> peopleStage(p, faces) }
            .distinctUntilChanged()
            .flowOn(cpu)
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_MS), PeopleStage.Nothing)

    fun turnOn() = commands.launch { repo.setConsent(FaceGroupingConsent.Granted) }

    fun notNow() = commands.launch { notNowAwait() }

    /**
     * Decline and suspend until the choice is durable. The gate may pop straight afterwards, so the
     * caller must not let the entry's `viewModelScope` cancel the write.
     */
    suspend fun notNowAwait(): Boolean =
        repo.setConsent(FaceGroupingConsent.Declined) is Outcome.Success

    /** Off keeps groups and names; [deleteData] also purges vectors, clusters and names. */
    fun turnOff(deleteData: Boolean) = commands.launch {
        repo.setConsent(FaceGroupingConsent.Declined, purge = deleteData)
    }

    /**
     * The control contract, both directions: the optimistic flip is instant; the data layer bounds
     * the native acknowledgement at five seconds, rolls the state back and reports here on failure.
     * A successful Resume confirms with [MessageKind.IndexingResumed] — unless a newer inverse
     * Pause already owns the truth. A successful Pause stays silent: the stage line names "paused"
     * itself.
     */
    fun pauseGrouping() = commands.launch {
        if (indexing.pause() is Outcome.Failure)
            commands.post(PeopleMessage(MessageKind.IndexingFailed))
    }

    fun resumeGrouping() = commands.launch {
        if (indexing.resume() is Outcome.Failure)
            commands.post(PeopleMessage(MessageKind.IndexingFailed))
        else if (!indexing.faces.value.paused)
            commands.post(PeopleMessage(MessageKind.IndexingResumed))
    }

    /** Whole-group merge: [from] fold into [into]. Posts "Merged into {name}" with Undo. */
    fun merge(from: List<PersonCard>, into: PersonCard) = commands.launch {
        val donors = from.filter { it.id != into.id }
        if (donors.isEmpty()) return@launch
        commands.correct(
            PersonCorrection.Merge(donors.map { it.id }, into.id),
            MessageKind.Merged,
            into.name ?: donors.firstNotNullOfOrNull { it.name },
        )
    }

    /** Toggle the display-only nearby photos. Persisted; no face data is written or removed. */
    fun setNearby(enabled: Boolean) = commands.launch {
        if (repo.setNearbyEnabled(enabled) is Outcome.Failure)
            commands.post(PeopleMessage(MessageKind.Failed))
    }

    fun hide(people: List<PersonCard>) = commands.launch { commands.hideAll(people) }

    fun unhide(person: PersonCard) = commands.launch {
        commands.setHidden(person.id, false, person.name)
    }

    /** "This is me" from the chooser; null clears it. */
    fun chooseMe(person: PersonCard?) = commands.launch {
        val previous = repo.observeMe().first()?.id
        if (previous == person?.id) return@launch
        commands.setMe(person?.id, previous, person?.name)
    }

    /**
     * A folder switch. The repository writes the preference, refreshes the affected person
     * counts/covers in one transaction and queues only not-yet-analysed photos when the folder is
     * turned back on; this call only reports a genuine failure.
     */
    fun setFolderIndexed(folderId: Long, indexed: Boolean) = commands.launch {
        if (folders.setIndexed(FolderId(folderId), indexed) is Outcome.Failure)
            commands.post(PeopleMessage(MessageKind.IndexFoldersFailed))
    }

    private companion object {
        const val STOP_MS = 5_000L
    }
}

/**
 * People as cards, covers included. Emits at once with whatever covers are cached, then once more
 * after the missing ones resolve (in parallel, bounded inside the resolver), so the grid appears
 * immediately and covers fill in without a second layout.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun peopleCards(
    repo: PeopleRepository,
    covers: PersonCoverResolver,
    includeHidden: Boolean,
): Flow<List<PersonCard>> =
    repo.observePeople(includeHidden).transformLatest { people ->
        emit(people.toCards(covers))
        val missing = people.filter { it.coverMediaId != null && covers.peek(it) == null }
        if (missing.isNotEmpty()) {
            coroutineScope { for (p in missing) launch { covers.cover(p) } }
            emit(people.toCards(covers))
        }
    }

internal fun List<Person>.toCards(covers: PersonCoverResolver): List<PersonCard> = map {
    PersonCard.of(it, covers.peek(it))
}
