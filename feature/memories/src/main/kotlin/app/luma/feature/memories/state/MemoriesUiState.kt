package app.luma.feature.memories.state

import androidx.compose.runtime.Immutable
import app.luma.core.model.MemoriesFeed
import app.luma.core.model.MemoriesState
import app.luma.core.model.MemoryCard
import app.luma.core.model.MemoryStory
import app.luma.core.model.MemoryType
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/** The page's complete, honest state. Not-ready is loading, never "no memories". */
@Immutable
sealed interface MemoriesPageState {
    data class Loading(val forDate: String) : MemoriesPageState

    data class Ready(
        val cards: ImmutableList<MemoryCardCopy>,
        /** True when the list came from a persisted selection while a refresh runs. */
        val refreshing: Boolean = false,
    ) : MemoriesPageState

    data object EmptyToday : MemoriesPageState

    data object Disabled : MemoriesPageState

    data object Failed : MemoriesPageState
}

/** The story's state. Suppressed, expired and not-found share one neutral page answer. */
@Immutable
sealed interface MemoryStoryState {
    data object Loading : MemoryStoryState

    data class Ready(val story: MemoryStory) : MemoryStoryState

    data object Unavailable : MemoryStoryState
}

/** Pure mapping from engine output to what the page may say. */
object MemoriesStateMapping {

    /**
     * Repository order is already ranked and policy-filtered; only usable covers earn shelf space.
     */
    fun shelf(feed: MemoriesFeed?): List<MemoryCard> = shelfCandidates(feed).take(6)

    /** Keep eligibility separate from display capping so a ranking change is not a removal. */
    fun shelfCandidates(feed: MemoriesFeed?): List<MemoryCard> =
        if (feed?.state != MemoriesState.Ready) emptyList()
        else
            feed.cards
                .asSequence()
                .filter {
                    !it.isDismissed &&
                        it.itemCount > 0 &&
                        it.coverMediaId != null &&
                        !it.coverUri.isNullOrBlank()
                }
                .distinctBy { it.id }
                .toList()

    fun page(
        feed: MemoriesFeed?,
        materializing: Boolean,
        failed: Boolean,
    ): MemoriesPageState {
        if (feed == null) {
            return if (failed) MemoriesPageState.Failed else MemoriesPageState.Loading("")
        }
        return when (feed.state) {
            MemoriesState.Ready -> {
                val cards = feed.cards.map { MemoryCopy.card(it) }.toImmutableList()
                if (cards.isEmpty()) MemoriesPageState.EmptyToday
                else MemoriesPageState.Ready(cards, refreshing = materializing)
            }
            MemoriesState.Empty ->
                if (failed) MemoriesPageState.Failed else MemoriesPageState.EmptyToday
            MemoriesState.Disabled -> MemoriesPageState.Disabled
            MemoriesState.NotReady ->
                if (failed) MemoriesPageState.Failed
                else MemoriesPageState.Loading(MemoryCopy.todayLabel(feed.todayDay))
        }
    }

    fun story(story: MemoryStory?, loaded: Boolean): MemoryStoryState =
        when {
            story != null -> MemoryStoryState.Ready(story)
            !loaded -> MemoryStoryState.Loading
            else -> MemoryStoryState.Unavailable
        }

    /** The one All header line: only an exact On this day story qualifies. */
    fun allLine(feed: MemoriesFeed?): MemoryCard? =
        feed?.cards?.firstOrNull {
            it.type == MemoryType.OnThisDay && !it.approximateDate
        }

    fun allLineText(card: MemoryCard?): String? = card?.let {
        "On this day · ${MemoryCopy.titleOf(it)}"
    }

    /** The Explore entry's supporting line: the reason, or an honest absence. */
    fun exploreCaption(feed: MemoriesFeed?, failed: Boolean): String =
        when {
            failed -> "Gallery couldn't read your memories just now."
            feed == null -> "Looking through your photos"
            feed.state == MemoriesState.Disabled -> "Memories are off"
            feed.state == MemoriesState.Empty -> "No memories yet"
            feed.state == MemoriesState.NotReady -> "Looking through your photos"
            else -> {
                val card = allLine(feed) ?: feed.cards.firstOrNull()
                if (card == null) "No memories yet"
                else MemoryCopy.card(card).let { "${it.kickerLabel} · ${it.title}" }
            }
        }
}

/** Keep a moving shelf's order, never its stale cover or suppressed membership. */
internal fun stableMemoryShelf(
    previous: List<MemoryCard>,
    current: List<MemoryCard>,
    scrolling: Boolean,
): List<MemoryCard> {
    if (!scrolling) return current.take(6)
    val eligible = current.associateBy { it.id }
    return previous.mapNotNull { eligible[it.id] }
}
