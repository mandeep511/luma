package app.luma.feature.wardrobe.data.fake

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.Face
import app.luma.core.model.FaceCluster
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceId
import app.luma.core.model.FaceLearning
import app.luma.core.model.FaceReviewCandidate
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.Person
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.PersonPhoto
import app.luma.core.model.TimelineItem
import app.luma.core.model.UndoToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** The slice of [PeopleRepository] wardrobe uses, over the sample people. Consent is a knob. */
class FakePeopleRepository(
    people: List<Person> = WardrobeSamples.people,
    consent: FaceGroupingConsent = FaceGroupingConsent.Granted,
) : PeopleRepository {
    private val all = MutableStateFlow(people)
    val consentState = MutableStateFlow(consent)

    override val consent: Flow<FaceGroupingConsent> = consentState

    override suspend fun setConsent(consent: FaceGroupingConsent, purge: Boolean): Outcome<Unit> {
        consentState.value = consent
        return Outcome.Success(Unit)
    }

    override fun observePeople(includeHidden: Boolean): Flow<List<Person>> =
        combine(all, consentState) { list, c ->
                if (c != FaceGroupingConsent.Granted) emptyList()
                else list.filter { includeHidden || !it.hidden }
            }
            .distinctUntilChanged()

    override fun observePerson(id: PersonId): Flow<Person?> =
        observePeople(true).map { list -> list.firstOrNull { it.id == id } }.distinctUntilChanged()

    override fun observeMe(): Flow<Person?> =
        observePeople(true).map { list -> list.firstOrNull { it.isMe } }.distinctUntilChanged()

    override fun observeFaceLearning(): Flow<FaceLearning> =
        flowOf(FaceLearning(detected = 0, learned = 0))

    override fun observeFacesIn(mediaId: MediaId): Flow<List<Face>> = flowOf(emptyList())

    override fun observeClusters(person: PersonId): Flow<List<FaceCluster>> = flowOf(emptyList())

    override fun observeReviewQueue(person: PersonId?): Flow<List<FaceReviewCandidate>> =
        flowOf(emptyList())

    override suspend fun mediaPage(
        person: PersonId,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem> {
        if (consentState.value != FaceGroupingConsent.Granted) return emptyList()
        val start = after?.let { a -> WardrobeSamples.goaPhotos.indexOf(a.id) + 1 } ?: 0
        return WardrobeSamples.goaPhotos.drop(start).take(limit).map { id ->
            TimelineItem(
                id = id,
                uri = "content://sample/${id.value}",
                kind = MediaKind.Image,
                durationMillis = 0,
                revision = 1,
                orientationDegrees = 0,
                sortKey = WardrobeSamples.GOA_DAY,
                day = 20689,
            )
        }
    }

    override suspend fun nearbyPhotos(person: PersonId): List<PersonPhoto> = emptyList()

    override fun observeNearbyEnabled(): Flow<Boolean> = flowOf(false)

    override suspend fun setNearbyEnabled(enabled: Boolean): Outcome<Unit> =
        Outcome.Success(Unit)

    override suspend fun excludeNearby(
        person: PersonId,
        mediaIds: List<MediaId>,
    ): Outcome<UndoToken> = Outcome.Success(UndoToken(0))

    override fun observeNearbyExclusions(person: PersonId): Flow<Set<Long>> = flowOf(emptySet())

    private fun granted(): LumaError? =
        if (consentState.value == FaceGroupingConsent.Granted) null else LumaError.AccessRevoked

    override suspend fun rename(person: PersonId, name: String?): Outcome<UndoToken> {
        granted()?.let {
            return Outcome.Failure(it)
        }
        all.update { list -> list.map { if (it.id == person) it.copy(name = name) else it } }
        return Outcome.Success(UndoToken(0))
    }

    override suspend fun setCover(person: PersonId, face: FaceId?): Outcome<Unit> =
        Outcome.Success(Unit)

    override suspend fun setHidden(person: PersonId, hidden: Boolean): Outcome<UndoToken> {
        all.update { list -> list.map { if (it.id == person) it.copy(hidden = hidden) else it } }
        return Outcome.Success(UndoToken(0))
    }

    override suspend fun setMe(person: PersonId?): Outcome<Unit> {
        granted()?.let {
            return Outcome.Failure(it)
        }
        all.update { list -> list.map { it.copy(isMe = it.id == person) } }
        return Outcome.Success(Unit)
    }

    override suspend fun correct(correction: PersonCorrection): Outcome<UndoToken> =
        Outcome.Success(UndoToken(0))

    override suspend fun tagNewPerson(
        mediaId: MediaId,
        box: app.luma.core.model.NormBox,
        name: String?,
    ): Outcome<UndoToken> = Outcome.Failure(LumaError.NotFound)

    override suspend fun undo(token: UndoToken): Outcome<Unit> = Outcome.Success(Unit)

    override suspend fun analyzeNow(mediaId: MediaId): Outcome<Unit> = Outcome.Success(Unit)
}
