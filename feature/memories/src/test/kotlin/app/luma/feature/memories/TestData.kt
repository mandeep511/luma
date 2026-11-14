package app.luma.feature.memories

import app.luma.core.common.Outcome
import app.luma.core.data.api.MemoriesRepository
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.MemoriesFeed
import app.luma.core.model.MemoriesPolicy
import app.luma.core.model.MemoriesState
import app.luma.core.model.MemoryCard
import app.luma.core.model.MemoryCoverMode
import app.luma.core.model.MemoryDebugDump
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryItem
import app.luma.core.model.MemoryNotification
import app.luma.core.model.MemoryStory
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import app.luma.core.model.UndoToken
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/** Long-lived collectors are cleaned up with the test; queued work drains with advanceUntilIdle. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun TestScope.controllerScope(): CoroutineScope =
    CoroutineScope(
        StandardTestDispatcher(testScheduler) + SupervisorJob(backgroundScope.coroutineContext[Job])
    )

/** Collects messages eagerly so a snackbar assertion never races the emitter. */
internal fun TestScope.collectMessages(
    controller: app.luma.feature.memories.state.MemoriesController
): MutableList<app.luma.feature.memories.state.MemoriesMessage> {
    val out = mutableListOf<app.luma.feature.memories.state.MemoriesMessage>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
        controller.messages.collect { out += it }
    }
    return out
}

/** A policy-passing card/story fixture with no database. */
internal object MemoryFixtures {
    fun day(year: Int, month: Int, day: Int): Int =
        LocalDate.of(year, month, day).toEpochDay().toInt()

    fun card(
        id: String = "on_this_day:2026-11-14",
        type: MemoryType = MemoryType.OnThisDay,
        title: String = "On this day",
        anchorYear: Int? = 2021,
        years: List<Int> = listOf(2021),
        count: Int = 3,
        seen: Int = 0,
        approximate: Boolean = false,
        resumeRank: Long? = if (seen < count) 0L else null,
        resumeMediaId: MediaId? = if (seen < count) MediaId(1) else null,
    ): MemoryCard =
        MemoryCard(
            id = MemoryId(id),
            type = type,
            windowKind =
                if (approximate) MemoryWindowKind.NearbyDay else MemoryWindowKind.SingleDay,
            windowStartDay = day(2026, 11, 14),
            windowEndDay = day(2026, 11, 14),
            anchorYear = anchorYear,
            title = title,
            titleSource = MemoryTitleSource.Date,
            subtitle = null,
            ranking = 1000,
            coverMediaId = MediaId(1),
            coverUri = "content://test/1",
            coverRevision = 1,
            coverMode = MemoryCoverMode.Whole,
            itemCount = count,
            seenCount = seen,
            resumeMediaId = resumeMediaId,
            resumeRank = resumeRank,
            furthestRank = -1,
            approximateDate = approximate,
            isDismissed = false,
            subjects = emptyList(),
            years = years,
        )

    fun item(index: Int, day: Int = day(2021, 11, 14)): MemoryItem =
        MemoryItem(
            mediaId = MediaId((index + 1).toLong()),
            rank = index.toLong() * 1_000,
            uri = "content://test/${index + 1}",
            kind = MediaKind.Image,
            revision = 1,
            orientationDegrees = 0,
            durationMillis = 0,
            day = day,
            capturedAtMillis = 0,
            isSeen = false,
        )

    fun story(
        card: MemoryCard = card(),
        items: List<MemoryItem> = (0 until card.itemCount).map { item(it) },
    ) =
        MemoryStory(
            card = card,
            items = items,
            readStateKey = card.id.value,
            generationRevision = 1,
            catalogRevision = 1,
            policyRevision = 1,
            modelRevision = 0,
            userEditedFields = 0,
        )

    fun feed(
        cards: List<MemoryCard> = listOf(card()),
        state: MemoriesState = if (cards.isEmpty()) MemoriesState.Empty else MemoriesState.Ready,
    ) =
        MemoriesFeed(
            state = state,
            cards = cards,
            snapshotRevision = 1,
            policyRevision = 1,
            generatedAtMillis = 0,
            todayDay = day(2026, 11, 14),
        )
}

