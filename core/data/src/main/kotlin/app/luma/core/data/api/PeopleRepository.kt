package app.luma.core.data.api

import app.luma.core.common.Outcome
import app.luma.core.model.Face
import app.luma.core.model.FaceCluster
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceId
import app.luma.core.model.FaceLearning
import app.luma.core.model.FaceReviewCandidate
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.Person
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.PersonPhoto
import app.luma.core.model.TimelineItem
import app.luma.core.model.UndoToken
import kotlinx.coroutines.flow.Flow

/**
 * People: conservative, editable face groups. Implemented in :core:data (Room face/person tables,
 * constraints) with detection, identity embeddings and clustering run by :core:ml behind it.
 *
 * Performance: corrections commit locally and re-emit within one frame budget; re-clustering is
 * asynchronous and never blocks a correction or a gesture. User decisions are stored as constraints
 * and survive every later analysis and model upgrade. Nothing here exposes similarity scores.
 *
 * Consent: with consent not [FaceGroupingConsent.Granted], the observe flows emit empty lists and
 * commands return `Outcome.Failure(LumaError.AccessRevoked)`; no face analysis runs.
 */
interface PeopleRepository {
    val consent: Flow<FaceGroupingConsent>

    /**
     * Grants or withdraws local face grouping. [purge] deletes face vectors, clusters and
     * constraints (user-typed names included) **and** withdraws the ML runtime's durable face
     * evidence, so a later consent re-detects from scratch instead of adopting or replaying the
     * purged generation. It applies whichever consent value accompanies it: withdrawal with delete,
     * or delete-and-reprocess while consent stays granted.
     */
    suspend fun setConsent(consent: FaceGroupingConsent, purge: Boolean = false): Outcome<Unit>

    /** Visible people, named first by name, then unnamed by photo count. Hidden people excluded. */
    fun observePeople(includeHidden: Boolean = false): Flow<List<Person>>

    fun observePerson(id: PersonId): Flow<Person?>

    /** The person marked "This is me", if any. */
    fun observeMe(): Flow<Person?>

    /** Faces in one photo (Details People row, face rings), in reading order. */
    fun observeFacesIn(mediaId: MediaId): Flow<List<Face>>

    /** Clusters for whole-group merge/split review. */
    fun observeClusters(person: PersonId): Flow<List<FaceCluster>>

    /** Ambiguous observations to review one at a time, best first. */
    fun observeReviewQueue(person: PersonId?): Flow<List<FaceReviewCandidate>>

    /** Keyset page of a person's face-confirmed photos, newest first. */
    suspend fun mediaPage(person: PersonId, after: TimelineItem?, limit: Int): List<TimelineItem>

    /**
     * Opt-in nearby photos for one person: photos with no assignment of this person, taken within
     * 30 minutes of a strong face anchor and visually close to it. Empty when consent is off. The
     * result is display provenance only; no face or person rows are written.
     */
    suspend fun nearbyPhotos(person: PersonId): List<PersonPhoto>

    /** The user's "Nearby photos" preference. Off by default. */
    fun observeNearbyEnabled(): Flow<Boolean>

    suspend fun setNearbyEnabled(enabled: Boolean): Outcome<Unit>

    /**
     * "Not this person" for inferred nearby photos. Durable and reversible; these photos have no
     * face to write a cannot-link against, so the dismissal is stored separately.
     */
    suspend fun excludeNearby(person: PersonId, mediaIds: List<MediaId>): Outcome<UndoToken>

    /** Current durable nearby dismissals for [person]; an open person page refreshes on changes. */
    fun observeNearbyExclusions(person: PersonId): Flow<Set<Long>>

    /**
     * Faces detected vs faces that can be grouped (have an identity vector, or are user tags), as
     * real catalog counts. Observes the face table, so a running pass updates it.
     */
    fun observeFaceLearning(): Flow<FaceLearning>

    suspend fun rename(person: PersonId, name: String?): Outcome<UndoToken>

    suspend fun setCover(person: PersonId, face: FaceId?): Outcome<Unit>

    suspend fun setHidden(person: PersonId, hidden: Boolean): Outcome<UndoToken>

    /** At most one person is "me"; setting another clears the previous one. */
    suspend fun setMe(person: PersonId?): Outcome<Unit>

    /** Applies any correction (confirm, move, not-this-person, merge, split, tag...). */
    suspend fun correct(correction: PersonCorrection): Outcome<UndoToken>

    /**
     * Creates a person named [name] and records a manual tag of [box] in [mediaId] as one
     * reversible operation ("Name a face" when there is no one to pick yet).
     */
    suspend fun tagNewPerson(mediaId: MediaId, box: NormBox, name: String?): Outcome<UndoToken>

    /** Restores the exact previous assignment. */
    suspend fun undo(token: UndoToken): Outcome<Unit>

    /** "Understand this photo now": enqueue face analysis for one item at visible priority. */
    suspend fun analyzeNow(mediaId: MediaId): Outcome<Unit>

    /**
     * Visible people present in these photos, for search presence ("People in these results"). Only
     * real catalog assignments are returned; nothing is inferred. Absent ids are omitted.
     */
    suspend fun peopleIn(mediaIds: List<MediaId>): Map<MediaId, List<PersonId>> = emptyMap()
}
