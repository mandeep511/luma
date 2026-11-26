package app.luma.feature.people.fake

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.Face
import app.luma.core.model.FaceAssignment
import app.luma.core.model.FaceCluster
import app.luma.core.model.FaceClusterId
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceId
import app.luma.core.model.FaceLearning
import app.luma.core.model.FaceReviewCandidate
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.NormBox
import app.luma.core.model.Person
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.PersonPhoto
import app.luma.core.model.TimelineItem
import app.luma.core.model.UndoToken
import app.luma.feature.people.data.SyntheticMediaSource
import app.luma.feature.people.data.SyntheticPeople
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** One stored person row. Counts, covers and review totals are derived on read. */
internal data class PersonRec(
    val id: Long,
    val name: String?,
    val coverFaceId: Long?,
    val coverPinned: Boolean = false,
    val isMe: Boolean = false,
    val hidden: Boolean = false,
)

/**
 * The whole fixture state. [suggestions] maps an ambiguous face to the person the clustering
 * suggests for it ([NEW_PERSON] = "new person").
 */
internal data class PeopleWorld(
    val consent: FaceGroupingConsent,
    val people: Map<Long, PersonRec>,
    val faces: Map<Long, Face>,
    val suggestions: Map<Long, Long>,
) {
    companion object {
        const val NEW_PERSON = 0L
        /**
         * A group appears once someone is in this many photos (empty-edge-states `people_none`).
         */
        const val MIN_GROUP_PHOTOS = 3
    }
}

/**
 * In-memory [PeopleRepository] with the contract's semantics: consent gating, user decisions that
 * win over clustering, and exact undo of every correction (each token restores the records it
 * touched, nothing else). Seeded like mock 07 (Asha, Rohan, Meera, an unnamed group, "Review 4
 * matches").
 *
 * TODO-move: `:core:data` owns the real implementation (Room face/person tables, constraints,
 * clustering in `:core:ml`). Delete this binding when it lands, or Metro reports a duplicate
 * binding for [PeopleRepository].
 */
@Inject
@SingleIn(AppScope::class)
class InMemoryPeopleRepository : PeopleRepository, SyntheticMediaSource {
    private val lock = Any()
    private val state = MutableStateFlow(PeopleFixture.seed(FaceGroupingConsent.NotAsked))
    private val undoLog = HashMap<Long, UndoEntry>()
    private val tokens = AtomicLong(1)
    private val ids = AtomicLong(PeopleFixture.FIRST_FREE_ID)
    private val nearbyEnabled = MutableStateFlow(false)

    /** Fixture seam: nearby photos per person (keyed by [PersonId.value]). */
    internal val nearbyByPerson = MutableStateFlow<Map<Long, List<PersonPhoto>>>(emptyMap())

    private val nearbyExclusions = MutableStateFlow<Map<Long, Set<Long>>>(emptyMap())

    private class UndoEntry(
        val people: Map<Long, PersonRec?>,
        val faces: Map<Long, Face?>,
        val suggestions: Map<Long, Long?>,
    )

    /** Test seam: replace the whole state (and forget undo history). */
    internal fun reset(world: PeopleWorld) {
        synchronized(lock) {
            undoLog.clear()
            state.value = world
        }
    }

    internal val snapshot: PeopleWorld
        get() = state.value

    override fun syntheticUri(mediaId: MediaId): String = SyntheticPeople.uri(mediaId.value)

    override val consent: Flow<FaceGroupingConsent> =
        state.map { it.consent }.distinctUntilChanged()

    override suspend fun setConsent(consent: FaceGroupingConsent, purge: Boolean): Outcome<Unit> =
        withContext(Dispatchers.Default) {
            synchronized(lock) {
                val w = state.value
                state.value =
                    when {
                        consent == FaceGroupingConsent.Granted && w.faces.isEmpty() ->
                            // Re-analysis after a purge: the fixture "finds" everyone again.
                            PeopleFixture.seed(FaceGroupingConsent.Granted)
                        consent != FaceGroupingConsent.Granted && purge -> {
                            undoLog.clear()
                            PeopleWorld(consent, emptyMap(), emptyMap(), emptyMap())
                        }
                        else -> w.copy(consent = consent)
                    }
            }
            Outcome.Success(Unit)
        }

