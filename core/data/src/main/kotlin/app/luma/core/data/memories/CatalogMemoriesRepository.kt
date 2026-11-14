package app.luma.core.data.memories

import android.util.Log
import androidx.room3.withWriteTransaction
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.MemoriesRepository
import app.luma.core.data.api.PeopleConsentSource
import app.luma.core.data.api.PerceptualHasher
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.ZoneSource
import app.luma.core.data.util.guarded
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.MemoriesDao
import app.luma.core.database.dao.MemoryMemberRow
import app.luma.core.database.model.KvEntity
import app.luma.core.database.model.MemoryHiddenRangeEntity
import app.luma.core.database.model.MemoryItemEntity
import app.luma.core.database.model.MemoryPersonBlockEntity
import app.luma.core.database.model.MemoryPlaceBlockEntity
import app.luma.core.database.model.MemoryReadItemEntity
import app.luma.core.database.model.MemorySelectionCacheEntity
import app.luma.core.database.model.MemoryStoryEntity
import app.luma.core.database.model.MemoryStoryStateEntity
import app.luma.core.database.model.MemorySubjectEntity
import app.luma.core.database.model.MemorySurfaceLogEntity
import app.luma.core.database.model.MemoryTypePrefEntity
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.MemoriesFeed
import app.luma.core.model.MemoriesPolicy
import app.luma.core.model.MemoriesState
import app.luma.core.model.MemoryBucketCount
import app.luma.core.model.MemoryCard
import app.luma.core.model.MemoryCoverMode
import app.luma.core.model.MemoryDebugDump
import app.luma.core.model.MemoryDebugStory
import app.luma.core.model.MemoryEditedFields
import app.luma.core.model.MemoryHiddenRange
import app.luma.core.model.MemoryHideMode
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryItem
import app.luma.core.model.MemoryNotification
import app.luma.core.model.MemoryPersonBlock
import app.luma.core.model.MemoryStory
import app.luma.core.model.MemorySuppression
import app.luma.core.model.MemorySurface
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import app.luma.core.model.PersonId
import app.luma.core.model.TimelineDay
import app.luma.core.model.UndoToken
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The memories engine. Metadata-first: dates, visibility, favourites, coordinates and consented
 * people groups are enough for every date- and place-led story; no ML pass is required for those.
 *
 * Work is checkpointed by a combined catalog stamp, policy revision and local day. Materialization
 * is cancellable and idempotent; the selection list is persisted, so [observeFeed] is a read of
 * small tables and never recomputes. Policy is applied through [passes] on every read path:
 * membership, cover, counts, title, export ([story]) and notification resolution.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CatalogMemoriesRepository(
    private val db: LumaDatabase,
    private val clock: Clock,
    private val zoneSource: ZoneSource,
    private val peopleConsent: PeopleConsentSource,
    private val perceptualHasher: PerceptualHasher,
    private val undo: UndoRegistry,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : MemoriesRepository {
    private val dao: MemoriesDao = db.memoriesDao()
    private val kv = db.searchDao()
    private val sources = db.sourceDao()
    private val materializeLock = Mutex()

    /** Emits on any change a reader should re-read; never carries a mutable list. */
    private val invalidation = MutableStateFlow(0L)

    private val rules = SelectionPolicy()

    // ---- observation ------------------------------------------------------------------------

    override fun observeFeed(): Flow<MemoriesFeed> =
        invalidation.mapLatest { loadFeed() }.flowOn(io).distinctUntilChanged()

    override fun observeStory(id: MemoryId): Flow<MemoryStory?> =
        invalidation.mapLatest { loadStory(id.value) }.flowOn(io).distinctUntilChanged()

    override fun observePolicy(): Flow<MemoriesPolicy> =
        invalidation.mapLatest { loadPolicy() }.flowOn(io).distinctUntilChanged()

    // ---- materialization --------------------------------------------------------------------

    override suspend fun materialize(): Outcome<MemoriesFeed> =
        withContext(io) { materializeLock.withLock { runMaterialize() } }

    private suspend fun runMaterialize(): Outcome<MemoriesFeed> = guarded {
        val now = clock.now()
        val ctx = context(now, withFeature = true)
        val existing = dao.selection(MemorySurface.Home.storageId())
        val checkpoint = readCheckpoint()
        // A cache that names no stories while live stories exist is stale, not an empty feed:
        // the persisted list must be rebuilt rather than reproduced.
        val staleEmpty =
            existing != null && parseIds(existing.storyIds).isEmpty() && dao.storyCount() > 0
        if (
            checkpoint != null &&
                checkpoint.first == ctx.snapshot &&
                checkpoint.second == ctx.feature &&
                existing?.snapshotRevision == ctx.snapshot &&
                !staleEmpty
        ) {
            invalidation.value = invalidation.value + 1
            return@guarded loadFeed(ctx)
        }
        val generator = MemoriesGenerator(dao, sources, kv, perceptualHasher) { consentGranted() }
        val generated = generator.generate(ctx.today, ctx.policy)
        val exposure = loadExposure(now, ctx.todayDay, ctx.zone)
        val selection =
            MemorySelection.select(
                candidates = generated.candidates,
                policy = ctx.policy,
                exposure = exposure,
                nowMillis = now,
                todayDay = ctx.todayDay,
            )
        logSelection(selection)
        persist(selection, ctx, now)
        writeCheckpoint(ctx.snapshot, ctx.feature)
        invalidation.value = invalidation.value + 1
        loadFeed(ctx)
    }

    /**
     * The reference grid logs when more than one memory claims a day. We keep the extra in the
     * debug reasons and log it at debug level; no personal text is logged.
     */
    private fun logSelection(selection: SelectionResult) {
        for (rejected in selection.rejected) {
            if (rejected.reason == MemoryReason.OnePerDay) {
                Log.d(
                    TAG,
                    "More than one memory for day ${rejected.candidate.windowStartDay}; " +
                        "extra memory dropped",
                )
            }
        }
    }

    private suspend fun persist(
        selection: SelectionResult,
        ctx: SnapshotContext,
        now: Long,
    ) {
        val selected = selection.selected
        val ids = selected.map { it.candidate.id }
        val state =
            when {
                ctx.policy.disabledTypes.containsAll(MemoryType.entries) -> MemoriesState.Disabled
                selected.isEmpty() -> MemoriesState.Empty
                else -> MemoriesState.Ready
            }
        db.withWriteTransaction {
            for (entry in selected) persistStory(entry, ctx, now)
            dao.putSelection(
                MemorySelectionCacheEntity(
                    surface = MemorySurface.Home.storageId(),
                    snapshotRevision = ctx.snapshot,
                    storyIds = ids.joinToString("\n"),
                    generatedAtMillis = now,
                    state = state.storageId(),
                )
            )
            dao.pruneSelection(MemorySurface.Home.storageId(), ctx.snapshot)
            // Expired stories are soft-deleted; originals and read state are untouched.
            dao.pruneStories(ctx.todayDay - STORY_RETENTION_DAYS, now)
            // Surface logs are telemetry for cooldowns/debug, not history worth keeping for years.
            dao.pruneSurfaceLog(now - SURFACE_LOG_RETENTION_DAYS * DAY_MS)
        }
    }

    private suspend fun persistStory(entry: Selected, ctx: SnapshotContext, now: Long) {
        val candidate = entry.candidate
        val existing = dao.story(candidate.id)
        val edited = existing?.userEditedFields ?: MemoryEditedFields.NONE
        val keepTitle = existing != null && edited and MemoryEditedFields.TITLE != 0
        val keepCover = existing != null && edited and MemoryEditedFields.COVER != 0
        val title = if (keepTitle) existing.title else candidate.title
        val titleSource =
            if (keepTitle) titleSourceOf(existing.titleSource) else candidate.titleSource
        val coverId = if (keepCover) existing.coverMediaId else candidate.coverId
        val coverPinned = if (keepCover) existing.coverPinned else false
        val coverMode = if (keepCover) coverModeOf(existing.coverMode) else candidate.coverMode
        val userHidden =
            existing?.isDeleted == true && edited and MemoryEditedFields.MEMBERSHIP != 0
        val entity =
            MemoryStoryEntity(
                id = candidate.id,
                type = candidate.type.storageId(),
                subtype = 0,
                windowStartDay = candidate.windowStartDay,
                windowEndDay = candidate.windowEndDay,
                windowKind = candidate.windowKind.storageId(),
                anchorYear = candidate.anchorYear,
                title = title,
                titleSource = titleSource.storageId(),
                subtitle = candidate.subtitle,
                rankingValue = entry.ranking,
                coverMediaId = coverId,
                coverMode = coverMode.storageId(),
                coverPinned = coverPinned,
                readStateKey = existing?.readStateKey ?: candidate.id,
                generationRevision =
                    (existing?.generationRevision ?: 0) + if (existing == null) 0 else 1,
                catalogRevision = ctx.stamp,
                policyRevision = ctx.policy.revision,
                modelRevision = 0,
                regenerationState = 0,
                userEditedFields = edited,
                detailJson = MemoryDetailCodec.encode(candidate.detail),
                isDeleted = userHidden,
                createdAtMillis = existing?.createdAtMillis ?: now,
                updatedAtMillis = now,
            )
        dao.upsertStories(listOf(entity))

        val membershipLocked =
            edited and (MemoryEditedFields.MEMBERSHIP or MemoryEditedFields.ORDER) != 0
        if (!membershipLocked) syncMembers(candidate, existing, now)

        if (candidate.subjects.isNotEmpty() || candidate.type == MemoryType.PersonOverYears) {
            dao.deleteSubjects(candidate.id)
            if (candidate.subjects.isNotEmpty()) {
                dao.insertSubjects(
                    candidate.subjects.map {
                        MemorySubjectEntity(candidate.id, it, role = 0)
                    }
                )
            }
        }
    }

    /**
     * Membership sync that never renumbers survivors. Items discovered later append after the
     * current maximum rank; user-removed rows stay as [ItemRoles.EXCLUDED] so a future regeneration
     * cannot silently re-add them.
     */
    private suspend fun syncMembers(candidate: Candidate, existing: MemoryStoryEntity?, now: Long) {
        val old = dao.itemEntities(candidate.id).associateBy { it.mediaId }
        val wanted = candidate.items.map { it.mediaId }.toSet()
        var next = (old.values.maxOfOrNull { it.position } ?: -RANK_STEP) + RANK_STEP
        val inserts = ArrayList<MemoryItemEntity>(candidate.items.size)
        for ((index, item) in candidate.items.withIndex()) {
            val previous = old[item.mediaId]
            when {
                previous == null ->
                    inserts +=
                        MemoryItemEntity(
                                storyId = candidate.id,
                                mediaId = item.mediaId,
                                position =
                                    if (existing == null) index.toLong() * RANK_STEP else next,
                                role = ItemRoles.NORMAL,
                                durationMillis =
                                    item.durationMillis.takeIf { it > 0 } ?: DEFAULT_DURATION_MS,
                                addedAtMillis = now,
                            )
                            .also { if (existing != null) next += RANK_STEP }
                previous.role == ItemRoles.EXCLUDED -> Unit // user removal wins
            }
        }
        if (inserts.isNotEmpty()) dao.insertItems(inserts)
        for (previous in old.values) {
            if (previous.mediaId !in wanted && previous.role != ItemRoles.EXCLUDED) {
                dao.deleteItem(candidate.id, previous.mediaId)
            }
        }
    }

    // ---- reads ------------------------------------------------------------------------------

    private suspend fun loadFeed(ctx: SnapshotContext? = null): MemoriesFeed {
        val context = ctx ?: context(clock.now())
        val selection = dao.selection(MemorySurface.Home.storageId())
        if (selection == null || selection.snapshotRevision != context.snapshot) {
            return MemoriesFeed(
                state = MemoriesState.NotReady,
                cards = emptyList(),
                snapshotRevision = context.snapshot,
                policyRevision = context.policy.revision,
                generatedAtMillis = 0,
                todayDay = context.todayDay,
            )
        }
        val ids = parseIds(selection.storyIds)
        val stored = if (ids.isEmpty()) emptyList() else dao.stories(ids)
        val byId = stored.associateBy { it.id }
        val ordered = ids.mapNotNull { byId[it] }
        if (ordered.isEmpty()) {
            return MemoriesFeed(
                state = memoriesStateOf(selection.state),
                cards = emptyList(),
                snapshotRevision = context.snapshot,
                policyRevision = context.policy.revision,
                generatedAtMillis = selection.generatedAtMillis,
                todayDay = context.todayDay,
            )
        }
        val members = dao.members(ordered.map { it.id }).groupBy { it.storyId }
        val subjects = dao.subjectsFor(ordered.map { it.id }).groupBy { it.storyId }
        val reads = dao.readItemsFor(ordered.map { it.id }).groupBy { it.storyId }
        val states = dao.storyStates(ordered.map { it.id }).associateBy { it.storyId }
        val cards = ordered.mapNotNull { entity ->
            val state = states[entity.id]
            if (state?.dismissedAtMillis != null) {
                val type = memoryTypeOf(entity.type) ?: return@mapNotNull null
                val age = context.nowMillis - state.dismissedAtMillis!!
                if (age < rules.dismissal(type)) return@mapNotNull null
            }
            buildStory(
                    entity = entity,
                    members = members[entity.id].orEmpty(),
                    subjects = subjects[entity.id].orEmpty(),
                    reads = reads[entity.id].orEmpty(),
                    state = state,
                    policy = context.policy,
                )
                ?.story
                ?.card
        }
        val state =
            when {
                context.policy.disabledTypes.containsAll(MemoryType.entries) ->
                    MemoriesState.Disabled
                cards.isEmpty() -> MemoriesState.Empty
                else -> MemoriesState.Ready
            }
        return MemoriesFeed(
            state = state,
            cards = cards,
            snapshotRevision = context.snapshot,
            policyRevision = context.policy.revision,
            generatedAtMillis = selection.generatedAtMillis,
            todayDay = context.todayDay,
        )
    }

    private suspend fun loadStory(id: String): MemoryStory? {
        val entity = dao.story(id) ?: return null
        if (entity.isDeleted) return null
        val policy = loadPolicy()
        return buildStory(
                entity = entity,
                members = dao.members(listOf(id)),
                subjects = dao.subjectsFor(listOf(id)),
                reads = dao.readItemsFor(listOf(id)),
                state = dao.storyState(id),
                policy = policy,
            )
            ?.story
    }

    override suspend fun story(id: MemoryId): MemoryStory? = withContext(io) { loadStory(id.value) }

    /**
     * One place that applies policy. Returns null when the story itself must disappear (disabled
     * type, no passing member, or a person story whose subjects are all blocked).
     */
    private fun buildStory(
        entity: MemoryStoryEntity,
        members: List<MemoryMemberRow>,
        subjects: List<MemorySubjectEntity>,
        reads: List<MemoryReadItemEntity>,
        state: MemoryStoryStateEntity?,
        policy: MemoriesPolicy,
    ): BuiltStory? {
        if (entity.isDeleted) return null
        val detail = MemoryDetailCodec.decode(entity.detailJson)
        val geoKey = detail?.geo?.key
        val geoNameKey = detail?.geo?.placeName?.let { MemoryGeoMath.nameKey(it) }
        if (geoKey != null && geoKey in policy.blockedPlaces) return null
        if (geoNameKey != null && geoNameKey in policy.blockedPlaces) return null
        val type = memoryTypeOf(entity.type) ?: return null
        if (!policy.isTypeEnabled(type)) return null
        val seen = HashMap<Long, Long>(reads.size)
        for (read in reads) seen[read.mediaId] = read.itemRevision
        val visibleSubjects =
            subjects
                .map { it.personId }
                .filter { policy.blockFor(PersonId(it)) != MemoryHideMode.Block }
        if (type == MemoryType.PersonOverYears && visibleSubjects.isEmpty()) return null

        val visible =
            members
                .asSequence()
                .filter { it.role != ItemRoles.EXCLUDED }
                .filter { passes(it, policy) }
                .map { row ->
                    MemoryItem(
                        mediaId = MediaId(row.mediaId),
                        rank = row.position,
                        uri = row.uri,
                        kind = if (row.kind == 1) MediaKind.Video else MediaKind.Image,
                        revision = row.revision,
                        orientationDegrees = row.orientationDegrees,
                        durationMillis = row.durationMillis,
                        day = row.dayTaken,
                        capturedAtMillis = row.sortTakenMillis,
                        isSeen = seen[row.mediaId] == row.revision,
                    )
                }
                .sortedBy { it.rank }
                .toList()
        if (visible.isEmpty()) return null
        if (visible.size < rules.minimum(type)) return null

        val furthest = state?.furthestRank ?: -1
        val resume = visible.firstOrNull { it.rank > furthest }
        val approximate = entity.windowKind == MemoryWindowKind.NearbyDay.storageId()
        val title =
            if (
                entity.titleSource == MemoryTitleSource.Person.storageId() &&
                    subjects.any { policy.blockFor(PersonId(it.personId)) == MemoryHideMode.Block }
            ) {
                "People over the years"
            } else {
                entity.title
            }
        val cover = resolveCover(entity, visible, members, policy)
        val coverRow = cover?.let { id -> members.firstOrNull { it.mediaId == id.value } }
        val years = visible.map { MemoryWindows.dateOf(it.day).year }.distinct().sortedDescending()
        val card =
            MemoryCard(
                id = MemoryId(entity.id),
                type = type,
                windowKind = windowKindOf(entity.windowKind),
                windowStartDay = entity.windowStartDay,
                windowEndDay = entity.windowEndDay,
                anchorYear = entity.anchorYear,
                title = title,
                titleSource = titleSourceOf(entity.titleSource),
                subtitle = subtitleFor(entity, type, visible, approximate),
                ranking = entity.rankingValue,
                coverMediaId = cover,
                coverUri = coverRow?.uri,
                coverRevision = coverRow?.revision ?: 0,
                coverRotationDegrees = coverRow?.orientationDegrees ?: 0,
                coverMode = coverModeOf(entity.coverMode),
                itemCount = visible.size,
                seenCount = visible.count { it.isSeen },
                resumeMediaId = resume?.mediaId,
                resumeRank = resume?.rank,
                furthestRank = furthest,
                approximateDate = approximate,
                isDismissed = state?.dismissedAtMillis != null,
                subjects = visibleSubjects.map(::PersonId),
                geo = detail?.geo,
                stats = detail?.stats,
                theme = detail?.theme,
                totalItemCount = detail?.totalItems,
                years = years,
            )
        return BuiltStory(
            story =
                MemoryStory(
                    card = card,
                    items = visible,
                    readStateKey = entity.readStateKey,
                    generationRevision = entity.generationRevision,
                    catalogRevision = entity.catalogRevision,
                    policyRevision = entity.policyRevision,
                    modelRevision = entity.modelRevision,
                    userEditedFields = entity.userEditedFields,
                ),
            hiddenByDate =
                members.any {
                    it.hiddenByRef || it.hiddenByRange || policy.hidesDay(it.dayTaken)
                },
        )
    }

    private fun passes(row: MemoryMemberRow, policy: MemoriesPolicy): Boolean =
        row.accessible == 1 &&
            row.hidden == 0 &&
            !row.hiddenByRef &&
            !row.hiddenByRange &&
            !policy.hidesDay(row.dayTaken)

    /**
     * Cover precedence: a pinned override that still passes the gate, else the best passing member.
     * A suppressed override falls back; it never removes the story.
     */
    private fun resolveCover(
        entity: MemoryStoryEntity,
        visible: List<MemoryItem>,
        members: List<MemoryMemberRow>,
        policy: MemoriesPolicy,
    ): MediaId? {
        if (entity.coverPinned && entity.coverMediaId != null) {
            val member = members.firstOrNull { it.mediaId == entity.coverMediaId }
            if (member != null && passes(member, policy) && member.role != ItemRoles.EXCLUDED) {
                return MediaId(member.mediaId)
            }
        }
        if (!entity.coverPinned && entity.coverMediaId != null) {
            val member = members.firstOrNull { it.mediaId == entity.coverMediaId }
            if (member != null && passes(member, policy) && member.role != ItemRoles.EXCLUDED) {
                return MediaId(member.mediaId)
            }
        }
        val best =
            visible.maxWithOrNull(
                compareBy<MemoryItem> { item ->
                        val row = members.firstOrNull { it.mediaId == item.mediaId.value }
                        val pixels = (row?.widthPx ?: 0).toLong() * (row?.heightPx ?: 0).toLong()
                        pixels + if (row?.favorite == true) 1_000_000 else 0
                    }
                    .thenBy { it.capturedAtMillis }
                    .thenBy { it.mediaId.value }
            )
        return best?.mediaId
    }

    /** Subtitles are computed from *post-policy* items so a count can never be stale. */
    private fun subtitleFor(
        entity: MemoryStoryEntity,
        type: MemoryType,
        items: List<MemoryItem>,
        approximate: Boolean,
    ): String {
        val count = MemoryWindows.itemCountLabel(items.size)
        return when (type) {
            MemoryType.OnThisDay -> {
                val leap = isLeapDay(entity.windowStartDay)
                val base =
                    if (approximate && leap) "Around 29 February"
                    else MemoryWindows.yearLabel(items.map { it.day })
                if (base.isEmpty()) count else "$base · $count"
            }
            MemoryType.RecentWeek ->
                "${MemoryWindows.weekLabel(entity.windowStartDay, entity.windowEndDay)} · $count"
            MemoryType.RecentMonth -> {
                val days = items.map { it.day }.distinct().size
                "$count · " + if (days == 1) "1 day" else "$days days"
            }
            MemoryType.PersonOverYears -> {
                val years = items.map { MemoryWindows.dateOf(it.day).year }.distinct().sorted()
                if (years.size >= 2) "${years.first()}–${years.last()} · $count" else count
            }
            MemoryType.Trip ->
                "${MemoryWindows.weekLabel(entity.windowStartDay, entity.windowEndDay)} · $count"
            MemoryType.Place,
            MemoryType.Themed -> {
                val years = MemoryWindows.yearLabel(items.map { it.day })
                if (years.isEmpty()) count else "$years · $count"
            }
            MemoryType.SimilarShots -> "${MemoryWindows.shortDate(entity.windowStartDay)} · $count"
            MemoryType.AnnualRecap -> {
                val days = items.map { it.day }.distinct().size
                entity.subtitle ?: ("$count · " + if (days == 1) "1 day" else "$days days")
            }
        }
    }

    private fun isLeapDay(day: Int): Boolean {
        val date = MemoryWindows.dateOf(day)
        return date.monthValue == 2 && date.dayOfMonth == 29
    }

    // ---- policy -----------------------------------------------------------------------------

    private suspend fun loadPolicy(): MemoriesPolicy {
        val ranges =
            dao.hiddenRanges().map {
                MemoryHiddenRange(it.id, it.startDay, it.endDay, it.createdAtMillis)
            }
        val disabled =
            dao.typePrefs().filterNot { it.enabled }.mapNotNull { memoryTypeOf(it.type) }.toSet()
        val blocks =
            dao.personBlocks().map {
                MemoryPersonBlock(PersonId(it.personId), hideModeOf(it.mode))
            }
        val blockedPlaces = dao.placeBlocks().map { it.placeKey }.toSet()
        return MemoriesPolicy(
            hiddenRanges = ranges,
            disabledTypes = disabled,
            personBlocks = blocks,
            blockedPlaces = blockedPlaces,
            revision = kv.kv(POLICY_REVISION_KEY)?.toLongOrNull() ?: 0,
        )
    }

    private suspend fun bumpPolicy() {
        val next = (kv.kv(POLICY_REVISION_KEY)?.toLongOrNull() ?: 0) + 1
        kv.putKv(KvEntity(POLICY_REVISION_KEY, next.toString()))
        clearCheckpoint()
    }

    override suspend fun hideDateRange(startDay: Int, endDay: Int): Outcome<Long> =
        withContext(io) {
            if (
                startDay > endDay ||
                    startDay == TimelineDay.UNDATED ||
                    endDay == TimelineDay.UNDATED
            ) {
                return@withContext Outcome.Failure(LumaError.Io("invalid hidden-date range"))
            }
            guarded {
                val now = clock.now()
                val id = db.withWriteTransaction {
                    val id =
                        dao.insertHiddenRange(
                            MemoryHiddenRangeEntity(
                                startDay = startDay,
                                endDay = endDay,
                                source = 0,
                                createdAtMillis = now,
                            )
                        )
                    // Materialize the relation for known media in the range; the gate also
                    // checks the range itself, so later imports are covered without a ref.
                    dao.bindHiddenRange(id, startDay, endDay)
                    id
                }
                bumpPolicy()
                id
            }
                .also { if (it is Outcome.Success<*>) refreshAfterPolicy() }
        }

    override suspend fun unhideDateRange(id: Long): Outcome<Unit> =
        withContext(io) {
            val exists = dao.hiddenRanges().any { it.id == id }
            if (!exists) return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                db.withWriteTransaction {
                    dao.unbindHiddenRange(id)
                    dao.deleteHiddenRange(id)
                }
                bumpPolicy()
            }
                .also { if (it is Outcome.Success<*>) refreshAfterPolicy() }
        }

    override suspend fun setTypeEnabled(type: MemoryType, enabled: Boolean): Outcome<Unit> =
        withContext(io) {
            guarded {
                dao.putTypePref(MemoryTypePrefEntity(type.storageId(), enabled))
                bumpPolicy()
            }
                .also { if (it is Outcome.Success<*>) refreshAfterPolicy() }
        }

    override suspend fun setPersonBlocked(
        personId: PersonId,
        mode: MemoryHideMode?,
    ): Outcome<Unit> =
        withContext(io) {
            guarded {
                if (mode == null) {
                    dao.deletePersonBlock(personId.value)
                } else {
                    dao.putPersonBlock(MemoryPersonBlockEntity(personId.value, mode.storageId()))
                }
                bumpPolicy()
            }
                .also { if (it is Outcome.Success<*>) refreshAfterPolicy() }
        }

    override suspend fun setPlaceBlocked(placeKey: String, blocked: Boolean): Outcome<Unit> =
        withContext(io) {
            if (placeKey.isBlank()) {
                return@withContext Outcome.Failure(LumaError.Io("placeKey is required"))
            }
            guarded {
                if (blocked) {
                    dao.putPlaceBlock(MemoryPlaceBlockEntity(placeKey, clock.now()))
                } else {
                    dao.deletePlaceBlock(placeKey)
                }
                bumpPolicy()
            }
                .also { if (it is Outcome.Success<*>) refreshAfterPolicy() }
        }

    private suspend fun refreshAfterPolicy() {
        invalidation.value = invalidation.value + 1
        withContext(io) { materializeLock.withLock { runMaterialize() } }
    }

    // ---- read state and surfaces ------------------------------------------------------------

    override suspend fun markSeen(storyId: MemoryId, mediaId: MediaId): Outcome<Unit> =
        withContext(io) {
            val rank = dao.itemRank(storyId.value, mediaId.value)
            val revision =
                dao.members(listOf(storyId.value))
                    .firstOrNull { it.mediaId == mediaId.value }
                    ?.revision
            if (rank == null || revision == null) {
                return@withContext Outcome.Failure(LumaError.NotFound)
            }
            guarded {
                val now = clock.now()
                db.withWriteTransaction {
                    dao.upsertReadItems(
                        listOf(MemoryReadItemEntity(storyId.value, mediaId.value, now, revision))
                    )
                    dao.markFurthestRank(storyId.value, rank, now)
                }
                invalidation.value = invalidation.value + 1
                Unit
            }
        }

    override suspend fun recordImpression(storyId: MemoryId): Outcome<Unit> =
        withContext(io) {
            guarded {
                val now = clock.now()
                dao.recordImpression(storyId.value, now)
                dao.insertSurfaceLog(
                    MemorySurfaceLogEntity(
                        storyId = storyId.value,
                        surface = MemorySurface.Home.storageId(),
                        shownAtMillis = now,
                        reasonCode = MemoryReason.Selected.code,
                    )
                )
                // Same-day impressions never change today's selection, so the checkpoint stays
                // valid. The snapshot includes the local day, so tomorrow's open rematerializes.
                invalidation.value = invalidation.value + 1
                Unit
            }
        }

    override suspend fun dismiss(storyId: MemoryId): Outcome<Unit> =
        withContext(io) {
            guarded {
                dao.dismissStory(storyId.value, clock.now())
                clearCheckpoint()
                invalidation.value = invalidation.value + 1
                Unit
            }
        }

    override suspend fun restore(storyId: MemoryId): Outcome<Unit> =
        withContext(io) {
            guarded {
                dao.restoreStory(storyId.value)
                clearCheckpoint()
                invalidation.value = invalidation.value + 1
                Unit
            }
        }

    override suspend fun clearSeen(): Outcome<Unit> =
        withContext(io) {
            guarded {
                db.withWriteTransaction {
                    dao.clearReadItems()
                    dao.clearStoryProgress()
                }
                invalidation.value = invalidation.value + 1
                Unit
            }
        }

    // ---- edits ------------------------------------------------------------------------------

    override suspend fun setCover(storyId: MemoryId, cover: MediaId?): Outcome<UndoToken> =
        withContext(io) {
            val entity =
                dao.story(storyId.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            if (cover != null && dao.itemRank(storyId.value, cover.value) == null) {
                return@withContext Outcome.Failure(LumaError.NotFound)
            }
            guarded {
                val old = entity
                val next =
                    entity.copy(
                        coverMediaId = cover?.value,
                        coverPinned = cover != null,
                        coverMode = MemoryCoverMode.Whole.storageId(),
                        userEditedFields =
                            if (cover == null) {
                                entity.userEditedFields and MemoryEditedFields.COVER.inv()
                            } else {
                                entity.userEditedFields or MemoryEditedFields.COVER
                            },
                        updatedAtMillis = clock.now(),
                    )
                dao.upsertStories(listOf(next))
                val token =
                    undo.register(OWNER) {
                        db.withWriteTransaction { dao.upsertStories(listOf(old)) }
                    }
                invalidation.value = invalidation.value + 1
                token
            }
        }

    override suspend fun setTitle(storyId: MemoryId, title: String?): Outcome<UndoToken> =
        withContext(io) {
            val entity =
                dao.story(storyId.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val old = entity
                val trimmed = title?.trim()?.takeIf { it.isNotEmpty() }
                val restored =
                    if (trimmed == null) generatedTitle(entity)
                    else trimmed to MemoryTitleSource.User
                val next =
                    entity.copy(
                        title = restored.first,
                        titleSource = restored.second.storageId(),
                        userEditedFields =
                            if (trimmed == null) {
                                entity.userEditedFields and MemoryEditedFields.TITLE.inv()
                            } else {
                                entity.userEditedFields or MemoryEditedFields.TITLE
                            },
                        updatedAtMillis = clock.now(),
                    )
                dao.upsertStories(listOf(next))
                val token =
                    undo.register(OWNER) {
                        db.withWriteTransaction { dao.upsertStories(listOf(old)) }
                    }
                invalidation.value = invalidation.value + 1
                token
            }
        }

    /**
     * The title regeneration on "clear" is local, not a full materialization: a story the reader
     * just saw must not disappear because its selection cooldown is now active.
     */
    private suspend fun generatedTitle(entity: MemoryStoryEntity): Pair<String, MemoryTitleSource> {
        val type =
            memoryTypeOf(entity.type) ?: return entity.title to titleSourceOf(entity.titleSource)
        return when (type) {
            MemoryType.OnThisDay ->
                (if (windowKindOf(entity.windowKind) == MemoryWindowKind.NearbyDay) "Near this day"
                else "On this day") to MemoryTitleSource.Date
            MemoryType.RecentWeek -> "This week" to MemoryTitleSource.Date
            MemoryType.RecentMonth -> {
                val month = YearMonth.from(MemoryWindows.dateOf(entity.windowStartDay))
                val toDate = entity.windowEndDay < month.atEndOfMonth().toEpochDay().toInt()
                (if (toDate) MemoryWindows.monthToDateLabel(month)
                else MemoryWindows.monthLabel(month)) to MemoryTitleSource.Date
            }
            MemoryType.PersonOverYears -> {
                val personId = dao.subjectsFor(listOf(entity.id)).firstOrNull()?.personId
                val name =
                    personId
                        ?.let { db.peopleDao().person(it)?.name }
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                (name ?: entity.title) to MemoryTitleSource.Person
            }
            MemoryType.AnnualRecap -> {
                val year = entity.anchorYear ?: MemoryWindows.dateOf(entity.windowStartDay).year
                val complete =
                    entity.windowEndDay >= LocalDate.of(year, 12, 31).toEpochDay().toInt()
                (if (complete) "$year, in review" else "$year so far") to MemoryTitleSource.Date
            }
            MemoryType.Trip -> {
                val geo = MemoryDetailCodec.decode(entity.detailJson)?.geo
                val range = MemoryWindows.weekLabel(entity.windowStartDay, entity.windowEndDay)
                val name = geo?.placeName
                (if (name != null) "$name, $range" else "Trip") to
                    if (name != null) MemoryTitleSource.Place else MemoryTitleSource.Fallback
            }
            MemoryType.Place -> {
                val geo = MemoryDetailCodec.decode(entity.detailJson)?.geo
                val name = geo?.placeName
                (name ?: "Place") to
                    if (name != null) MemoryTitleSource.Place else MemoryTitleSource.Fallback
            }
            MemoryType.SimilarShots -> "Similar shots" to MemoryTitleSource.Fallback
            MemoryType.Themed -> {
                val theme = MemoryDetailCodec.decode(entity.detailJson)?.theme
                val years =
                    entity.subtitle?.substringBefore(" · ")
                        ?: MemoryWindows.yearLabel(
                            listOf(entity.windowStartDay, entity.windowEndDay)
                        )
                val label =
                    if (theme != null && theme.confidence >= 0.55f) theme.label
                    else "Photos from $years"
                label to
                    if (theme != null && theme.confidence >= 0.55f) MemoryTitleSource.Theme
                    else MemoryTitleSource.Fallback
            }
        }
    }

    override suspend fun removeItem(storyId: MemoryId, mediaId: MediaId): Outcome<UndoToken> =
        withContext(io) {
            val entity =
                dao.story(storyId.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            val item =
                dao.itemEntities(storyId.value).firstOrNull { it.mediaId == mediaId.value }
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val oldRole = item.role
                db.withWriteTransaction {
                    dao.setItemRole(storyId.value, mediaId.value, ItemRoles.EXCLUDED)
                    dao.upsertStories(
                        listOf(
                            entity.copy(
                                userEditedFields =
                                    entity.userEditedFields or MemoryEditedFields.MEMBERSHIP,
                                updatedAtMillis = clock.now(),
                            )
                        )
                    )
                }
                val token =
                    undo.register(OWNER) {
                        db.withWriteTransaction {
                            dao.setItemRole(storyId.value, mediaId.value, oldRole)
                            dao.upsertStories(listOf(entity))
                        }
                    }
                invalidation.value = invalidation.value + 1
                token
            }
        }

    override suspend fun unstack(storyId: MemoryId): Outcome<UndoToken> =
        withContext(io) {
            val entity =
                dao.story(storyId.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val next =
                    entity.copy(
                        isDeleted = true,
                        userEditedFields = entity.userEditedFields or MemoryEditedFields.MEMBERSHIP,
                        updatedAtMillis = clock.now(),
                    )
                dao.upsertStories(listOf(next))
                val token =
                    undo.register(OWNER) {
                        db.withWriteTransaction { dao.upsertStories(listOf(entity)) }
                    }
                invalidation.value = invalidation.value + 1
                token
            }
        }

    override suspend fun undo(token: UndoToken): Outcome<Unit> =
        withContext(io) {
            val result = undo.undo(OWNER, token)
            invalidation.value = invalidation.value + 1
            result
        }

    // ---- notification / deep link -----------------------------------------------------------

    override suspend fun resolveNotification(storyId: MemoryId): MemoryNotification =
        withContext(io) {
            val now = clock.now()
            val ctx = context(now)
            val entity = dao.story(storyId.value) ?: return@withContext MemoryNotification.NotFound
            if (entity.isDeleted) return@withContext MemoryNotification.Expired
            val type = memoryTypeOf(entity.type) ?: return@withContext MemoryNotification.NotFound
            if (!ctx.policy.isTypeEnabled(type)) {
                return@withContext MemoryNotification.Suppressed(MemorySuppression.TypeDisabled)
            }
            val detail = MemoryDetailCodec.decode(entity.detailJson)
            val placeKey = detail?.geo?.key
            val placeNameKey = detail?.geo?.placeName?.let { MemoryGeoMath.nameKey(it) }
            if (
                (placeKey != null && placeKey in ctx.policy.blockedPlaces) ||
                    (placeNameKey != null && placeNameKey in ctx.policy.blockedPlaces)
            ) {
                return@withContext MemoryNotification.Suppressed(MemorySuppression.PlaceBlocked)
            }
            val state = dao.storyState(storyId.value)
            if (
                state?.dismissedAtMillis != null &&
                    now - state.dismissedAtMillis!! < rules.dismissal(type)
            ) {
                return@withContext MemoryNotification.Suppressed(MemorySuppression.Dismissed)
            }
            val built =
                buildStory(
                    entity = entity,
                    members = dao.members(listOf(storyId.value)),
                    subjects = dao.subjectsFor(listOf(storyId.value)),
                    reads = dao.readItemsFor(listOf(storyId.value)),
                    state = state,
                    policy = ctx.policy,
                )
            if (built == null) {
                val raw = dao.members(listOf(storyId.value))
                val reason =
                    if (
                        raw.isNotEmpty() &&
                            raw.all {
                                it.hiddenByRef ||
                                    it.hiddenByRange ||
                                    ctx.policy.hidesDay(it.dayTaken)
                            }
                    ) {
                        MemorySuppression.DateHidden
                    } else {
                        MemorySuppression.EmptyAfterPolicy
                    }
                return@withContext MemoryNotification.Suppressed(reason)
            }
            val ttl = notificationTtlDays(type)
            if (ctx.todayDay - entity.windowEndDay > ttl) {
                return@withContext MemoryNotification.Expired
            }
            MemoryNotification.Ready(
                card = built.story.card,
                neutralTitle =
                    MemoryWindows.neutralNotificationTitle(
                        type,
                        built.story.items.map { it.day },
                    ),
                items = built.story.items,
            )
        }

    private fun notificationTtlDays(type: MemoryType): Int =
        when (type) {
            MemoryType.OnThisDay -> 2
            MemoryType.RecentWeek -> 2
            MemoryType.RecentMonth -> 3
            MemoryType.PersonOverYears -> 14
            MemoryType.Trip,
            MemoryType.Place,
            MemoryType.SimilarShots -> 14
            MemoryType.AnnualRecap -> 45
            MemoryType.Themed -> 14
        }

    // ---- debug ------------------------------------------------------------------------------

    override suspend fun dump(): MemoryDebugDump =
        withContext(io) {
            val now = clock.now()
            val ctx = context(now)
            val feed = loadFeed(ctx)
            val generated =
                MemoriesGenerator(dao, sources, kv, perceptualHasher) { consentGranted() }
                    .generate(ctx.today, ctx.policy)
            val selection =
                MemorySelection.select(
                    generated.candidates,
                    ctx.policy,
                    loadExposure(now, ctx.todayDay, ctx.zone),
                    now,
                    ctx.todayDay,
                )
            val reasons = HashMap<String, MutableList<String>>()
            selection.selected.forEach {
                reasons.getOrPut(it.candidate.id) { mutableListOf() }.add("in-feed")
            }
            selection.rejected.forEach {
                reasons.getOrPut(it.candidate.id) { mutableListOf() }.add(it.reason.name)
            }
            val stored = dao.recentStories(DUMP_STORY_LIMIT)
            val ids = stored.map { it.id }
            val members = if (ids.isEmpty()) emptyMap() else dao.members(ids).groupBy { it.storyId }
            val reads =
                if (ids.isEmpty()) emptyMap() else dao.readItemsFor(ids).groupBy { it.storyId }
            val feedIds = feed.cards.map { it.id.value }.toSet()
            val details = ArrayList<MemoryDebugStory>()
            val candidateIds = HashSet<String>()
            for (candidate in generated.candidates) {
                candidateIds += candidate.id
                details +=
                    MemoryDebugStory(
                        id = MemoryId(candidate.id),
                        type = candidate.type,
                        windowStartDay = candidate.windowStartDay,
                        windowEndDay = candidate.windowEndDay,
                        ranking = candidate.ranking,
                        itemCount = candidate.items.size,
                        seenCount = 0,
                        approximateDate = candidate.approximateDate,
                        reasons =
                            reasons[candidate.id].orEmpty().ifEmpty {
                                listOf("candidate")
                            },
                    )
            }
            for (entity in stored) {
                if (entity.id in candidateIds) continue
                val type = memoryTypeOf(entity.type) ?: continue
                val visible =
                    members[entity.id].orEmpty().filter {
                        it.role != ItemRoles.EXCLUDED && passes(it, ctx.policy)
                    }
                val seen =
                    reads[entity.id].orEmpty().count { read ->
                        visible.any {
                            it.mediaId == read.mediaId && it.revision == read.itemRevision
                        }
                    }
                val why = ArrayList<String>()
                if (entity.id in feedIds) why += "in-feed"
                why += reasons[entity.id].orEmpty().ifEmpty { listOf("stored-only") }
                details +=
                    MemoryDebugStory(
                        id = MemoryId(entity.id),
                        type = type,
                        windowStartDay = entity.windowStartDay,
                        windowEndDay = entity.windowEndDay,
                        ranking = entity.rankingValue,
                        itemCount = visible.size,
                        seenCount = seen,
                        approximateDate =
                            entity.windowKind == MemoryWindowKind.NearbyDay.storageId(),
                        reasons = why.distinct(),
                    )
            }
            val buckets =
                dao.buckets(DUMP_BUCKET_LIMIT).map {
                    MemoryBucketCount(it.kind, it.day, it.count)
                }
            val coverage =
                "visible=${dao.hasVisibleMedia()} " +
                    "eligibleBuckets=${dao.bucketTotal(1)} stories=${dao.storyCount()} " +
                    "zone=${zoneSource.current().id} ${generated.notes.joinToString(" ")}"
            MemoryDebugDump(
                generatedAtMillis = now,
                todayDay = ctx.todayDay,
                catalogRevision = ctx.stamp,
                policyRevision = ctx.policy.revision,
                state = feed.state,
                feed = feed.cards,
                stories = details,
                policy = ctx.policy,
                buckets = buckets,
                coverage = coverage,
            )
        }

    // ---- helpers ----------------------------------------------------------------------------

    private data class SnapshotContext(
        val nowMillis: Long,
        val today: LocalDate,
        val todayDay: Int,
        val zone: ZoneId,
        val stamp: Long,
        val feature: Long,
        val policy: MemoriesPolicy,
        val snapshot: Long,
    )

    private data class BuiltStory(val story: MemoryStory, val hiddenByDate: Boolean)

    private suspend fun context(
        now: Long,
        withFeature: Boolean = false,
    ): SnapshotContext {
        val zone = zoneSource.current()
        val today = MemoryWindows.today(now, zone)
        val stamp = dao.catalogStamp()
        val feature = if (withFeature) dao.featureStamp() else 0L
        val policy = loadPolicy()
        val todayDay = MemoryWindows.dayOf(today)
        return SnapshotContext(
            nowMillis = now,
            today = today,
            todayDay = todayDay,
            zone = zone,
            stamp = stamp,
            feature = feature,
            policy = policy,
            snapshot =
                snapshotRevision(
                    catalog = stamp,
                    people = dao.peopleStamp(),
                    policy = policy.revision,
                    todayDay = todayDay,
                    consent = consentGranted(),
                ),
        )
    }

    private fun snapshotRevision(
        catalog: Long,
        people: Long,
        policy: Long,
        todayDay: Int,
        consent: Boolean,
    ): Long =
        (catalog and 0x0FFF_FFFF_FFFF_FFFFL) * 1_000_003L +
            (people and 0xFFFF) * 1_000_033L +
            (policy and 0xFFFF) * 65_537L +
            todayDay +
            if (consent) 0x1000_0000L else 0L

    private fun parseIds(value: String): List<String> {
        if (value.isEmpty()) return emptyList()
        // Older caches used commas; no comma-bearing story ids existed before v6.
        val separator = if ('\n' in value) '\n' else ','
        return value.split(separator).filter { it.isNotEmpty() }
    }

    private suspend fun consentGranted(): Boolean =
        try {
            peopleConsent.granted()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            // A settings read failure must not make the feed unavailable; person stories simply
            // wait.
            false
        }

    /**
     * Exposure is expressed in **local days**. A same-day impression is evidence that the card is
     * on the current surface, not that it should cool; only impressions from earlier local days
     * feed cooldowns and the media/person/place/theme caps. Dismissals keep their full window.
     */
    private suspend fun loadExposure(now: Long, todayDay: Int, zone: ZoneId): Exposure {
        val since = now - rules.rollingWindowMs
        val todayStart = MemoryWindows.startOfDayMillis(todayDay, zone)
        // Dismissals can outlive the rolling week; keep their full window so a 30-day person
        // dismissal is not forgotten on day eight.
        val statesSince = now - maxOf(rules.rollingWindowMs, rules.maxDismissalMs)
        val recent = dao.recentStates(statesSince)
        val ids = recent.map { it.storyId }
        val cappedIds = HashSet<String>()
        for (row in recent) {
            val at = row.lastImpressionAtMillis ?: continue
            if (at >= since && at < todayStart) cappedIds += row.storyId
        }
        val types = HashMap<String, MemoryType>()
        val impressionDayByType = HashMap<MemoryType, Int>()
        val impressionDayByStory = HashMap<String, Int>()
        val placeCounts = HashMap<String, Int>()
        val themeCounts = HashMap<String, Int>()
        if (ids.isNotEmpty()) {
            for (chunk in ids.chunked(800)) {
                for (story in dao.stories(chunk)) {
                    memoryTypeOf(story.type)?.let { types[story.id] = it }
                    if (story.id in cappedIds) {
                        val detail = MemoryDetailCodec.decode(story.detailJson)
                        detail?.geo?.key?.let { placeCounts[it] = (placeCounts[it] ?: 0) + 1 }
                        detail?.theme?.id?.let { themeCounts[it] = (themeCounts[it] ?: 0) + 1 }
                    }
                }
            }
        }
        for (row in recent) {
            val at = row.lastImpressionAtMillis ?: continue
            val day = MemoryWindows.dayAt(at, zone)
            impressionDayByStory[row.storyId] = day
            val type = types[row.storyId] ?: continue
            impressionDayByType[type] = maxOf(impressionDayByType[type] ?: Int.MIN_VALUE, day)
        }
        val dismissed =
            recent
                .mapNotNull { row ->
                    row.dismissedAtMillis?.let { row.storyId to it }
                }
                .toMap()
        val mediaCounts =
            dao.mediaCardCounts(since, todayStart).associate { it.entityKey to it.count }
        val personCounts =
            dao.personStoryCounts(since, todayStart).associate { it.entityKey to it.count }
        return Exposure(
            lastImpressionDayByType = impressionDayByType,
            lastImpressionDayByStory = impressionDayByStory,
            dismissedByStory = dismissed,
            mediaCardCounts = mediaCounts,
            personStoryCounts = personCounts,
            placeStoryCounts = placeCounts,
            themeStoryCounts = themeCounts,
        )
    }

    private suspend fun readCheckpoint(): Pair<Long, Long>? {
        val value = kv.kv(CHECKPOINT_KEY) ?: return null
        val parts = value.split(':')
        if (parts.size != 2) return null
        val first = parts[0].toLongOrNull() ?: return null
        val second = parts[1].toLongOrNull() ?: return null
        return if (first == 0L) null else first to second
    }

    private suspend fun writeCheckpoint(snapshot: Long, feature: Long) {
        kv.putKv(KvEntity(CHECKPOINT_KEY, "$snapshot:$feature"))
    }

    private suspend fun clearCheckpoint() {
        kv.putKv(KvEntity(CHECKPOINT_KEY, "0:0"))
    }

    private companion object {
        const val TAG = "Memories"
        const val OWNER = "memories"
        const val POLICY_REVISION_KEY = "memories.policy.revision"
        const val CHECKPOINT_KEY = "memories.checkpoint"
        const val RANK_STEP: Long = 1_000
        const val DEFAULT_DURATION_MS: Long = 5_000
        const val STORY_RETENTION_DAYS = 120
        const val SURFACE_LOG_RETENTION_DAYS = 90L
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val DUMP_STORY_LIMIT = 80
        const val DUMP_BUCKET_LIMIT = 60
    }
}