internal class FakeMemoriesRepository(
    feed: MemoriesFeed = MemoryFixtures.feed(),
    story: MemoryStory? = MemoryFixtures.story(),
) : MemoriesRepository {
    val feedFlow = MutableStateFlow(feed)
    val storyFlow = MutableStateFlow(story)
    var materializations = 0
    val dismissed = mutableListOf<MemoryId>()
    val restored = mutableListOf<MemoryId>()
    val impressions = mutableListOf<MemoryId>()
    val seen = mutableListOf<Pair<MemoryId, MediaId>>()
    val removed = mutableListOf<Pair<MemoryId, MediaId>>()
    val hiddenRanges = mutableListOf<Pair<Int, Int>>()
    val unhidden = mutableListOf<Long>()
    val covers = mutableListOf<Pair<MemoryId, MediaId?>>()
    val titles = mutableListOf<Pair<MemoryId, String?>>()
    val typeStates = mutableListOf<Pair<MemoryType, Boolean>>()
    val undone = mutableListOf<UndoToken>()
    var clearedSeen = 0
    var notification: MemoryNotification = MemoryNotification.NotFound

    override fun observeFeed(): Flow<MemoriesFeed> = feedFlow

    override fun observeStory(id: MemoryId): Flow<MemoryStory?> = storyFlow.map {
        it?.takeIf { story -> story.card.id == id }
    }

    override fun observePolicy(): Flow<MemoriesPolicy> = MutableStateFlow(MemoriesPolicy.Empty)

    override suspend fun materialize(): Outcome<MemoriesFeed> {
        materializations++
        return Outcome.Success(feedFlow.value)
    }

    override suspend fun story(id: MemoryId): MemoryStory? = storyFlow.value

    override suspend fun markSeen(storyId: MemoryId, mediaId: MediaId): Outcome<Unit> {
        seen += storyId to mediaId
        return Outcome.Success(Unit)
    }

    override suspend fun recordImpression(storyId: MemoryId): Outcome<Unit> {
        impressions += storyId
        return Outcome.Success(Unit)
    }

    override suspend fun dismiss(storyId: MemoryId): Outcome<Unit> {
        dismissed += storyId
        return Outcome.Success(Unit)
    }

    override suspend fun restore(storyId: MemoryId): Outcome<Unit> {
        restored += storyId
        return Outcome.Success(Unit)
    }

    override suspend fun clearSeen(): Outcome<Unit> {
        clearedSeen++
        return Outcome.Success(Unit)
    }

    override suspend fun setCover(storyId: MemoryId, cover: MediaId?): Outcome<UndoToken> {
        covers += storyId to cover
        return Outcome.Success(UndoToken(11))
    }

    override suspend fun setTitle(storyId: MemoryId, title: String?): Outcome<UndoToken> {
        titles += storyId to title
        return Outcome.Success(UndoToken(12))
    }

    override suspend fun removeItem(storyId: MemoryId, mediaId: MediaId): Outcome<UndoToken> {
        removed += storyId to mediaId
        return Outcome.Success(UndoToken(13))
    }

    override suspend fun undo(token: UndoToken): Outcome<Unit> {
        undone += token
        return Outcome.Success(Unit)
    }

    override suspend fun hideDateRange(startDay: Int, endDay: Int): Outcome<Long> {
        hiddenRanges += startDay to endDay
        return Outcome.Success(21)
    }

    override suspend fun unhideDateRange(id: Long): Outcome<Unit> {
        unhidden += id
        return Outcome.Success(Unit)
    }

    override suspend fun setTypeEnabled(type: MemoryType, enabled: Boolean): Outcome<Unit> {
        typeStates += type to enabled
        return Outcome.Success(Unit)
    }

    override suspend fun setPlaceBlocked(placeKey: String, blocked: Boolean): Outcome<Unit> =
        Outcome.Success(Unit)

    override suspend fun unstack(storyId: MemoryId): Outcome<UndoToken> =
        Outcome.Success(UndoToken(14))

    override suspend fun setPersonBlocked(
        personId: app.luma.core.model.PersonId,
        mode: app.luma.core.model.MemoryHideMode?,
    ): Outcome<Unit> = Outcome.Success(Unit)

    override suspend fun resolveNotification(storyId: MemoryId): MemoryNotification = notification

    override suspend fun dump(): MemoryDebugDump =
        MemoryDebugDump(
            0,
            0,
            0,
            0,
            MemoriesState.Empty,
            emptyList(),
            emptyList(),
            MemoriesPolicy.Empty,
            emptyList(),
            "",
        )
}
