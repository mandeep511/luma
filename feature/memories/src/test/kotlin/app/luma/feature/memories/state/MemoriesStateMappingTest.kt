package app.luma.feature.memories.state

import app.luma.core.model.MemoriesState
import app.luma.feature.memories.MemoryFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoriesStateMappingTest {

    @Test
    fun notReady_isLoading_neverEmpty() {
        val feed = MemoryFixtures.feed(cards = emptyList(), state = MemoriesState.NotReady)
        val state = MemoriesStateMapping.page(feed, materializing = true, failed = false)
        assertEquals(MemoriesPageState.Loading("14 November"), state)
    }

    @Test
    fun empty_isHonestEmptyToday() {
        val feed = MemoryFixtures.feed(cards = emptyList(), state = MemoriesState.Empty)
        assertEquals(
            MemoriesPageState.EmptyToday,
            MemoriesStateMapping.page(feed, materializing = false, failed = false),
        )
    }

    @Test
    fun disabled_isItsOwnState() {
        val feed = MemoryFixtures.feed(cards = emptyList(), state = MemoriesState.Disabled)
        assertEquals(
            MemoriesPageState.Disabled,
            MemoriesStateMapping.page(feed, materializing = false, failed = false),
        )
    }

    @Test
    fun ready_mapsEveryCardWithItsReason() {
        val feed =
            MemoryFixtures.feed(
                cards =
                    listOf(
                        MemoryFixtures.card(),
                        MemoryFixtures.card(
                            id = "person:7",
                            type = app.luma.core.model.MemoryType.PersonOverYears,
                            title = "Asha",
                            years = listOf(2025, 2016),
                        ),
                    )
            )
        val state = MemoriesStateMapping.page(feed, materializing = false, failed = false)
        assertTrue(state is MemoriesPageState.Ready)
        val ready = state as MemoriesPageState.Ready
        assertEquals(2, ready.cards.size)
        assertEquals(MemoryKicker.OnThisDay, ready.cards[0].kicker)
        assertEquals(MemoryKicker.OverTheYears, ready.cards[1].kicker)
    }

    @Test
    fun failed_withoutAFeed_isTheErrorState() {
        assertEquals(
            MemoriesPageState.Failed,
            MemoriesStateMapping.page(null, materializing = false, failed = true),
        )
    }

    @Test
    fun allLine_onlyAnExactOnThisDayStoryQualifies() {
        val exact = MemoryFixtures.feed(cards = listOf(MemoryFixtures.card()))
        assertEquals(
            "On this day · 14 November 2021",
            MemoriesStateMapping.allLineText(MemoriesStateMapping.allLine(exact)),
        )

        val approximate =
            MemoryFixtures.feed(cards = listOf(MemoryFixtures.card(approximate = true)))
        assertNull(MemoriesStateMapping.allLine(approximate))

        val person =
            MemoryFixtures.feed(
                cards =
                    listOf(
                        MemoryFixtures.card(type = app.luma.core.model.MemoryType.PersonOverYears)
                    )
            )
        assertNull(MemoriesStateMapping.allLine(person))
    }

    @Test
    fun exploreCaption_isTheReasonOrAnHonestAbsence() {
        assertEquals(
            "On this day · 14 November 2021",
            MemoriesStateMapping.exploreCaption(MemoryFixtures.feed(), failed = false),
        )
        assertEquals(
            "No memories yet",
            MemoriesStateMapping.exploreCaption(
                MemoryFixtures.feed(cards = emptyList(), state = MemoriesState.Empty),
                failed = false,
            ),
        )
        assertEquals(
            "Gallery couldn't read your memories just now.",
            MemoriesStateMapping.exploreCaption(null, failed = true),
        )
    }

    @Test
    fun readyWhileRefreshing_isPartialNotEmpty() {
        val feed = MemoryFixtures.feed()
        val state = MemoriesStateMapping.page(feed, materializing = true, failed = false)
        assertTrue(state is MemoriesPageState.Ready)
        assertTrue((state as MemoriesPageState.Ready).refreshing)
    }

    @Test
    fun story_nullAfterLoadIsNeutralUnavailable() {
        assertEquals(MemoryStoryState.Unavailable, MemoriesStateMapping.story(null, loaded = true))
        assertEquals(MemoryStoryState.Loading, MemoriesStateMapping.story(null, loaded = false))
    }
}