    override fun observePeople(includeHidden: Boolean): Flow<List<Person>> =
        state
            .map { w ->
                if (w.granted) w.persons().filter { includeHidden || !it.hidden } else emptyList()
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observePerson(id: PersonId): Flow<Person?> =
        state
            .map { w -> if (w.granted) w.persons().firstOrNull { it.id == id } else null }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observeMe(): Flow<Person?> =
        state
            .map { w -> if (w.granted) w.persons().firstOrNull { it.isMe } else null }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /**
     * The fixture has no identity vectors: a face that is not "not a face" is also groupable, so
     * learned == detected. Stage tests drive the mapper directly; screenshots only need a complete
     * stage.
     */
    override fun observeFaceLearning(): Flow<FaceLearning> =
        state
            .map { w ->
                if (!w.granted) FaceLearning(0, 0)
                else {
                    val detected = w.faces.values.count { it.assignment != FaceAssignment.NotAFace }
                    FaceLearning(detected, detected)
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observeFacesIn(mediaId: MediaId): Flow<List<Face>> =
        state
            .map { w ->
                if (!w.granted) emptyList()
                else
                    w.faces.values
                        .filter {
                            it.mediaId == mediaId && it.assignment != FaceAssignment.NotAFace
                        }
                        .sortedWith(compareBy({ it.box.left }, { it.box.top }))
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observeClusters(person: PersonId): Flow<List<FaceCluster>> =
        state
            .map { w ->
                if (!w.granted) return@map emptyList()
                val faces =
                    w.faces.values
                        .filter { it.personId == person && it.assigned }
                        .sortedBy { it.id.value }
                if (faces.isEmpty()) emptyList()
                else
                    listOf(
                        FaceCluster(
                            id = FaceClusterId(person.value),
                            personId = person,
                            faceCount = faces.size,
                            representatives = faces.take(8).map { it.id },
                        )
                    )
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observeReviewQueue(person: PersonId?): Flow<List<FaceReviewCandidate>> =
        state
            .map { w ->
                if (!w.granted) return@map emptyList()
                w.suggestions.entries
                    .asSequence()
                    .filter { (_, suggested) -> person == null || suggested == person.value }
                    .mapNotNull { (faceId, suggested) ->
                        val face = w.faces[faceId] ?: return@mapNotNull null
                        FaceReviewCandidate(
                            face = face,
                            mediaUri = SyntheticPeople.uri(face.mediaId.value),
                            mediaRevision = 1L,
                            suggestedPersonId =
                                if (suggested == PeopleWorld.NEW_PERSON) null
                                else PersonId(suggested),
                        )
                    }
                    .sortedBy { it.face.id.value }
                    .toList()
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override suspend fun mediaPage(
        person: PersonId,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem> =
        withContext(Dispatchers.Default) {
            val w = state.value
            if (!w.granted) return@withContext emptyList()
            val before = after?.id?.value ?: Long.MAX_VALUE
            w.faces.values
                .asSequence()
                .filter { it.personId == person && it.assigned && it.mediaId.value < before }
                .map { it.mediaId.value }
                .distinct()
                .sortedDescending()
                .take(limit.coerceAtLeast(0))
                .map { m ->
                    TimelineItem(
                        id = MediaId(m),
                        uri = SyntheticPeople.uri(m),
                        kind = MediaKind.Image,
                        durationMillis = 0L,
                        revision = 1L,
                        orientationDegrees = 0,
                        sortKey = m,
                        day = 0,
                    )
                }
                .toList()
        }

    override suspend fun nearbyPhotos(person: PersonId): List<PersonPhoto> =
        nearbyByPerson.value[person.value].orEmpty()

    override fun observeNearbyEnabled(): Flow<Boolean> = nearbyEnabled

    override suspend fun setNearbyEnabled(enabled: Boolean): Outcome<Unit> {
        nearbyEnabled.value = enabled
        return Outcome.Success(Unit)
    }

    override fun observeNearbyExclusions(person: PersonId): Flow<Set<Long>> =
        nearbyExclusions.map { it[person.value].orEmpty() }.distinctUntilChanged()

    override suspend fun excludeNearby(
        person: PersonId,
        mediaIds: List<MediaId>,
    ): Outcome<UndoToken> {
        val removed = mediaIds.map { it.value }.toSet()
        nearbyExclusions.update { all ->
            all + (person.value to (all[person.value].orEmpty() + removed))
        }
        nearbyByPerson.update { all ->
            all + (person.value to all[person.value].orEmpty().filterNot { it.item.id.value in removed })
        }
        return Outcome.Success(UndoToken(0))
    }

    override suspend fun rename(person: PersonId, name: String?): Outcome<UndoToken> = mutate { w ->
        val rec = w.people[person.value] ?: return@mutate null
        val clean = name?.trim()?.takeIf { it.isNotEmpty() }
        Change(
            w.copy(people = w.people + (rec.id to rec.copy(name = clean))),
            people = setOf(rec.id),
        )
    }

    override suspend fun setCover(person: PersonId, face: FaceId?): Outcome<Unit> = mutate { w ->
        val rec = w.people[person.value] ?: return@mutate null
        if (face != null && w.faces[face.value]?.personId != person) return@mutate null
        val next = rec.copy(coverFaceId = face?.value, coverPinned = face != null)
        Change(w.copy(people = w.people + (rec.id to next)), people = setOf(rec.id))
    }
        .toUnit()

    override suspend fun setHidden(person: PersonId, hidden: Boolean): Outcome<UndoToken> =
        mutate { w ->
            val rec = w.people[person.value] ?: return@mutate null
            Change(
                w.copy(people = w.people + (rec.id to rec.copy(hidden = hidden))),
                people = setOf(rec.id),
            )
        }

    override suspend fun setMe(person: PersonId?): Outcome<Unit> = mutate { w ->
        if (person != null && person.value !in w.people) return@mutate null
        val next = w.people.mapValues { (id, rec) -> rec.copy(isMe = id == person?.value) }
        Change(w.copy(people = next), people = w.people.keys)
    }
        .toUnit()

    override suspend fun correct(correction: PersonCorrection): Outcome<UndoToken> = mutate { w ->
        apply(w, correction)
    }

    override suspend fun tagNewPerson(
        mediaId: MediaId,
        box: NormBox,
        name: String?,
    ): Outcome<UndoToken> = mutate { w ->
        val personId = ids.getAndIncrement()
        val faceId = ids.getAndIncrement()
        val rec = PersonRec(personId, name?.trim()?.takeIf { it.isNotEmpty() }, faceId)
        val face =
            Face(
                id = FaceId(faceId),
                mediaId = mediaId,
                box = box,
                quality = null,
                personId = PersonId(personId),
                clusterId = null,
                assignment = FaceAssignment.ManualTag,
            )
        Change(
            w.copy(people = w.people + (personId to rec), faces = w.faces + (faceId to face)),
            people = setOf(personId),
            faces = setOf(faceId),
        )
    }

    override suspend fun undo(token: UndoToken): Outcome<Unit> =
        withContext(Dispatchers.Default) {
            synchronized(lock) {
                val entry =
                    undoLog.remove(token.value)
                        ?: return@synchronized Outcome.Failure(LumaError.NotFound)
                val w = state.value
                state.value =
                    w.copy(
                        people = w.people.restore(entry.people),
                        faces = w.faces.restore(entry.faces),
                        suggestions = w.suggestions.restore(entry.suggestions),
                    )
                Outcome.Success(Unit)
            }
        }

    override suspend fun analyzeNow(mediaId: MediaId): Outcome<Unit> =
        if (state.value.granted) Outcome.Success(Unit) else Outcome.Failure(LumaError.AccessRevoked)

    // --- Corrections ---------------------------------------------------------------------------

    private class Change(
        val next: PeopleWorld,
        val people: Set<Long> = emptySet(),
        val faces: Set<Long> = emptySet(),
        val suggestions: Set<Long> = emptySet(),
    )

    private fun apply(w: PeopleWorld, c: PersonCorrection): Change? =
        when (c) {
            is PersonCorrection.Confirm -> assign(w, c.face, c.person, FaceAssignment.Confirmed)
            is PersonCorrection.MoveFace -> assign(w, c.face, c.to, FaceAssignment.Confirmed)
            is PersonCorrection.MoveFaceToNewPerson -> {
                val face = w.faces[c.face.value]
                if (face == null) null
                else {
                    val id = ids.getAndIncrement()
                    val rec =
                        PersonRec(id, c.name?.trim()?.takeIf { it.isNotEmpty() }, face.id.value)
                    val moved =
                        face.copy(personId = PersonId(id), assignment = FaceAssignment.Confirmed)
                    Change(
                        w.copy(
                            people = w.people + (id to rec),
                            faces = w.faces + (face.id.value to moved),
                            suggestions = w.suggestions - face.id.value,
                        ),
                        people = setOf(id),
                        faces = setOf(face.id.value),
                        suggestions = setOf(face.id.value),
                    )
                }
            }
            is PersonCorrection.NotThisPerson -> {
                val face = w.faces[c.face.value]
                if (face == null) null
                else {
                    val next =
                        if (face.personId == c.person)
                            face.copy(
                                personId = null,
                                clusterId = null,
                                assignment = FaceAssignment.None,
                            )
                        else face
                    Change(
                        w.copy(
                            faces = w.faces + (face.id.value to next),
                            suggestions = w.suggestions - face.id.value,
                        ),
                        faces = setOf(face.id.value),
                        suggestions = setOf(face.id.value),
                    )
                }
            }
            is PersonCorrection.DetachFace -> {
                val face = w.faces[c.face.value]
                if (face == null) null
                else {
                    val next =
                        if (face.personId == c.person)
                            face.copy(
                                personId = null,
                                clusterId = null,
                                assignment = FaceAssignment.None,
                            )
                        else face
                    Change(
                        w.copy(
                            faces = w.faces + (face.id.value to next),
                            suggestions = w.suggestions - face.id.value,
                        ),
                        faces = setOf(face.id.value),
                        suggestions = setOf(face.id.value),
                    )
                }
            }
            is PersonCorrection.Stranger -> release(w, c.face, FaceAssignment.Stranger)
            is PersonCorrection.NotAFace -> release(w, c.face, FaceAssignment.NotAFace)
            is PersonCorrection.Tag -> {
                if (c.person.value !in w.people) null
                else {
                    val id = ids.getAndIncrement()
                    val face =
                        Face(
                            id = FaceId(id),
                            mediaId = c.mediaId,
                            box = c.box,
                            quality = null,
                            personId = c.person,
                            clusterId = null,
                            assignment = FaceAssignment.ManualTag,
                        )
                    Change(w.copy(faces = w.faces + (id to face)), faces = setOf(id))
                }
            }
            is PersonCorrection.Merge -> merge(w, c)
            is PersonCorrection.Split -> split(w, c)
        }

    private fun assign(
        w: PeopleWorld,
        faceId: FaceId,
        person: PersonId,
        how: FaceAssignment,
    ): Change? {
        val face = w.faces[faceId.value] ?: return null
        if (person.value !in w.people) return null
        val next = face.copy(personId = person, assignment = how)
        return Change(
            w.copy(
                faces = w.faces + (faceId.value to next),
                suggestions = w.suggestions - faceId.value,
            ),
            faces = setOf(faceId.value),
            suggestions = setOf(faceId.value),
        )
    }

    private fun release(w: PeopleWorld, faceId: FaceId, how: FaceAssignment): Change? {
        val face = w.faces[faceId.value] ?: return null
        val next = face.copy(personId = null, clusterId = null, assignment = how)
        return Change(
            w.copy(
                faces = w.faces + (faceId.value to next),
                suggestions = w.suggestions - faceId.value,
            ),
            faces = setOf(faceId.value),
            suggestions = setOf(faceId.value),
        )
    }

    private fun merge(w: PeopleWorld, c: PersonCorrection.Merge): Change? {
        val into = w.people[c.into.value] ?: return null
        val from = c.from.map { it.value }.filter { it != into.id && it in w.people }.toSet()
        if (from.isEmpty()) return null
        val movedFaces = HashMap<Long, Face>()
        for ((id, face) in w.faces) {
            val owner = face.personId?.value ?: continue
            if (owner in from) movedFaces[id] = face.copy(personId = c.into)
        }
        val movedSuggestions = HashMap<Long, Long>()
        for ((faceId, suggested) in w.suggestions) {
            if (suggested in from) movedSuggestions[faceId] = into.id
        }
        val donors = from.mapNotNull { w.people[it] }
        val merged =
            into.copy(
                name = into.name ?: donors.firstNotNullOfOrNull { it.name },
                isMe = into.isMe || donors.any { it.isMe },
            )
        return Change(
            w.copy(
                people = (w.people - from) + (into.id to merged),
                faces = w.faces + movedFaces,
                suggestions = w.suggestions + movedSuggestions,
            ),
            people = from + into.id,
            faces = movedFaces.keys,
            suggestions = movedSuggestions.keys,
        )
    }

    private fun split(w: PeopleWorld, c: PersonCorrection.Split): Change? {
        if (c.from.value !in w.people) return null
        val faces = c.faces.mapNotNull { w.faces[it.value] }.filter { it.personId == c.from }
        if (faces.isEmpty()) return null
        val id = ids.getAndIncrement()
        val person = PersonId(id)
        val rec =
            PersonRec(id, c.newName?.trim()?.takeIf { it.isNotEmpty() }, faces.first().id.value)
        val moved = faces.associate {
            it.id.value to it.copy(personId = person, assignment = FaceAssignment.Confirmed)
        }
        return Change(
            w.copy(people = w.people + (id to rec), faces = w.faces + moved),
            people = setOf(id),
            faces = moved.keys,
        )
    }

    // --- Plumbing --------------------------------------------------------------------------------

    private suspend fun mutate(block: (PeopleWorld) -> Change?): Outcome<UndoToken> =
        withContext(Dispatchers.Default) {
            synchronized(lock) {
                val w = state.value
                if (!w.granted) return@synchronized Outcome.Failure(LumaError.AccessRevoked)
                val change = block(w) ?: return@synchronized Outcome.Failure(LumaError.NotFound)
                val token = tokens.getAndIncrement()
                undoLog[token] =
                    UndoEntry(
                        people = change.people.associateWith { w.people[it] },
                        faces = change.faces.associateWith { w.faces[it] },
                        suggestions = change.suggestions.associateWith { w.suggestions[it] },
                    )
                state.value = change.next
                Outcome.Success(UndoToken(token))
            }
        }

    private fun Outcome<UndoToken>.toUnit(): Outcome<Unit> =
        when (this) {
            is Outcome.Success -> Outcome.Success(Unit)
            is Outcome.Failure -> this
        }

    private fun <V : Any> Map<Long, V>.restore(before: Map<Long, V?>): Map<Long, V> {
        if (before.isEmpty()) return this
        val out = HashMap(this)
        for ((k, v) in before) if (v == null) out.remove(k) else out[k] = v
        return out
    }
}

private val PeopleWorld.granted: Boolean
    get() = consent == FaceGroupingConsent.Granted

private val Face.assigned: Boolean
    get() =
        personId != null &&
            (assignment == FaceAssignment.Suggested ||
                assignment == FaceAssignment.Confirmed ||
                assignment == FaceAssignment.ManualTag)

/** Derived people, ordered as the contract says: named by name, then unnamed by photo count. */
internal fun PeopleWorld.persons(): List<Person> {
    val media = HashMap<Long, HashSet<Long>>()
    val firstFace = HashMap<Long, Long>()
    for (face in faces.values) {
        if (!face.assigned) continue
        val owner = face.personId!!.value
        media.getOrPut(owner) { HashSet() }.add(face.mediaId.value)
        val current = firstFace[owner]
        if (current == null || face.id.value < current) firstFace[owner] = face.id.value
    }
    val pending = HashMap<Long, Int>()
    for (suggested in suggestions.values) pending[suggested] = (pending[suggested] ?: 0) + 1
    return people.values
        .mapNotNull { rec ->
            val count = media[rec.id]?.size ?: 0
            if (rec.name == null && count < PeopleWorld.MIN_GROUP_PHOTOS) return@mapNotNull null
            val coverId =
                rec.coverFaceId?.takeIf { faces[it]?.personId?.value == rec.id }
                    ?: firstFace[rec.id]
            Person(
                id = PersonId(rec.id),
                name = rec.name,
                coverFaceId = coverId?.let(::FaceId),
                coverMediaId = coverId?.let { faces[it]?.mediaId },
                coverPinned = rec.coverPinned && coverId == rec.coverFaceId,
                photoCount = count,
                isMe = rec.isMe,
                hidden = rec.hidden,
                pendingReviewCount = pending[rec.id] ?: 0,
            )
        }
        .sortedWith(
            compareBy<Person>(
                { it.name == null },
                { it.name?.lowercase() },
                { -it.photoCount },
                { it.id.value },
            )
        )
}

/** The seeded fixture (mock 07 / 08). */
internal object PeopleFixture {
    const val ASHA = 1L
    const val ROHAN = 2L
    const val MEERA = 3L
    const val UNNAMED_BEACH = 4L
    const val UNNAMED_SMALL = 5L
    const val KABIR_HIDDEN = 6L
    const val BELOW_THRESHOLD = 7L

    /** Review scenes: two people each; the right face is the ambiguous one. */
    val REVIEW_MEDIA = longArrayOf(900_001L, 900_002L, 900_003L, 900_004L)

    const val FIRST_FREE_ID = 10_000_000L

    fun faceIdOf(mediaId: Long, slot: Int): Long = mediaId * 4 + slot

    fun seed(consent: FaceGroupingConsent): PeopleWorld {
        val people =
            listOf(
                    PersonRec(ASHA, "Asha", null),
                    PersonRec(ROHAN, "Rohan", null),
                    PersonRec(MEERA, "Meera", null),
                    PersonRec(UNNAMED_BEACH, null, null),
                    PersonRec(UNNAMED_SMALL, null, null),
                    PersonRec(KABIR_HIDDEN, "Kabir", null, hidden = true),
                    PersonRec(BELOW_THRESHOLD, null, null),
                )
                .associateBy { it.id }
        val faces = HashMap<Long, Face>()
        fun add(personId: Long?, mediaId: Long, slot: Int, box: NormBox, how: FaceAssignment) {
            val id = faceIdOf(mediaId, slot)
            faces[id] =
                Face(
                    id = FaceId(id),
                    mediaId = MediaId(mediaId),
                    box = box,
                    quality = null,
                    personId = personId?.let(::PersonId),
                    clusterId = personId?.let(::FaceClusterId),
                    assignment = how,
                )
        }
        // Solo photos per person. Asha also appears in the four review scenes (482 in total).
        val counts =
            mapOf(
                ASHA to 478,
                ROHAN to 216,
                MEERA to 189,
                UNNAMED_BEACH to 27,
                UNNAMED_SMALL to 9,
                KABIR_HIDDEN to 40,
                BELOW_THRESHOLD to 2,
            )
        for ((person, n) in counts) {
            for (i in 1..n) {
                val how = if (i <= 3) FaceAssignment.Confirmed else FaceAssignment.Suggested
                add(person, person * 10_000 + i, 0, SyntheticPeople.LEFT_FACE, how)
            }
        }
        val suggestions = HashMap<Long, Long>()
        val (m1, m2, m3, m4) = REVIEW_MEDIA.toList()
        for (m in REVIEW_MEDIA) add(ASHA, m, 0, SyntheticPeople.LEFT_FACE, FaceAssignment.Confirmed)
        // 1: clustered into the unnamed group, looks like Meera (also a whole-group merge hint).
        add(UNNAMED_BEACH, m1, 1, SyntheticPeople.RIGHT_FACE, FaceAssignment.Suggested)
        suggestions[faceIdOf(m1, 1)] = MEERA
        // 2: unassigned, looks like Meera (mock 08).
        add(null, m2, 1, SyntheticPeople.RIGHT_FACE, FaceAssignment.None)
        suggestions[faceIdOf(m2, 1)] = MEERA
        // 3: unassigned, looks like Rohan.
        add(null, m3, 1, SyntheticPeople.RIGHT_FACE, FaceAssignment.None)
        suggestions[faceIdOf(m3, 1)] = ROHAN
        // 4: nobody known: "new person?".
        add(null, m4, 1, SyntheticPeople.RIGHT_FACE, FaceAssignment.None)
        suggestions[faceIdOf(m4, 1)] = PeopleWorld.NEW_PERSON
        return PeopleWorld(consent, people, faces, suggestions)
    }
}
