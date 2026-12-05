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
import app.luma.core.model.PersonPhoto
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
        // The preference is global, but this page may already be cached when it changes.
        scope.launch {
            repo.observeNearbyEnabled().distinctUntilChanged().collect { photos.setNearbyEnabled(it) }
        }
        // A dismissal (and its Undo) does not change the face photo count; refresh the nearby list
        // from the durable state so the grid reflects the correction without reopening the page.
        scope.launch {
            repo.observeNearbyExclusions(id).drop(1).collect { photos.refresh() }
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

    /**
     * "Not {name}" on selected photos: per-face cannot-link for real assignments, plus a durable
     * nearby dismissal for inferred photos that have no face of this person to constrain. One
     * snackbar, one Undo for the whole action.
     */
    fun removeFrom(mediaIds: Collection<Long>) = commands.launch {
        val faceIds = ArrayList<FaceId>(mediaIds.size)
        val faceMedia = HashSet<Long>(mediaIds.size)
        for (mediaId in mediaIds) {
            val faces =
                repo.observeFacesIn(MediaId(mediaId)).first().filter { it.personId == id }
            if (faces.isNotEmpty()) {
                faceIds += faces.map { it.id }
                faceMedia += mediaId
            }
        }
        val nearby = mediaIds.filter { it !in faceMedia && photos.isNearby(it) }
        if (faceIds.isEmpty() && nearby.isEmpty()) return@launch
        commands.removeFromPerson(
            faces = faceIds.map { PersonCorrection.NotThisPerson(it, id) },
            nearby = nearby.map(::MediaId),
            person = id,
            photos = faceMedia.size + nearby.size,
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
 * Keyset pages of one person's photos, optionally merged with the display-only nearby list.
 *
 * The face stream stays keyset-paged exactly as before. The nearby list is computed once per
 * person when the preference is on; both are ordered by `(sortKey, mediaId)` and merged with a
 * two-stream cursor, so a page costs one query and no re-sorting of loaded items. State changes
 * once per page; the grid keys cells by media id, so appending or a refresh never re-keys what is
 * on screen.
 */
@Stable
class PersonPhotos(
    private val person: PersonId,
    private val repo: PeopleRepository,
    private val scope: CoroutineScope,
) {
    var items: PersistentList<PersonPhoto> by mutableStateOf(persistentListOf())
        private set

    var endReached: Boolean by mutableStateOf(false)
        private set

    var loading: Boolean by mutableStateOf(false)
        private set

    /** First page has arrived (even if empty). */
    var started: Boolean by mutableStateOf(false)
        private set

    /** Number of display-only nearby photos in the loaded list (0 when the preference is off). */
    var nearbyCount: Int by mutableStateOf(0)
        private set

    private var nearbyEnabled: Boolean? = null
    private var nearby: List<PersonPhoto>? = null
    private var nearbyIndex = 0
    private val faceBuffer = ArrayDeque<TimelineItem>()
    private var faceFetchedThrough: TimelineItem? = null
    private var faceExhausted = false

    private var job: Job? = null
    /** Bumped by [refresh]; a superseded load neither publishes nor clears [loading]. */
    private var generation = 0

    fun loadMore() {
        if (loading || endReached) return
        load(limit = PAGE, replace = false)
    }

    /** Re-reads as many photos as are loaded now, including the nearby list when it is on. */
    fun refresh() {
        generation++
        job?.cancel()
        if (nearbyEnabled == true) nearby = null
        load(limit = maxOf(PAGE, items.size), replace = true)
    }

    /**
     * Applies the global preference. The first value is delivered by [load]; a later change
     * rebuilds the loaded window so the grid reflects the toggle without a second page fetch.
     */
    fun setNearbyEnabled(enabled: Boolean) {
        val previous = nearbyEnabled
        nearbyEnabled = enabled
        if (previous == null || previous == enabled) return
        nearby = if (enabled) null else emptyList()
        refresh()
    }

    /** True when [mediaId] is in the loaded list as a display-only nearby photo. */
    fun isNearby(mediaId: Long): Boolean =
        items.any { it.nearby && it.item.id.value == mediaId }

    private fun load(limit: Int, replace: Boolean) {
        val gen = generation
        loading = true
        job = scope.launch {
            try {
                if (nearbyEnabled == null)
                    nearbyEnabled = repo.observeNearbyEnabled().first()
                if (nearbyEnabled == true && nearby == null)
                    nearby =
                        try {
                            repo.nearbyPhotos(person)
                        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
                            throw c
                        } catch (_: Throwable) {
                            // A failed contextual pass must never take the face-only album down.
                            emptyList()
                        }
                if (gen != generation) return@launch
                if (replace) {
                    faceBuffer.clear()
                    faceFetchedThrough = null
                    faceExhausted = false
                    nearbyIndex = 0
                }
                val out = ArrayList<PersonPhoto>(limit)
                while (out.size < limit) {
                    if (faceBuffer.isEmpty() && !faceExhausted) {
                        val page = repo.mediaPage(person, faceFetchedThrough, PAGE)
                        if (gen != generation) return@launch
                        faceBuffer.addAll(page)
                        page.lastOrNull()?.let { faceFetchedThrough = it }
                        if (page.size < PAGE) faceExhausted = true
                    }
                    val face = faceBuffer.firstOrNull()
                    val near = nearby?.getOrNull(nearbyIndex)
                    if (face == null && near == null) break
                    val takeNear =
                        near != null &&
                            (face == null ||
                                near.item.sortKey > face.sortKey ||
                                (near.item.sortKey == face.sortKey &&
                                    near.item.id.value > face.id.value))
                    if (takeNear && near != null) {
                        out += near
                        nearbyIndex++
                    } else if (face != null) {
                        out += PersonPhoto(face, nearby = false)
                        faceBuffer.removeFirst()
                    } else break
                }
                if (gen != generation) return@launch
                // Publish the nearby total before the first photo page: the scroll indicator maps
                // the thumb against it, and a later increase would move the thumb on a page that
                // is already on screen.
                val nearSize = nearby?.size ?: 0
                nearbyCount = nearSize
                items = if (replace) out.toPersistentList() else items.addAll(out)
                endReached = faceExhausted && faceBuffer.isEmpty() && nearbyIndex >= nearSize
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
