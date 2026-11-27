package app.luma.core.data.people

import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.PeopleRepository
import app.luma.core.data.library.PageSql
import app.luma.core.data.ml.FaceAnalysis
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.toItem
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.bindChunks
import app.luma.core.data.util.guarded
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.PersonRow
import app.luma.core.database.dao.ReviewRow
import app.luma.core.database.dao.TimelineRow
import app.luma.core.database.model.FaceClusterEntity
import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.KvEntity
import app.luma.core.database.model.PersonEntity
import app.luma.core.model.Face
import app.luma.core.model.FaceAssignment
import app.luma.core.model.FaceCluster
import app.luma.core.model.FaceClusterId
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceId
import app.luma.core.model.FaceLearning
import app.luma.core.model.FaceQuality
import app.luma.core.model.FaceReviewCandidate
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.Person
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.PersonPhoto
import app.luma.core.model.TimelineItem
import app.luma.core.model.UndoToken
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * Face-grouping consent, stored in `kv_state` (read by People, Explore and the reference store).
 */
object PeopleConsent {
    const val KEY = "people.consent"

    fun parse(value: String?): FaceGroupingConsent =
        FaceGroupingConsent.entries.firstOrNull { it.name == value } ?: FaceGroupingConsent.NotAsked
}

/**
 * People with user decisions as hard constraints. Every correction is one local transaction that
 * snapshots the rows it touches, so its [UndoToken] restores the exact previous assignment; counts
 * and covers are refreshed for the affected people only. Re-clustering (in the ML runtime) arrives
 * through [ingest] and never moves a face the user decided about.
 *
 * Without consent the flows are empty and commands fail with `AccessRevoked`; nothing is analyzed.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogPeopleRepository(
    private val db: LumaDatabase,
    private val ml: MlGateway,
    private val undo: UndoRegistry,
    private val clock: Clock,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    private val settings: app.luma.core.preferences.SettingsStore,
) : PeopleRepository {
    private val dao = db.peopleDao()
    private val kv = db.searchDao()
    private val ingestMutex = Mutex()
    private val regrouping = kotlinx.coroutines.flow.MutableStateFlow(false)

    override val consent: Flow<FaceGroupingConsent> =
        kotlinx.coroutines.flow
            .combine(
                kv.observeKv(PeopleConsent.KEY),
                settings.observe(app.luma.core.preferences.SettingKeys.AiFaces),
            ) { history, enabled ->
                if (enabled) FaceGroupingConsent.Granted
                else if (PeopleConsent.parse(history) == FaceGroupingConsent.Granted)
                    FaceGroupingConsent.Declined
                else PeopleConsent.parse(history)
            }
            .distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> gated(empty: T, source: () -> Flow<T>): Flow<T> =
        consent
            .flatMapLatest { if (it == FaceGroupingConsent.Granted) source() else flowOf(empty) }
            .distinctUntilChanged()

    /**
     * Cheap gate for durable scheduling: true only when the same policy would let a rebuild do
     * real work. A background worker must not promote a foreground notification for a no-op.
     */
    suspend fun maintenanceDue(): Boolean =
        withContext(io) {
            if (!granted()) return@withContext false
            val currentFaces = dao.regroupFaceCount()
            if (currentFaces == 0L) return@withContext false
            val comparable = dao.regroupComparableCount()
            if (comparable == 0L) return@withContext false
            val generationKey = PeopleRebuildPolicy.GENERATION
            PeopleRebuildPolicy.shouldRun(
                completed = kv.kv(generationKey) == "complete",
                previousCount = kv.kv("$generationKey.faces")?.toLongOrNull() ?: 0L,
                currentCount = currentFaces,
                comparableCount = comparable,
            )
        }

    /**
     * One clean grouping generation from stored vectors. Old automatic identities never seed it.
     * Publication is atomic, and a concurrent correction or media change retries the snapshot. An
     * interrupted computation leaves the old generation for the next maintenance request.
     */
    suspend fun rebuildAutomaticGroups(force: Boolean = false): Boolean =
        withContext(io) {
            ingestMutex.withLock {
                val generationKey = PeopleRebuildPolicy.GENERATION
                val countKey = "$generationKey.faces"
                if (!granted()) return@withLock false
                val passedAt = kv.kv(countKey)?.toLongOrNull() ?: 0L
                val currentFaces = dao.regroupFaceCount()
                val due =
                    force ||
                        PeopleRebuildPolicy.shouldRun(
                            completed = kv.kv(generationKey) == "complete",
                            previousCount = passedAt,
                            currentCount = currentFaces,
                            comparableCount = dao.regroupComparableCount(),
                        )
                if (!due) return@withLock false
                val completed = kv.kv(generationKey) == "complete"
                if (
                    !force &&
                        completed &&
                        PeopleRebuildPolicy.lightRefresh(passedAt, currentFaces)
                ) {
                    regrouping.value = true
                    try {
                        val attached = lightRefreshLocked()
                        android.util.Log.i(
                            "LumaPeople",
                            "light refresh faces=$currentFaces growth=${currentFaces - passedAt} " +
                                "attached=$attached",
                        )
                    } finally {
                        regrouping.value = false
                    }
                    return@withLock true
                }
                regrouping.value = true
                try {
                    repeat(3) {
                        // A read transaction: the three tables must agree, but nothing here
                        // writes, and the catalog has exactly one writer. Taking it for a
                        // snapshot stalled every concurrent delivery and Room's own invalidation
                        // refresh behind the plan.
                        val snapshot = db.withReadTransaction {
                            Triple(
                                dao.regroupFaces(),
                                dao.regroupConstraints(),
                                dao.regroupPersons(),
                            )
                        }
                        val (faces, constraints, people) = snapshot
                        if (faces.none { it.embedding != null && it.embeddingProducer != null })
                            return@withLock false
                        val planStarted = android.os.SystemClock.elapsedRealtime()
                        val plan =
                            withContext(Dispatchers.Default) {
                                val context = currentCoroutineContext()
                                PeopleRegrouper.plan(
                                    faces,
                                    constraints,
                                    people,
                                    checkpoint = { context.ensureActive() },
                                )
                            }
                        android.util.Log.i(
                            "LumaPeople",
                            "regroup plan faces=${faces.size} personas=${people.size} ms=" +
                                (android.os.SystemClock.elapsedRealtime() - planStarted) +
                                " ${plan.batchSummary}",
                        )
                        val committed = db.withWriteTransaction {
                            if (!granted()) return@withWriteTransaction false
                            val current = dao.regroupFaces()
                            if (
                                !PeopleRegrouper.sameSnapshot(faces, current) ||
                                    constraints != dao.regroupConstraints() ||
                                    people != dao.regroupPersons()
                            ) {
                                return@withWriteTransaction false
                            }
                            val now = clock.now()
                            // Retain user identities and dormant observations. Replace cluster
                            // evidence
                            // for visible observations, then refresh every summary in this
                            // generation.
                            val owners =
                                HashMap(
                                    PeopleIdentityContinuity.owners(
                                        faces,
                                        plan.rows,
                                        plan.anchoredPeople,
                                        people,
                                        constraints,
                                    )
                                )
                            val plannedClusters = plan.rows.groupBy { it.clusterId }
                            val automaticPhotos = plannedClusters.mapValues { (key, members) ->
                                if (key == null) 0
                                else
                                    members
                                        .filter {
                                            !it.ambiguous &&
                                                it.embedding != null &&
                                                it.sizePx >= MIN_AUTOMATIC_FACE_PX
                                        }
                                        .map { it.mediaId }
                                        .distinct()
                                        .size
                            }
                            for ((key, _) in plannedClusters) {
                                if (key == null || key in owners) continue
                                if ((automaticPhotos[key] ?: 0) >= MIN_CLUSTER_FACES) {
                                    owners[key] = dao.insertPerson(newPerson(null, now))
                                }
                            }
                            val updated =
                                plan.rows.map { row ->
                                    if (row.assignment >= FaceAssignment.Confirmed.ordinal) {
                                        // An explicit decision is not an automatic cluster member.
                                        // Keep the person; drop only the machine grouping.
                                        row.copy(clusterId = null)
                                    } else {
                                        val key = row.clusterId
                                        // A one-photo automatic cluster is not an identity. Leave
                                        // the
                                        // observation honestly ungrouped instead of publishing a
                                        // Suggested group with no surface. Two-photo unowned
                                        // clusters
                                        // remain Suggested and become reviewable.
                                        val unownedSingleton =
                                            key != null &&
                                                owners[key] == null &&
                                                (automaticPhotos[key] ?: 0) < 2
                                        row.copy(
                                            personId =
                                                if (row.ambiguous) null else key?.let(owners::get),
                                            clusterId = if (unownedSingleton) null else key,
                                            assignment =
                                                if (key != null && !unownedSingleton)
                                                    FaceAssignment.Suggested.ordinal
                                                else FaceAssignment.None.ordinal,
                                        )
                                    }
                                }
                            val previousById = faces.associateBy { it.id }
                            val changedRows = updated.filter { row ->
                                val old = previousById[row.id]
                                old == null ||
                                    old.personId != row.personId ||
                                    old.clusterId != row.clusterId ||
                                    old.assignment != row.assignment ||
                                    old.ambiguous != row.ambiguous
                            }
                            val visibleNow = dao.regroupFaceCount()
                            val fullPublish =
                                kv.kv(generationKey) != "complete" || visibleNow < passedAt
                            dao.detachInvisibleAutomaticFaces()
                            if (!fullPublish && changedRows.isEmpty()) {
                                dao.pruneUnreferencedClusters()
                                dao.pruneEmptyUnnamedPersons()
                                return@withWriteTransaction true
                            }
                            val touchedClusters =
                                changedRows
                                    .flatMap { row ->
                                        listOfNotNull(
                                            previousById[row.id]?.clusterId,
                                            row.clusterId,
                                        )
                                    }
                                    .toSet()
                            val touchedPeople =
                                changedRows
                                    .flatMap { row ->
                                        listOfNotNull(previousById[row.id]?.personId, row.personId)
                                    }
                                    .toSet()
                            if (changedRows.isNotEmpty()) dao.upsertFaces(changedRows)
                            for ((key, members) in
                                updated
                                    .filter { it.clusterId != null }
                                    .groupBy { it.clusterId!! }) {
                                if (!fullPublish && key !in touchedClusters) continue
                                dao.upsertClusters(
                                    listOf(
                                        FaceClusterEntity(
                                            key,
                                            owners[key],
                                            members.count { !it.ambiguous },
                                            members
                                                .filter { !it.ambiguous }
                                                .sortedByDescending { it.quality ?: 0f }
                                                .take(8)
                                                .joinToString(",") { it.id.toString() },
                                            now,
                                        )
                                    )
                                )
                            }
                            dao.pruneUnreferencedClusters()
                            val refreshPeople =
                                if (fullPublish) dao.regroupPersons().map { it.id }
                                else touchedPeople.toList()
                            for (chunk in refreshPeople.chunked(256)) dao.refreshPersons(chunk, now)
                            dao.pruneEmptyUnnamedPersons()
                            true
                        }
                        if (committed) {
                            // A rebuild can leave a small appearance mode as its own person even
                            // though the large identity it belongs to is already in the catalog.
                            // Reconcile after publication so the new generation is visible without
                            // waiting for the next ingestion batch.
                            val merged = reconcileDuplicatePeople(clock.now(), force = true)
                            if (merged > 0)
                                android.util.Log.i(
                                    "LumaPeople",
                                    "duplicate reconciliation merged=$merged",
                                )
                            // The cluster plan is bounded, so finish the generation with the
                            // person-level exact pass. Without it a capped plan leaves strong
                            // evidence (a .95 match supported by many photos) in Review until
                            // someone fires the debug action. A pass freezes its hosts, so an
                            // attachment that adds a supporting photo can unlock another face;
                            // repeat until no face moves (bounded).
                val attachedStrong = run {
                    var attached = 0
                    for (round in 1..3) {
                        val added = attachStrongLocked()
                        attached += added
                        if (added == 0) break
                    }
                    attached
                }
                if (attachedStrong > 0)
                    android.util.Log.i(
                        "LumaPeople",
                        "regroup person-level strong attached=$attachedStrong",
                    )
                // A single foreign face can sit in a huge identity with no two-photo component to
                // extract. Calibrated on 599: the foreign singleton links to the host at .43 while
                // every legitimate low-cosine profile is .456 or higher.
                val detached = detachIsolatedReviewLocked()
                if (detached > 0)
                    android.util.Log.i(
                        "LumaPeople",
                        "isolated review detached=$detached",
                    )
                // A person cannot be two faces in one frame: a real group photo at .146-.30 is a
                // different identity, while a generated grid repeats one character at >= .31.
                val photoDetached = detachPhotoExclusiveLocked()
                if (photoDetached > 0)
                    android.util.Log.i(
                        "LumaPeople",
                        "photo-exclusive detached=$photoDetached",
                    )
                // The person pass is the last writer, and it attaches faces in bulk. A pair that
                // was invisible to the post-publication comparison (counts not yet refreshed, or
                // grown by this pass) would otherwise stay duplicated until the next generation.
                // Measured case: 2384 (18 photos) and 2507 (12) are the same man, centroid .775,
                // best link .735, yet both survived a full run.
                run {
                    val late = reconcileDuplicatePeople(clock.now(), force = true)
                    if (late > 0)
                        android.util.Log.i(
                            "LumaPeople",
                            "duplicate reconciliation after person pass merged=$late",
                        )
                }
                            // The marker is written last. A kill between publication and the
                            // person-level pass now leaves the generation incomplete, so the next
                            // maintenance run replans instead of adopting a half-finished
                            // generation as done (the 18:38 device kill).
                            db.withWriteTransaction {
                                kv.putKv(KvEntity(generationKey, "complete"))
                                kv.putKv(
                                    KvEntity(countKey, dao.regroupFaceCount().toString())
                                )
                                kv.putKv(
                                    KvEntity(
                                        "$generationKey.maxFace",
                                        dao.maxFaceId().toString(),
                                    )
                                )
                            }
                            return@withLock true
                        }
                    }
                    false
                } finally {
                    regrouping.value = false
                }
            }
        }

    override suspend fun setConsent(consent: FaceGroupingConsent, purge: Boolean): Outcome<Unit> =
        withContext(io) {
            guarded {
                settings.set(
                    app.luma.core.preferences.SettingKeys.AiFaces,
                    consent == FaceGroupingConsent.Granted,
                )
                var purged = false
                db.withWriteTransaction {
                    kv.putKv(KvEntity(PeopleConsent.KEY, consent.name))
                    // The purge is honest only if it also withdraws the runtime's evidence:
                    // keeping `Done` ledger rows here is what made a re-consent adopt the purged
                    // generation instead of re-detecting. `purge` alone decides (not the consent
                    // value), so a future delete-and-reprocess affordance works the same way.
                    if (purge) {
                        dao.purgeConstraints()
                        dao.purgeClusters()
                        dao.purgeFaces()
                        dao.purgePersons()
                        dao.resetRegroupGeneration()
                        kv.deletePeopleNearbyState()
                        purged = true
                    }
                }
                // Outside the catalog transaction: the runtime forget is a binder call, and the
                // catalog purge is already durable — a missed runtime (dead `:ml`) heals at the
                // next consent change or collection start through the same reconcile.
                if (purged || consent == FaceGroupingConsent.Granted) reconcilePurgedFaceEvidence()
            }
        }

    /**
     * Reconciles the runtime's face evidence against this catalog's: with every face table empty (a
     * purge's signature) and the ledger still claiming face results, the runtime forgets them so a
     * window re-detects. Runs at the consent change, at the face collection start and at app start
     * — never per poll, because a healthy first drain also passes through a moment where committed
     * rows exist and delivery has not landed them yet.
     *
     * @return true when stale face results were forgotten.
     */
    suspend fun reconcilePurgedFaceEvidence(): Boolean =
        withContext(io) {
            val empty = faceEvidenceEmpty()
            try {
                ml.reconcileFaceEvidence(empty).also { acted ->
                    if (acted)
                        android.util.Log.i(
                            "LumaPeople",
                            "face purge reconciled: runtime evidence forgotten",
                        )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                // The catalog purge is already durable; the next consent change or collection start
                // retries this. A purge that silently kept its promise half-done is the bug being
                // fixed here, so the miss is named, not swallowed.
                android.util.Log.w("LumaPeople", "face purge reconcile missed; will retry", t)
                false
            }
        }

    /** True when the catalog holds no face evidence at all — the whole-purge signature. */
    private suspend fun faceEvidenceEmpty(): Boolean =
        dao.faceCount() == 0L &&
            dao.personCount() == 0L &&
            dao.clusterCount() == 0L &&
            dao.constraintCount() == 0L

    override fun observePeople(includeHidden: Boolean): Flow<List<Person>> =
        gated(emptyList<Person>()) {
                dao.observePeople(includeHidden)
                    .map { rows -> rows.map { it.toModel() } }
                    .onStart { rebuildAutomaticGroups() }
            }
            .flowOn(io)

    override fun observePerson(id: PersonId): Flow<Person?> =
        gated<Person?>(null) { dao.observePerson(id.value).map { it?.toModel() } }.flowOn(io)

    override fun observeMe(): Flow<Person?> =
        gated<Person?>(null) { dao.observeMe().map { it?.toModel() } }.flowOn(io)

    override fun observeFaceLearning(): Flow<FaceLearning> =
        gated(FaceLearning(0, 0)) {
                kotlinx.coroutines.flow.combine(dao.observeFaceLearning(), regrouping) {
                    counts,
                    rebuilding ->
                    FaceLearning(counts.detected, counts.learned, rebuilding)
                }
            }
            .flowOn(io)

    override fun observeFacesIn(mediaId: MediaId): Flow<List<Face>> =
        gated(emptyList<Face>()) {
                dao.observeFacesIn(mediaId.value).map { rows -> rows.map { it.toModel() } }
            }
            .flowOn(io)

    override suspend fun peopleIn(mediaIds: List<MediaId>): Map<MediaId, List<PersonId>> =
        withContext(io) {
            if (!granted() || mediaIds.isEmpty()) return@withContext emptyMap()
            dao.peopleByMedia(mediaIds.map { it.value })
                .groupBy { MediaId(it.mediaId) }
                .mapValues { (_, rows) -> rows.map { PersonId(it.personId) }.distinct() }
        }

    override fun observeClusters(person: PersonId): Flow<List<FaceCluster>> =
        gated(emptyList<FaceCluster>()) {
                dao.observeClusters(person.value).map { rows ->
                    rows.map { c ->
                        FaceCluster(
                            id = FaceClusterId(c.id),
                            personId = c.personId?.let(::PersonId),
                            faceCount = c.faceCount,
                            representatives =
                                c.representatives
                                    .split(',')
                                    .mapNotNull { it.trim().toLongOrNull()?.let(::FaceId) }
                                    .take(8),
                        )
                    }
                }
            }
            .flowOn(io)

    override fun observeReviewQueue(person: PersonId?): Flow<List<FaceReviewCandidate>> =
        gated(emptyList<FaceReviewCandidate>()) {
                dao.observeReview(person?.value, REVIEW_LIMIT).map { rows ->
                    rows.map { it.toModel() }
                }
            }
            .flowOn(io)

    override suspend fun mediaPage(
        person: PersonId,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem> =
        withContext(io) {
            if (!granted()) return@withContext emptyList()
            dao.page(PageSql.person(person.value, after, limit)).map(TimelineRow::toItem)
        }

    override fun observeNearbyEnabled(): Flow<Boolean> =
        settings
            .observe(app.luma.core.preferences.SettingKeys.PeopleNearby)
            // Do not flash the default before the durable snapshot has been read.
            .onStart { settings.awaitLoaded() }

    override suspend fun setNearbyEnabled(enabled: Boolean): Outcome<Unit> =
        withContext(io) {
            guarded {
                settings.set(app.luma.core.preferences.SettingKeys.PeopleNearby, enabled)
            }
        }

    override fun observeNearbyExclusions(person: PersonId): Flow<Set<Long>> =
        kv
            .observeKv(nearbyExclusionKey(person))
            .map { PeopleNearby.parseExclusions(it) }
            .distinctUntilChanged()

    /**
     * One bounded, read-only pass over stored vectors. Anchors are strong face photos of [person];
     * candidates are current visible images with a whole-image vector in the anchor span. The
     * expensive part is a few million multiply-adds over int8-decoded 256-D vectors, on Default.
     * No decode, model load, write or face mutation happens here.
     */
    override suspend fun nearbyPhotos(person: PersonId): List<PersonPhoto> =
        withContext(io) {
            if (!granted()) return@withContext emptyList()
            val model = kv.activeSpace(IMAGE_SPACE)?.model ?: return@withContext emptyList()
            val space = kv.spaceRow(IMAGE_SPACE, model) ?: return@withContext emptyList()
            if (space.dims != PeopleNearby.DIMS) return@withContext emptyList()
            val scales = PeopleNearby.decodeScales(space.scales) ?: return@withContext emptyList()
            val anchors =
                dao
                    .nearbyAnchors(
                        person.value,
                        PeopleNearby.MIN_ANCHOR_FACE_PX,
                        PeopleNearby.MIN_ANCHOR_QUALITY,
                        PeopleNearby.UNDATED,
                    )
                    .let { rows ->
                        val vectors = nearbyVectors(rows.map { it.id }, model, scales)
                        rows.mapNotNull { row ->
                            vectors[row.id]?.let { PeopleNearby.Anchor(row.id, row.sortKey, it) }
                        }
                    }
                    .sortedBy { it.time }
            if (anchors.size < 2) return@withContext emptyList()
            val window = PeopleNearby.WINDOW_MINUTES * 60_000L
            val minTime =
                if (anchors.first().time < Long.MIN_VALUE + window) Long.MIN_VALUE
                else anchors.first().time - window
            val maxTime =
                if (anchors.last().time > Long.MAX_VALUE - window) Long.MAX_VALUE
                else anchors.last().time + window
            val candidates =
                dao.nearbyCandidates(model, minTime, maxTime, PeopleNearby.UNDATED, person.value)
            val inWindows = PeopleNearby.inWindows(anchors, candidates)
            if (inWindows.isEmpty()) return@withContext emptyList()
            val excluded = PeopleNearby.parseExclusions(kv.kv(nearbyExclusionKey(person)))
            val scored =
                withContext(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    val out = ArrayList<PeopleNearby.Scored>(min(inWindows.size, 256))
                    for (chunk in inWindows.chunked(NEARBY_VECTOR_PAGE)) {
                        context.ensureActive()
                        val vectors = nearbyVectors(chunk.map { it.id }, model, scales)
                        out += PeopleNearby.score(anchors, chunk, vectors, excluded)
                    }
                    out.sortWith(
                        compareByDescending<PeopleNearby.Scored> { it.time }
                            .thenByDescending { it.mediaId }
                    )
                    if (out.size > PeopleNearby.MAX_INCLUDED)
                        out.subList(PeopleNearby.MAX_INCLUDED, out.size).clear()
                    out
                }
            if (scored.isEmpty()) return@withContext emptyList()
            val documents =
                scored
                    .asSequence()
                    .map { it.mediaId }
                    .toList()
                    .bindChunks()
                    .flatMapTo(HashSet()) { kv.documentIds(it) }
            val wanted =
                scored.asSequence().map { it.mediaId }.filter { it !in documents }.toList()
            if (wanted.isEmpty()) return@withContext emptyList()
            val byId =
                wanted
                    .bindChunks()
                    .flatMap { db.mediaDao().visibleRows(it) }
                    .associateBy { it.id }
            wanted.mapNotNull { id ->
                byId[id]?.let { PersonPhoto(it.toItem(), nearby = true) }
            }
        }

    override suspend fun excludeNearby(
        person: PersonId,
        mediaIds: List<MediaId>,
    ): Outcome<UndoToken> =
        withContext(io) {
            if (!granted()) return@withContext Outcome.Failure(LumaError.AccessRevoked)
            val added = mediaIds.map { it.value }.filter { it > 0L }.distinct()
            val key = nearbyExclusionKey(person)
            if (added.isEmpty())
                return@withContext Outcome.Success(undo.register(OWNER) {})
            var previous = emptySet<Long>()
            db.withWriteTransaction {
                // Read inside the write: a concurrent dismissal must not be overwritten.
                previous = PeopleNearby.parseExclusions(kv.kv(key))
                kv.putKv(
                    KvEntity(key, PeopleNearby.encodeExclusions(previous + added))
                )
            }
            Outcome.Success(
                undo.register(OWNER) {
                    // Remove only what this action added; a later dismissal is not ours to undo.
                    db.withWriteTransaction {
                        val current = PeopleNearby.parseExclusions(kv.kv(key))
                        val restored = (current - added.toSet()) + (previous intersect added.toSet())
                        if (restored.isEmpty()) kv.deleteKv(key)
                        else kv.putKv(KvEntity(key, PeopleNearby.encodeExclusions(restored)))
                    }
                }
            )
        }

    private suspend fun nearbyVectors(
        ids: Collection<Long>,
        model: String,
        scales: FloatArray,
    ): Map<Long, FloatArray> {
        val distinct = ids.filter { it > 0L }.distinct()
        if (distinct.isEmpty()) return emptyMap()
        val out = HashMap<Long, FloatArray>(distinct.size * 2)
        for (chunk in distinct.bindChunks()) {
            for (row in dao.nearbyQuants(model, chunk)) {
                PeopleNearby.decode(row.quant, scales)?.let { out[row.mediaId] = it }
            }
        }
        return out
    }

    private fun nearbyExclusionKey(person: PersonId) = "people.nearby.exclude.${person.value}"

    override suspend fun rename(person: PersonId, name: String?): Outcome<UndoToken> =
        mutate { tx ->
            val p = tx.person(person.value) ?: throw NotFound()
            tx.savePerson(
                p.copy(
                    name = name?.trim()?.takeIf { it.isNotEmpty() },
                    updatedAtMillis = clock.now(),
                )
            )
        }

    override suspend fun setCover(person: PersonId, face: FaceId?): Outcome<Unit> =
        withContext(io) {
            if (!granted()) return@withContext Outcome.Failure(LumaError.AccessRevoked)
            val p =
                dao.person(person.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                db.withWriteTransaction {
                    dao.updatePerson(p.copy(coverFaceId = face?.value, coverPinned = face != null))
                    dao.refreshPersons(listOf(p.id), clock.now())
                }
            }
        }

    override suspend fun setHidden(person: PersonId, hidden: Boolean): Outcome<UndoToken> =
        mutate { tx ->
            val p = tx.person(person.value) ?: throw NotFound()
            tx.savePerson(p.copy(hidden = hidden, updatedAtMillis = clock.now()))
        }

    override suspend fun setMe(person: PersonId?): Outcome<Unit> =
        withContext(io) {
            if (!granted()) return@withContext Outcome.Failure(LumaError.AccessRevoked)
            guarded {
                db.withWriteTransaction {
                    dao.clearMe()
                    if (person != null) {
                        val p = dao.person(person.value) ?: throw NotFound()
                        dao.updatePerson(p.copy(isMe = true))
                    }
                }
            }
        }

    override suspend fun correct(correction: PersonCorrection): Outcome<UndoToken> = mutate { tx ->
        when (correction) {
            is PersonCorrection.Confirm ->
                tx.assign(correction.face.value, correction.person.value, confirm = true)
            is PersonCorrection.MoveFace ->
                tx.assign(correction.face.value, correction.to.value, confirm = true)
            is PersonCorrection.MoveFaceToNewPerson -> {
                val p = tx.createPerson(correction.name)
                tx.assign(correction.face.value, p, confirm = true)
            }
            is PersonCorrection.NotThisPerson -> {
                val f = tx.face(correction.face.value) ?: throw NotFound()
                tx.constraint(f.id, correction.person.value, FaceConstraintEntity.CANNOT_LINK)
                if (
                    f.personId == correction.person.value ||
                        (f.ambiguous &&
                            f.clusterId?.let { clusterById(it)?.personId } ==
                                correction.person.value)
                ) {
                    tx.saveFace(
                        f.copy(
                            personId = null,
                            clusterId = null,
                            assignment = FaceAssignment.None.ordinal,
                            ambiguous = false,
                        )
                    )
                }
            }
            is PersonCorrection.DetachFace -> {
                val f = tx.face(correction.face.value) ?: throw NotFound()
                tx.constraint(f.id, correction.person.value, FaceConstraintEntity.CANNOT_LINK)
                tx.saveFace(
                    f.copy(
                        personId = null,
                        clusterId = null,
                        assignment = FaceAssignment.None.ordinal,
                        ambiguous = true,
                    )
                )
            }
            is PersonCorrection.Stranger -> {
                val f = tx.face(correction.face.value) ?: throw NotFound()
                tx.saveFace(
                    f.copy(
                        personId = null,
                        clusterId = null,
                        assignment = FaceAssignment.Stranger.ordinal,
                        ambiguous = false,
                    )
                )
            }
            is PersonCorrection.NotAFace -> {
                val f = tx.face(correction.face.value) ?: throw NotFound()
                tx.saveFace(
                    f.copy(
                        personId = null,
                        clusterId = null,
                        assignment = FaceAssignment.NotAFace.ordinal,
                        ambiguous = false,
                    )
                )
            }
            is PersonCorrection.Tag -> {
                if (tx.person(correction.person.value) == null) throw NotFound()
                val media = db.mediaDao().byId(correction.mediaId.value) ?: throw NotFound()
                tx.insertFace(
                    manualTag(
                        media.id,
                        correction.box,
                        correction.person.value,
                        media.sortTakenMillis,
                    )
                )
            }
            is PersonCorrection.Merge ->
                tx.merge(correction.from.map { it.value }, correction.into.value)
            is PersonCorrection.Split -> {
                val p = tx.createPerson(correction.newName)
                val moved = correction.faces.mapTo(HashSet()) { it.value }
                for (face in correction.faces) {
                    tx.assign(face.value, p, confirm = true)
                    tx.constraint(
                        face.value,
                        correction.from.value,
                        FaceConstraintEntity.CANNOT_LINK,
                    )
                }
                // A split is symmetric: faces that stayed must also be protected against joining
                // the new person. Without this, a later generation can reabsorb the old group into
                // the new one (observed on the 1852/2022 split at v15).
                for (face in dao.facesOf(listOf(correction.from.value))) {
                    if (face.personId == correction.from.value && face.id !in moved) {
                        tx.constraint(face.id, p, FaceConstraintEntity.CANNOT_LINK)
                    }
                }
            }
        }
    }

    override suspend fun undo(token: UndoToken): Outcome<Unit> =
        withContext(io) { undo.undo(OWNER, token) }

    override suspend fun tagNewPerson(
        mediaId: MediaId,
        box: NormBox,
        name: String?,
    ): Outcome<UndoToken> = mutate { tx ->
        val media = db.mediaDao().byId(mediaId.value) ?: throw NotFound()
        val person = tx.createPerson(name)
        tx.insertFace(manualTag(media.id, box, person, media.sortTakenMillis))
    }

    override suspend fun analyzeNow(mediaId: MediaId): Outcome<Unit> =
        withContext(io) {
            if (!granted()) return@withContext Outcome.Failure(LumaError.AccessRevoked)
            val revision =
                db.mediaDao().byId(mediaId.value)?.revision
                    ?: return@withContext Outcome.Failure(LumaError.AccessRevoked)
            val faces =
                ml.detectFaces(mediaId)
                    ?: return@withContext Outcome.Failure(LumaError.Io("face analysis unavailable"))
            guarded {
                ingest(
                    listOf(
                        FaceAnalysis(
                            mediaId,
                            faces,
                            faces.map { null },
                            faces.map { false },
                            revision,
                        )
                    )
                )
            }
        }

    /**
     * Commits face analysis from the ML runtime. User-decided faces (Confirmed, ManualTag,
     * Stranger, NotAFace) are matched by overlap and keep their decision; other faces of the photo
     * are replaced. Cluster proposals assign Suggested faces to the cluster's person unless a
     * cannot-link constraint forbids it; clusters become (unnamed) people only once they hold
     * [MIN_CLUSTER_FACES] faces, so one-off strangers never fill the People grid.
     */
    suspend fun ingest(batch: List<FaceAnalysis>) {
        if (batch.isEmpty() || !granted()) return
        // Two deliveries can overlap (runtime pages, manual re-analysis). Serialize so a merge
        // planned against one snapshot can never target a person another delivery just removed.
        ingestMutex.withLock {
            for (producerBatch in batch.groupBy { it.producer }.values) ingestLocked(producerBatch)
        }
    }

    private suspend fun ingestLocked(incoming: List<FaceAnalysis>) {
        val batch = incoming.filter { analysis ->
            val media = db.mediaDao().byId(analysis.mediaId.value)
            media != null &&
                media.accessible == 1 &&
                media.hidden == 0 &&
                (analysis.revision == null || analysis.revision == media.revision) &&
                !isIdenticalReplay(analysis, dao.facesIn(media.id))
        }
        if (batch.isEmpty()) return
        val producer = batch.first().producer
        val seeds = dao.clusterSeeds(8, producer)
        val reserved = seeds.mapNotNullTo(HashSet()) { it.clusterId }
        val sameMedia =
            dao.facesInMedia(batch.map { it.mediaId.value }).filter {
                it.assignment >= 0 && it.embeddingProducer == producer
            }
        val existing = (sameMedia + seeds).distinctBy { it.id }
        val constraints =
            if (existing.isEmpty()) emptyList()
            else existing.map { it.id }.chunked(512).flatMap { dao.constraintsFor(it) }
        val keyless = batch.indices.filter { i -> batch[i].clusterKeys.all { it == null } }
        val clustered = batch.toMutableList()
        if (keyless.isNotEmpty()) {
            // Only photos the runtime did not cluster itself. A supplied key is an explicit
            // producer decision and is preserved; null keys are clustered as one batch against a
            // shared seed set so a person can form across the photos in this delivery.
            val resolved =
                FaceClusterKeys.forBatch(
                    batch = keyless.map { batch[it] },
                    existingFaces = existing,
                    constraints = constraints,
                    reservedKeys = reserved,
                )
            keyless.forEachIndexed { position, index -> clustered[index] = resolved[position] }
        }
        val touched = HashSet<Long>()
        val touchedClusters = HashSet<Long>()
        val now = clock.now()
        db.withWriteTransaction {
            if (!granted()) return@withWriteTransaction
            for (analysis in clustered) {
                val media = db.mediaDao().byId(analysis.mediaId.value) ?: continue
                if (
                    media.accessible != 1 ||
                        media.hidden != 0 ||
                        (analysis.revision != null && analysis.revision != media.revision)
                )
                    continue
                val existing = dao.facesIn(media.id)
                // A changed delivery may replace the same number of rows. Count growth alone
                // cannot invalidate the completed generation in that case.
                if (existing.isNotEmpty()) {
                    kv.putKv(KvEntity(PeopleRebuildPolicy.GENERATION, "dirty"))
                }
                existing.mapNotNullTo(touchedClusters) { it.clusterId }
                analysis.clusterKeys.filterNotNullTo(touchedClusters)
                val constraints =
                    if (existing.isEmpty()) emptyList()
                    else dao.constraintsFor(existing.map { it.id })
                val constrained = constraints.mapTo(HashSet()) { it.faceId }
                // A face carries a user decision when its assignment says so or a constraint
                // exists.
                val (decided, replaceable) =
                    existing.partition {
                        it.assignment < 0 ||
                            it.assignment >= FaceAssignment.Confirmed.ordinal ||
                            it.id in constrained
                    }
                replaceable.mapNotNullTo(touched) { it.personId }
                if (replaceable.isNotEmpty()) dao.deleteFaces(replaceable.map { it.id })
                val matched = HashSet<Long>()
                analysis.faces.forEachIndexed { i, d ->
                    val box = d.box
                    val match =
                        decided
                            .asSequence()
                            .filter { it.id !in matched && iou(it, box) > 0.5f }
                            .filter {
                                it.assignment >= 0 ||
                                    (it.embeddingProducer == analysis.producer &&
                                        sameIdentity(it.embedding, d.embedding))
                            }
                            .maxByOrNull { iou(it, box) }
                    if (match != null) {
                        matched += match.id
                        match.personId?.let(touched::add)
                        dao.upsertFaces(
                            listOf(
                                match.copy(
                                    assignment =
                                        if (match.assignment < 0) -match.assignment - 1
                                        else match.assignment,
                                    boxLeft = box.left,
                                    boxTop = box.top,
                                    boxRight = box.right,
                                    boxBottom = box.bottom,
                                    quality = d.quality,
                                    embedding = d.embedding ?: match.embedding,
                                    embeddingProducer =
                                        if (d.embedding != null) analysis.producer
                                        else match.embeddingProducer,
                                    embeddingRevision =
                                        if (d.embedding != null) media.revision
                                        else match.embeddingRevision,
                                )
                            )
                        )
                        return@forEachIndexed
                    }
                    val admitted = PeopleFaceAdmission.canSeed(analysis.producer, d.quality)
                    val clusterKey = analysis.clusterKeys.getOrNull(i).takeIf { admitted }
                    val ambiguous = analysis.ambiguous.getOrNull(i) == true || !admitted
                    var personId: Long? = null
                    if (clusterKey != null) {
                        val cluster = ensureCluster(clusterKey, now)
                        personId = cluster.personId.takeUnless { ambiguous }
                        val forbidden = constraints.any { c ->
                            c.kind == FaceConstraintEntity.CANNOT_LINK && c.personId == personId
                        }
                        if (forbidden) personId = null
                    }
                    dao.insertFace(
                        FaceEntity(
                            mediaId = media.id,
                            boxLeft = box.left,
                            boxTop = box.top,
                            boxRight = box.right,
                            boxBottom = box.bottom,
                            quality = d.quality,
                            sizePx = d.sizePx,
                            frontal = d.frontal,
                            sharp = d.sharp,
                            occluded = d.occluded,
                            personId = personId,
                            clusterId = clusterKey,
                            assignment =
                                (if (personId != null || ambiguous) FaceAssignment.Suggested
                                    else FaceAssignment.None)
                                    .ordinal,
                            ambiguous = ambiguous,
                            sortKey = media.sortTakenMillis,
                            embedding = d.embedding,
                            createdAtMillis = now,
                            embeddingProducer = analysis.producer,
                            embeddingRevision = if (d.embedding != null) media.revision else null,
                        )
                    )
                    personId?.let(touched::add)
                }
            }
            refreshClusters(touchedClusters, touched, now)
            if (touched.isNotEmpty()) dao.refreshPersons(touched.toList(), now)
            Unit
        }
        // The duplicate scan is catalog-wide: every person, their constraints, faces and visible
        // faces, then a merge plan. Inside the delivery's write transaction it held the single
        // writer past Room's acquire timeout, and Room's own invalidation refresh then crashed the
        // process with "Timed out attempting to acquire a writer connection". The scan is already
        // throttled and already runs after the rebuild transaction commits; here it runs right
        // after this delivery commits, still under the ingest mutex so no delivery interleaves.
        reconcileDuplicatePeople(now)
    }

    /**
     * Runtime cluster keys are proposals, not evidence; an identical replay keeps catalog
     * decisions.
     */
    private fun isIdenticalReplay(analysis: FaceAnalysis, existing: List<FaceEntity>): Boolean {
        if (analysis.producer == null || analysis.revision == null) return false
        val unmatched =
            existing.filter { it.assignment != FaceAssignment.ManualTag.ordinal }.toMutableList()
        if (unmatched.size != analysis.faces.size) return false
        for (detection in analysis.faces) {
            val index = unmatched.indexOfFirst { row ->
                row.embeddingProducer == analysis.producer &&
                    (row.embedding == null || row.embeddingRevision == analysis.revision) &&
                    row.boxLeft == detection.box.left &&
                    row.boxTop == detection.box.top &&
                    row.boxRight == detection.box.right &&
                    row.boxBottom == detection.box.bottom &&
                    row.quality == detection.quality &&
                    row.sizePx == detection.sizePx &&
                    row.frontal == detection.frontal &&
                    row.sharp == detection.sharp &&
                    row.occluded == detection.occluded &&
                    (row.embedding?.contentEquals(detection.embedding ?: byteArrayOf())
                        ?: (detection.embedding == null))
            }
            if (index < 0) return false
            unmatched.removeAt(index)
        }
        return true
    }

    private fun sameIdentity(previous: ByteArray?, current: ByteArray?): Boolean {
        val a = previous?.let(FaceEmbedding::ofInt8) ?: return false
        val b = current?.let(FaceEmbedding::ofInt8) ?: return false
        if (a.dimension != b.dimension) return false
        var score = 0f
        for (i in 0 until a.dimension) score += a.component(i) * b.component(i)
        return score >= OnlineFaceClusterer.Config.STRONG_EXEMPLAR_THRESHOLD
    }

    /**
     * A promoted cluster can duplicate an existing person when pose/age/lighting diluted its
     * centroid. Reconcile only strong, independently compatible matches; user names and cannot-link
     * decisions remain authoritative. Throttled because this is a catalog-wide comparison.
     */
    private suspend fun reconcileDuplicatePeople(now: Long, force: Boolean = false): Int {
        if (!force && now - lastDuplicateReconcile < DUPLICATE_RECONCILE_MS) return 0
        val people = dao.peopleWithPhotos()
        if (people.size < 2) return 0
        lastDuplicateReconcile = now
        val ids = people.map { it.id }
        val constraints = ids.chunked(512).flatMap { dao.constraintsOf(it) }
        val owners =
            constraints
                .map { it.faceId }
                .distinct()
                .chunked(512)
                .flatMap { dao.faces(it) }
                .associate { it.id to it.personId }
        val plan =
            DuplicatePersonMerger.plan(
                people,
                ids.chunked(512).flatMap { dao.visibleFacesOf(it) },
                constraints,
                owners,
            )
        if (plan.isEmpty()) return 0
        val tx = Tx()
        var merged = 0
        for (merge in plan) {
            try {
                tx.merge(listOf(merge.from), merge.into)
                merged++
                android.util.Log.i(
                    "LumaPeople",
                    "duplicate merge from=${merge.from} into=${merge.into} " +
                        "similarity=${"%.3f".format(merge.similarity)}",
                )
            } catch (_: NotFound) {
                // The plan is a snapshot. A person can disappear before its turn (another merge in
                // this transaction, a purge, or a concurrent correction); skipping the stale entry
                // is correct and must never abort face ingestion.
            }
        }
        if (tx.touched.isNotEmpty()) dao.refreshPersons(tx.touched.toList(), now)
        return merged
    }

    /**
     * Debug/qualification entry point: run duplicate reconciliation even when the rebuild marker
     * says the generation is complete. Production calls this after every rebuild and ingest.
     */
    suspend fun reconcileDuplicatePeopleNow(): Int =
        withContext(io) {
            ingestMutex.withLock {
                if (!granted()) return@withLock 0
                reconcileDuplicatePeople(clock.now(), force = true)
            }
        }

    /**
     * Debug/qualification entry point: detach explicit anchors from automatic clusters immediately
     * instead of waiting for the next publication. Publication already applies this invariant.
     */
    suspend fun detachAnchoredClustersNow(): Int =
        withContext(io) {
            ingestMutex.withLock {
                if (!granted()) return@withLock 0
                val rows = dao.anchoredClusteredFaces()
                if (rows.isEmpty()) return@withLock 0
                db.withWriteTransaction {
                    dao.upsertFaces(rows.map { it.copy(clusterId = null) })
                    dao.pruneUnreferencedClusters()
                }
                rows.size
            }
        }

    /**
     * Debug/qualification entry point: remove automatic person/cluster shells left empty by a
     * manual Not-a-face or Stranger correction without waiting for a new generation.
     */
    suspend fun pruneEmptyAutomaticPeopleNow() {
        withContext(io) {
            ingestMutex.withLock {
                if (!granted()) return@withLock
                db.withWriteTransaction {
                    dao.pruneUnreferencedClusters()
                    dao.pruneEmptyUnnamedPersons()
                }
            }
        }
    }

    /**
     * Debug/qualification entry point: a person-level strong attachment pass after publication.
     * Cluster-level hosts miss faces when a person has several clusters; this groups all of a
     * person's faces for evidence, then attaches to a real cluster of that person. It also prunes
     * the empty shells left by a reviewed move.
     */
    suspend fun attachStrongToPeopleNow(): Int =
        withContext(io) {
            ingestMutex.withLock {
                if (!granted()) return@withLock 0
                attachStrongLocked()
            }
        }

    /**
     * The person-level pass, already inside the ingest lock. Every full generation ends with it so
     * a capped cluster plan cannot leave overwhelming evidence sitting in Review.
     */
    private suspend fun attachStrongLocked(sinceFaceId: Long = 0L): Int {
        val faces = dao.regroupFaces()
        val constraints = dao.regroupConstraints()
        val personCluster =
            faces
                .filter {
                    it.personId != null &&
                        it.clusterId != null &&
                        !it.ambiguous &&
                        it.assignment in 1..3
                }
                .groupBy { it.personId!! }
                .mapValues { (_, rows) ->
                    rows.groupBy { it.clusterId }.maxByOrNull { it.value.size }?.key
                }
        if (personCluster.isEmpty()) return 0
        val synthetic =
            faces.map { face ->
                if (
                    face.personId != null &&
                        !face.ambiguous &&
                        face.assignment in 1..3 &&
                        face.sizePx >= 40
                )
                    face.copy(clusterId = face.personId)
                else face
            }
        val result =
            PeopleStrongAttachments.attach(
                synthetic,
                constraints,
                PeopleStrongAttachments.Config(
                    prefilter = .55f,
                    shortlist = 8,
                    diverseRepresentatives = true,
                    maxComparisons = 100_000_000,
                    // Eight far-point representatives miss the dense centre of a 2,000-face
                    // identity; the centroid path recovers Review faces whose exact best link is
                    // .96 while every representative sits below .30 (129 faces on 27 November).
                    centerFloor = .45f,
                    centerShortlist = 8,
                    anchorEdge = .85f,
                    anchorSupportEdge = .55f,
                    anchorSupportPhotos = 2,
                    anchorMargin = .15f,
                ),
                sinceFaceId = sinceFaceId,
            )
        val before = faces.associateBy { it.id }
        val changed =
            result.rows.mapNotNull { row ->
                val old = before[row.id] ?: return@mapNotNull null
                if (!old.ambiguous || row.ambiguous || row.personId == null) return@mapNotNull null
                val cluster = personCluster[row.personId] ?: return@mapNotNull null
                row.copy(clusterId = cluster)
            }
        val now = clock.now()
        db.withWriteTransaction {
            if (changed.isNotEmpty()) {
                dao.upsertFaces(changed)
                val touchedPersons = changed.mapNotNull { it.personId }.toMutableSet()
                val touchedClusters = changed.mapNotNull { it.clusterId }.toSet()
                refreshClusters(touchedClusters, touchedPersons, now)
                for (chunk in touchedPersons.chunked(256)) dao.refreshPersons(chunk, now)
            }
            dao.pruneUnreferencedClusters()
            dao.pruneEmptyUnnamedPersons()
        }
        return changed.size
    }

    /**
     * Attach-only maintenance for small growth. Assumes the ingest lock. Advances the face-count
     * marker so a routine refresh is seconds instead of a full clean rebuild.
     */
    private suspend fun lightRefreshLocked(scanAll: Boolean = false): Int {
        val generationKey = PeopleRebuildPolicy.GENERATION
        val maxKey = "$generationKey.maxFace"
        val since = if (scanAll) 0L else kv.kv(maxKey)?.toLongOrNull() ?: 0L
        // Capture the boundary before scanning: a face that arrives during the pass is processed
        // by the next light refresh instead of being marked scanned without being seen.
        val maxBefore = dao.maxFaceId()
        var attached = 0
        for (round in 1..2) {
            val added = attachStrongLocked(since)
            attached += added
            if (added == 0) break
        }
        val current = dao.regroupFaceCount()
        db.withWriteTransaction {
            kv.putKv(KvEntity("$generationKey.faces", current.toString()))
            kv.putKv(KvEntity(maxKey, maxBefore.toString()))
            dao.pruneUnreferencedClusters()
            dao.pruneEmptyUnnamedPersons()
        }
        return attached
    }

    /**
     * Debug/qualification cleanup: remove an unnamed person that has no faces and only stale
     * constraints. Named people and anyone with evidence never qualify.
     */
    suspend fun pruneEmptyPersonNow(personId: Long): Boolean =
        withContext(io) {
            ingestMutex.withLock {
                val person = dao.person(personId) ?: return@withLock false
                if (!person.name.isNullOrBlank()) return@withLock false
                if (dao.facesOfPersonCount(personId) > 0L) return@withLock false
                db.withWriteTransaction {
                    dao.deleteConstraintsForPerson(personId)
                    dao.deletePersonRow(personId)
                }
                true
            }
        }

    /**
     * A single foreign face inside a large identity has no component to extract. It is safe to
     * return to Review only when it is far from the host centroid and its best cross-photo link to
     * the host is weak. Calibrated on 599: the foreign singleton links at .43; legitimate
     * low-cosine profiles are .456 or higher.
     */
    internal fun isolatedOutlier(centroidMean: Float, bestLink: Float): Boolean =
        centroidMean <= ISOLATED_CENTROID_MAX && bestLink < ISOLATED_BEST_MAX

    /**
     * Same-photo exclusivity. Variables that would be lost by loosening this: a generated
     * multi-panel grid repeats one character at >= .31 (one 16-panel image owns ten faces of the
     * same woman), while real group photos put different identities at .146-.30 in one frame.
     */
    internal fun photoExclusiveConflict(cosine: Float): Boolean = cosine < PHOTO_EXCLUSIVE_COS

    /** The pair must be a different identity AND the weaker side must be a clear straggler. */
    internal fun photoExclusiveVictim(cosine: Float, victimCenter: Float): Boolean =
        photoExclusiveConflict(cosine) && victimCenter <= PHOTO_EXCLUSIVE_VICTIM_MAX

    private suspend fun detachIsolatedReviewLocked(): Int {
        val faces = dao.regroupFaces()
        val constraints = dao.regroupConstraints()
        val must =
            constraints
                .filter { it.kind == FaceConstraintEntity.MUST_LINK }
                .mapTo(HashSet()) { it.faceId }
        val existingCannot =
            constraints
                .filter { it.kind == FaceConstraintEntity.CANNOT_LINK }
                .mapTo(HashSet()) { it.faceId to it.personId }
        val hosts =
            faces
                .filter {
                    it.personId != null &&
                        it.clusterId != null &&
                        !it.ambiguous &&
                        it.assignment in 1..3 &&
                        it.sizePx >= 40 &&
                        it.embedding != null
                }
                .groupBy { it.personId!! }
        val now = clock.now()
        val detached = ArrayList<Triple<FaceEntity, Long, Long>>()
        val added = ArrayList<FaceConstraintEntity>()
        for ((personId, members) in hosts) {
            if (members.size < ISOLATED_HOST_MIN_FACES) continue
            val hostHits = ArrayList<Pair<FaceEntity, Pair<Long, Float>>>()
            val vectors = HashMap<Long, FloatArray>(members.size * 2)
            for (member in members) {
                val embedding = member.embedding?.let(FaceEmbedding::ofInt8) ?: continue
                val vector = FloatArray(embedding.dimension) { embedding.component(it) }
                var norm = 0.0
                for (value in vector) norm += value.toDouble() * value
                if (norm <= 0.0) continue
                val inverse = (1.0 / kotlin.math.sqrt(norm)).toFloat()
                for (d in vector.indices) vector[d] *= inverse
                vectors[member.id] = vector
            }
            if (vectors.isEmpty()) continue
            val centroid = FloatArray(vectors.values.first().size)
            for (vector in vectors.values) {
                for (d in vector.indices) centroid[d] += vector[d]
            }
            var norm = 0.0
            for (value in centroid) norm += value.toDouble() * value
            if (norm <= 0.0) continue
            val inverse = (1.0 / kotlin.math.sqrt(norm)).toFloat()
            for (d in centroid.indices) centroid[d] *= inverse
            for (member in members) {
                if (member.assignment >= 2 || member.id in must) continue
                val vector = vectors[member.id] ?: continue
                var centroidMean = 0f
                for (d in vector.indices) centroidMean += vector[d] * centroid[d]
                if (centroidMean > ISOLATED_CENTROID_MAX) continue
                var best = -1f
                for (other in members) {
                    if (other.id == member.id || other.mediaId == member.mediaId) continue
                    val otherVector = vectors[other.id] ?: continue
                    var score = 0f
                    for (d in vector.indices) score += vector[d] * otherVector[d]
                    if (score > best) best = score
                }
                if (!isolatedOutlier(centroidMean, best)) continue
                val cluster = member.clusterId ?: continue
                hostHits += member to (cluster to best)
            }
            // Blast-radius cap: a genuinely mixed person has a component for the outlier-series
            // pass, so this rule may only ever shed a couple of stray faces. If the thresholds
            // misfire on an unfamiliar catalog, the damage stays bounded per person.
            hostHits
                .sortedBy { it.second.second }
                .take(ISOLATED_MAX_PER_HOST)
                .forEach { (member, target) ->
                    val (cluster, _) = target
                    detached += Triple(member, personId, cluster)
                    if ((member.id to personId) !in existingCannot) {
                        added +=
                            FaceConstraintEntity(
                                0,
                                member.id,
                                personId,
                                FaceConstraintEntity.CANNOT_LINK,
                                now,
                            )
                    }
                }
        }
        if (detached.isEmpty()) return 0
        val rows =
            detached.map { (face, _, _) ->
                face.copy(
                    personId = null,
                    clusterId = null,
                    assignment = FaceAssignment.None.ordinal,
                    ambiguous = true,
                )
            }
        val touchedPeople = detached.map { it.second }.toMutableSet()
        val touchedClusters = detached.map { it.third }.toSet()
        db.withWriteTransaction {
            dao.upsertFaces(rows)
            if (added.isNotEmpty()) dao.insertConstraints(added)
            refreshClusters(touchedClusters, touchedPeople, now)
            for (chunk in touchedPeople.chunked(256)) dao.refreshPersons(chunk, now)
            dao.pruneUnreferencedClusters()
            dao.pruneEmptyUnnamedPersons()
        }
        return rows.size
    }

    /**
     * One person cannot be two faces in one frame. A real group photo holds a different identity
     * at a cosine far below one person's own modes (.146-.30 measured on 27 November), while a
     * generated multi-panel grid - the same character repeated in one PNG - measures .31 or more,
     * and a reflection or printed portrait of the same person stays above .5. When a person holds
     * such a pair, the weaker face (lower cosine to the host centroid) returns to Review with a
     * CANNOT_LINK. The host-on-the-same-photo rule then prevents the plan from putting it back.
     *
     * Measured contamination this targets: 602 owns two different women in the same wedding
     * photos (one appears in 8 photos, another in 7), and 1709/1783/1825/599 hold one or two
     * stragglers each.
     */
    private suspend fun detachPhotoExclusiveLocked(): Int {
        val faces = dao.regroupFaces()
        val constraints = dao.regroupConstraints()
        val must =
            constraints
                .filter { it.kind == FaceConstraintEntity.MUST_LINK }
                .mapTo(HashSet()) { it.faceId }
        val existingCannot =
            constraints
                .filter { it.kind == FaceConstraintEntity.CANNOT_LINK }
                .mapTo(HashSet()) { it.faceId to it.personId }
        val now = clock.now()
        val detached = ArrayList<Triple<FaceEntity, Long, Long>>()
        val added = ArrayList<FaceConstraintEntity>()
        val hosts =
            faces
                .filter {
                    it.personId != null &&
                        it.clusterId != null &&
                        !it.ambiguous &&
                        it.assignment in 1..3 &&
                        it.sizePx >= 40 &&
                        it.embedding != null
                }
                .groupBy { it.personId!! }
        for ((personId, members) in hosts) {
            if (members.size < PHOTO_EXCLUSIVE_MIN_FACES) continue
            val vectors = HashMap<Long, FloatArray>(members.size * 2)
            for (member in members) {
                val embedding = member.embedding?.let(FaceEmbedding::ofInt8) ?: continue
                val vector = FloatArray(embedding.dimension) { embedding.component(it) }
                var norm = 0.0
                for (value in vector) norm += value.toDouble() * value
                if (norm <= 0.0) continue
                val inverse = (1.0 / kotlin.math.sqrt(norm)).toFloat()
                for (d in vector.indices) vector[d] *= inverse
                vectors[member.id] = vector
            }
            if (vectors.isEmpty()) continue
            val centroid = FloatArray(vectors.values.first().size)
            for (vector in vectors.values) {
                for (d in vector.indices) centroid[d] += vector[d]
            }
            var norm = 0.0
            for (value in centroid) norm += value.toDouble() * value
            if (norm <= 0.0) continue
            val inverse = (1.0 / kotlin.math.sqrt(norm)).toFloat()
            for (d in centroid.indices) centroid[d] *= inverse
            val center = HashMap<Long, Float>(members.size)
            for (member in members) {
                val vector = vectors[member.id] ?: continue
                var score = 0f
                for (d in vector.indices) score += vector[d] * centroid[d]
                center[member.id] = score
            }
            var personDetached = 0
            for ((_, group) in members.groupBy { it.mediaId }) {
                if (group.size < 2) continue
                val alive = group.toMutableList()
                while (alive.size > 1 && personDetached < PHOTO_EXCLUSIVE_MAX_PER_PERSON) {
                    var pair: Pair<FaceEntity, FaceEntity>? = null
                    var minimum = PHOTO_EXCLUSIVE_COS
                    for (i in alive.indices) {
                        for (j in i + 1 until alive.size) {
                            val a = alive[i]
                            val b = alive[j]
                            val va = vectors[a.id] ?: continue
                            val vb = vectors[b.id] ?: continue
                            var score = 0f
                            for (d in va.indices) score += va[d] * vb[d]
                            if (score < minimum) {
                                minimum = score
                                pair = a to b
                            }
                        }
                    }
                    val (a, b) = pair ?: break
                    // An anchored or must-linked face is the owner's decision; never shed it.
                    if (
                        a.assignment >= 2 ||
                            b.assignment >= 2 ||
                            a.id in must ||
                            b.id in must
                    )
                        break
                    val victim = if ((center[a.id] ?: 0f) <= (center[b.id] ?: 0f)) a else b
                    // A victim that is itself central means the person is a 50/50 mix: picking one
                    // face would be a coin flip, and a CANNOT_LINK would exile a legitimate face.
                    // That case needs a split, not this rule.
                    if (!photoExclusiveVictim(minimum, center[victim.id] ?: 1f)) break
                    val cluster = victim.clusterId ?: break
                    detached += Triple(victim, personId, cluster)
                    if ((victim.id to personId) !in existingCannot) {
                        added +=
                            FaceConstraintEntity(
                                0,
                                victim.id,
                                personId,
                                FaceConstraintEntity.CANNOT_LINK,
                                now,
                            )
                    }
                    alive.remove(victim)
                    personDetached++
                }
            }
        }
        if (detached.isEmpty()) return 0
        val rows =
            detached.map { (face, _, _) ->
                face.copy(
                    personId = null,
                    clusterId = null,
                    assignment = FaceAssignment.None.ordinal,
                    ambiguous = true,
                )
            }
        val touchedPeople = detached.map { it.second }.toMutableSet()
        val touchedClusters = detached.map { it.third }.toSet()
        db.withWriteTransaction {
            dao.upsertFaces(rows)
            if (added.isNotEmpty()) dao.insertConstraints(added)
            refreshClusters(touchedClusters, touchedPeople, now)
            for (chunk in touchedPeople.chunked(256)) dao.refreshPersons(chunk, now)
            dao.pruneUnreferencedClusters()
            dao.pruneEmptyUnnamedPersons()
        }
        return rows.size
    }

    /**
     * Debug/qualification: return one face to automatic grouping and remove the manual
     * constraints written for it. Used to prove the algorithm reproduces a result without a
     * per-face edit.
     */
    suspend fun resetFaceToAutomaticNow(faceId: Long): Boolean =
        withContext(io) {
            ingestMutex.withLock {
                val face = dao.face(faceId) ?: return@withLock false
                val before = face.personId
                val now = clock.now()
                db.withWriteTransaction {
                    dao.deleteConstraintsForFace(faceId)
                    dao.upsertFaces(
                        listOf(
                            face.copy(
                                personId = null,
                                clusterId = null,
                                assignment = FaceAssignment.None.ordinal,
                                ambiguous = false,
                            )
                        )
                    )
                    before?.let { dao.refreshPersons(listOf(it), now) }
                    dao.pruneUnreferencedClusters()
                    dao.pruneEmptyUnnamedPersons()
                }
                true
            }
        }

    /**
     * Debug/qualification entry point for the routine light refresh. [scanAll] ignores the
     * max-face marker so the attach-only pass can be measured across the whole Review pool
     * without running a plan.
     */
    suspend fun lightRefreshNow(scanAll: Boolean = false): Int =
        withContext(io) {
            ingestMutex.withLock {
                if (!granted()) return@withLock 0
                lightRefreshLocked(scanAll)
            }
        }

    private var lastDuplicateReconcile = 0L

    private suspend fun ensureCluster(key: Long, now: Long): FaceClusterEntity {
        val found = clusterById(key)
        if (found != null) return found
        val c =
            FaceClusterEntity(
                id = key,
                personId = null,
                faceCount = 0,
                representatives = "",
                updatedAtMillis = now,
            )
        dao.upsertClusters(listOf(c))
        return c
    }

    private suspend fun clusterById(id: Long): FaceClusterEntity? =
        dao.clustersOfIds(listOf(id)).firstOrNull()

    private suspend fun refreshClusters(keys: Set<Long>, touched: MutableSet<Long>, now: Long) {
        for (key in keys) {
            val c = clusterById(key) ?: continue
            val count = dao.clusterFaceCount(key)
            val personId =
                c.personId
                    ?: if (count >= MIN_CLUSTER_FACES) {
                        dao.insertPerson(newPerson(null, now))
                    } else null
            if (personId != null) {
                // Promote the earlier observations too. User decisions are never rewritten.
                dao.assignUnconstrainedClusterFaces(key, personId)
                touched.add(personId)
            }
            val reps = dao.clusterRepresentativeIds(key).joinToString(",")
            dao.upsertClusters(
                listOf(
                    c.copy(
                        personId = personId,
                        faceCount = count,
                        representatives = reps,
                        updatedAtMillis = now,
                    )
                )
            )
        }
    }

    // ---- transactional mutation with snapshot undo ----

    private class NotFound : RuntimeException()

    /** Collects the before-image of everything a correction touches. */
    private inner class Tx {
        val facesBefore = HashMap<Long, FaceEntity>()
        val personsBefore = HashMap<Long, PersonEntity>()
        val clustersBefore = HashMap<Long, FaceClusterEntity>()
        val constraintsBefore = HashMap<Long, FaceConstraintEntity>()
        val createdPersons = ArrayList<Long>()
        val createdClusters = ArrayList<Long>()
        val insertedFaces = ArrayList<Long>()
        val insertedConstraints = ArrayList<Long>()
        val touched = HashSet<Long>()

        suspend fun face(id: Long): FaceEntity? = dao.face(id)

        suspend fun person(id: Long): PersonEntity? = dao.person(id)

        suspend fun saveFace(f: FaceEntity) {
            val before = dao.face(f.id)
            if (before != null) {
                facesBefore.putIfAbsent(f.id, before)
                before.personId?.let(touched::add)
            }
            f.personId?.let(touched::add)
            dao.upsertFaces(listOf(f))
        }

        suspend fun insertFace(f: FaceEntity) {
            insertedFaces += dao.insertFace(f)
            f.personId?.let(touched::add)
        }

        suspend fun savePerson(p: PersonEntity) {
            dao.person(p.id)?.let { personsBefore.putIfAbsent(p.id, it) }
            dao.updatePerson(p)
            touched += p.id
        }

        suspend fun createPerson(name: String?): Long {
            val id =
                dao.insertPerson(newPerson(name?.trim()?.takeIf { it.isNotEmpty() }, clock.now()))
            createdPersons += id
            touched += id
            return id
        }

        suspend fun constraint(faceId: Long, personId: Long, kind: Int) {
            insertedConstraints +=
                dao.insertConstraints(
                        listOf(
                            FaceConstraintEntity(
                                faceId = faceId,
                                personId = personId,
                                kind = kind,
                                createdAtMillis = clock.now(),
                            )
                        )
                    )
                    .first()
        }

        /** Confirmed assignment plus must-link; a previous person gets a cannot-link. */
        suspend fun assign(faceId: Long, personId: Long, confirm: Boolean) {
            val f = face(faceId) ?: throw NotFound()
            if (person(personId) == null) throw NotFound()
            val previous = f.personId ?: f.clusterId?.let { clusterById(it)?.personId }
            val cluster = f.clusterId?.let { clusterById(it) }
            val targetCluster =
                when {
                    confirm -> null
                    cluster?.personId == personId -> cluster.id
                    f.embedding == null -> null
                    else ->
                        dao.clustersOf(listOf(personId)).minOfOrNull { it.id }
                            ?: dao.insertCluster(
                                    FaceClusterEntity(
                                        0,
                                        personId,
                                        1,
                                        faceId.toString(),
                                        clock.now(),
                                    )
                                )
                                .also(createdClusters::add)
                }
            saveFace(
                f.copy(
                    personId = personId,
                    clusterId = targetCluster,
                    assignment = if (confirm) FaceAssignment.Confirmed.ordinal else f.assignment,
                    ambiguous = false,
                )
            )
            constraint(faceId, personId, FaceConstraintEntity.MUST_LINK)
            if (previous != null && previous != personId)
                constraint(faceId, previous, FaceConstraintEntity.CANNOT_LINK)
        }

        suspend fun merge(from: List<Long>, into: Long) {
            val target = person(into) ?: throw NotFound()
            val sources = dao.persons(from.filter { it != into })
            if (sources.isEmpty()) return
            for (f in dao.facesOf(sources.map { it.id })) saveFace(f.copy(personId = into))
            for (c in dao.clustersOf(sources.map { it.id })) {
                clustersBefore.putIfAbsent(c.id, c)
                dao.upsertClusters(listOf(c.copy(personId = into)))
            }
            for (c in dao.constraintsOf(sources.map { it.id })) {
                constraintsBefore.putIfAbsent(c.id, c)
                dao.upsertConstraints(listOf(c.copy(personId = into)))
            }
            val adoptedName = target.name ?: sources.firstNotNullOfOrNull { it.name }
            savePerson(
                target.copy(
                    name = adoptedName,
                    isMe = target.isMe || sources.any { it.isMe },
                    updatedAtMillis = clock.now(),
                )
            )
            for (s in sources) personsBefore.putIfAbsent(s.id, s)
            dao.deletePersons(sources.map { it.id })
        }
    }

    private suspend fun mutate(block: suspend (Tx) -> Unit): Outcome<UndoToken> =
        withContext(io) {
            if (!granted()) return@withContext Outcome.Failure(LumaError.AccessRevoked)
            try {
                val tx = Tx()
                db.withWriteTransaction {
                    block(tx)
                    dao.refreshPersons(tx.touched.toList(), clock.now())
                }
                Outcome.Success(undo.register(OWNER) { revert(tx) })
            } catch (_: NotFound) {
                Outcome.Failure(LumaError.NotFound)
            }
        }

    private suspend fun revert(tx: Tx) {
        db.withWriteTransaction {
            if (tx.insertedConstraints.isNotEmpty()) dao.deleteConstraints(tx.insertedConstraints)
            if (tx.constraintsBefore.isNotEmpty())
                dao.upsertConstraints(tx.constraintsBefore.values.toList())
            if (tx.personsBefore.isNotEmpty()) dao.upsertPersons(tx.personsBefore.values.toList())
            if (tx.facesBefore.isNotEmpty()) dao.upsertFaces(tx.facesBefore.values.toList())
            if (tx.insertedFaces.isNotEmpty()) dao.deleteFaces(tx.insertedFaces)
            if (tx.clustersBefore.isNotEmpty())
                dao.upsertClusters(tx.clustersBefore.values.toList())
            // A later ingest can already have added observations to a new cluster. Only
            // remove clusters left empty by restoring this correction.
            if (tx.createdClusters.isNotEmpty()) dao.deleteEmptyClusters(tx.createdClusters)
            if (tx.createdPersons.isNotEmpty()) dao.deletePersons(tx.createdPersons)
            val touched = (tx.touched + tx.personsBefore.keys) - tx.createdPersons.toSet()
            if (touched.isNotEmpty()) dao.refreshPersons(touched.toList(), clock.now())
        }
    }

    private suspend fun granted(): Boolean {
        settings.awaitLoaded()
        return settings.observe(app.luma.core.preferences.SettingKeys.AiFaces).value
    }

    private fun manualTag(mediaId: Long, box: NormBox, personId: Long, sortKey: Long): FaceEntity =
        FaceEntity(
            mediaId = mediaId,
            boxLeft = box.left,
            boxTop = box.top,
            boxRight = box.right,
            boxBottom = box.bottom,
            quality = null,
            sizePx = 0,
            frontal = false,
            sharp = false,
            occluded = false,
            personId = personId,
            clusterId = null,
            assignment = FaceAssignment.ManualTag.ordinal,
            ambiguous = false,
            sortKey = sortKey,
            embedding = null,
            createdAtMillis = clock.now(),
        )

    private fun newPerson(name: String?, now: Long) =
        PersonEntity(
            name = name,
            coverFaceId = null,
            coverPinned = false,
            photoCount = 0,
            isMe = false,
            hidden = false,
            pendingReview = 0,
            createdAtMillis = now,
            updatedAtMillis = now,
        )

    private fun iou(f: FaceEntity, b: NormBox): Float {
        val l = maxOf(f.boxLeft, b.left)
        val t = maxOf(f.boxTop, b.top)
        val r = minOf(f.boxRight, b.right)
        val btm = minOf(f.boxBottom, b.bottom)
        val inter = maxOf(0f, r - l) * maxOf(0f, btm - t)
        val union = (f.boxRight - f.boxLeft) * (f.boxBottom - f.boxTop) + b.width * b.height - inter
        return if (union <= 0f) 0f else inter / union
    }

    private fun PersonRow.toModel() =
        Person(
            id = PersonId(id),
            name = name,
            coverFaceId = coverFaceId?.let(::FaceId),
            coverMediaId = coverMediaId?.let(::MediaId),
            coverPinned = coverPinned,
            photoCount = photoCount,
            isMe = isMe,
            hidden = hidden,
            pendingReviewCount = pendingReview,
        )

    private fun FaceEntity.toModel() =
        Face(
            id = FaceId(id),
            mediaId = MediaId(mediaId),
            box = NormBox(boxLeft, boxTop, boxRight, boxBottom),
            quality = quality?.let { FaceQuality(it, sizePx, frontal, sharp, occluded) },
            personId = personId?.let(::PersonId),
            clusterId = clusterId?.let(::FaceClusterId),
            assignment = FaceAssignment.entries.getOrElse(assignment) { FaceAssignment.None },
        )

    private fun ReviewRow.toModel() =
        FaceReviewCandidate(
            face =
                Face(
                    id = FaceId(id),
                    mediaId = MediaId(mediaId),
                    box = NormBox(boxLeft, boxTop, boxRight, boxBottom),
                    quality = quality?.let { FaceQuality(it, sizePx, frontal, sharp, occluded) },
                    personId = personId?.let(::PersonId),
                    clusterId = clusterId?.let(::FaceClusterId),
                    assignment =
                        FaceAssignment.entries.getOrElse(assignment) { FaceAssignment.None },
                ),
            mediaUri = uri,
            mediaRevision = revision,
            suggestedPersonId = personId?.let(::PersonId),
        )

    private companion object {
        const val OWNER = "people"
        const val IMAGE_SPACE = "image"
        const val NEARBY_VECTOR_PAGE = 512
        const val REVIEW_LIMIT = 50
        const val MIN_CLUSTER_FACES = 3
        /** Tiny crops are often patterns/statues; they stay assigned but do not found a person. */
        private const val MIN_AUTOMATIC_FACE_PX = 40
        const val DUPLICATE_RECONCILE_MS = 30_000L
        /** A single foreign face inside a large identity: measured on 599 (see the rule). */
        const val ISOLATED_HOST_MIN_FACES = 200
        const val ISOLATED_CENTROID_MAX = .30f
        const val ISOLATED_BEST_MAX = .45f
        /** Blast-radius bound: a mixed person is the outlier-series pass's job, not this rule's. */
        const val ISOLATED_MAX_PER_HOST = 2
        /**
         * Same-photo exclusivity. Real group photos put different identities at .146-.30 in one
         * frame; a generated multi-panel grid repeats one character at >= .31, and a reflection or
         * printed portrait of the same person stays above .5.
         */
        const val PHOTO_EXCLUSIVE_COS = .30f
        const val PHOTO_EXCLUSIVE_MIN_FACES = 4
        const val PHOTO_EXCLUSIVE_MAX_PER_PERSON = 12
        /** A central victim means a 50/50 mix; that needs a split, not an exiled face. */
        const val PHOTO_EXCLUSIVE_VICTIM_MAX = .55f
    }
}
