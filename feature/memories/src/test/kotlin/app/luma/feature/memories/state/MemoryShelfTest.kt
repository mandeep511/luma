package app.luma.feature.memories.state

import app.luma.core.model.MemoriesState
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryType
import app.luma.feature.memories.MemoryFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryShelfTest {
    @Test
    fun recentAndPersonStoriesAreDiscoverableWithoutAnAnniversary() {
        val cards =
            listOf(
                MemoryFixtures.card(id = "week", type = MemoryType.RecentWeek),
                MemoryFixtures.card(id = "person", type = MemoryType.PersonOverYears),
            )
        assertEquals(
            cards.map { it.id },
            MemoriesStateMapping.shelf(MemoryFixtures.feed(cards)).map { it.id },
        )
    }

    @Test
    fun shelfRequiresReadyRealCoversAndExcludesDismissedStories() {
        val card = MemoryFixtures.card()
        val feed =
            MemoryFixtures.feed(
                listOf(
                    card.copy(coverUri = null),
                    card.copy(id = MemoryId("hidden"), isDismissed = true),
                )
            )
        assertTrue(MemoriesStateMapping.shelf(feed).isEmpty())
        assertTrue(
            MemoriesStateMapping.shelf(MemoryFixtures.feed(state = MemoriesState.Disabled))
                .isEmpty()
        )
    }

    @Test
    fun shelfKeepsRepositoryOrderAndBoundsItsWork() {
        val cards = (1..12).map { MemoryFixtures.card(id = "memory:$it") }
        assertEquals(
            cards.take(6).map { it.id },
            MemoriesStateMapping.shelf(MemoryFixtures.feed(cards)).map { it.id },
        )
    }

    @Test
    fun whileDraggingRemovalsAreImmediateButAdditionsAndReorderingWait() {
        val a = MemoryFixtures.card(id = "a")
        val b = MemoryFixtures.card(id = "b")
        val c = MemoryFixtures.card(id = "c")
        assertEquals(listOf(b), stableMemoryShelf(listOf(a, b), listOf(c, b), scrolling = true))
        assertEquals(listOf(c, b), stableMemoryShelf(listOf(a, b), listOf(c, b), scrolling = false))
    }

    @Test
    fun retainedStoryUsesItsCurrentPolicyFilteredCoverDuringADrag() {
        val previous = MemoryFixtures.card(id = "a")
        val current = previous.copy(coverUri = "content://test/changed", coverRevision = 8)
        assertEquals(
            listOf(current),
            stableMemoryShelf(listOf(previous), listOf(current), scrolling = true),
        )
        assertTrue(stableMemoryShelf(listOf(previous), emptyList(), scrolling = true).isEmpty())
    }

    @Test
    fun newTopRankedStoryDoesNotEvictAnEligibleVisibleCardDuringDrag() {
        val previous = (1..6).map { MemoryFixtures.card(id = "memory:$it") }
        val current = MemoriesStateMapping.shelfCandidates(
            MemoryFixtures.feed(listOf(MemoryFixtures.card(id = "new")) + previous)
        )
        assertEquals(previous, stableMemoryShelf(previous, current, scrolling = true))
        assertEquals(current.take(6), stableMemoryShelf(previous, current, scrolling = false))
    }

    @Test
    fun everyLiveProviderCanBeDisabledInSettings() {
        assertEquals(MemoryType.entries.toSet(), MemoryCopy.settingsTypes.toSet())
        assertEquals("This week", MemoryCopy.typeLabel(MemoryType.RecentWeek))
        assertEquals("Year in review", MemoryCopy.typeLabel(MemoryType.AnnualRecap))
        assertEquals(
            MemoryKicker.Annual,
            MemoryCopy.kickerOf(MemoryFixtures.card(type = MemoryType.AnnualRecap)),
        )
        assertEquals(
            MemoryKicker.Theme,
            MemoryCopy.kickerOf(MemoryFixtures.card(type = MemoryType.Themed)),
        )
    }
}
