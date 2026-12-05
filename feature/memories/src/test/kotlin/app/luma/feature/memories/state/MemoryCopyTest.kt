package app.luma.feature.memories.state

import app.luma.core.model.MemoryType
import app.luma.feature.memories.MemoryFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryCopyTest {

    @Test
    fun editedTitleIsShownForDateBasedMemories() {
        for (type in listOf(MemoryType.OnThisDay, MemoryType.RecentWeek)) {
            val card =
                MemoryFixtures.card(type = type)
                    .copy(
                        title = "Our Sunday walk",
                        titleSource = app.luma.core.model.MemoryTitleSource.User,
                    )
            assertEquals("Our Sunday walk", MemoryCopy.card(card).title)
        }
    }

    @Test
    fun editedTitleNeverBecomesTheEvidenceForAMemory() {
        for (type in MemoryType.entries) {
            val card = MemoryFixtures.card(type = type).copy(
                title = "Our picnic",
                titleSource = app.luma.core.model.MemoryTitleSource.User,
            )
            assertFalse(MemoryCopy.card(card).basis.contains("Our picnic"))
        }
        val anniversary = MemoryFixtures.card().copy(
            title = "Our picnic",
            titleSource = app.luma.core.model.MemoryTitleSource.User,
        )
        assertTrue(MemoryCopy.card(anniversary).basis.contains("14 November"))
    }

    @Test
    fun onThisDay_exact_singleYear() {
        val copy = MemoryCopy.card(MemoryFixtures.card())
        assertEquals(MemoryKicker.OnThisDay, copy.kicker)
        assertEquals("On this day", copy.kickerLabel)
        assertEquals("14 November 2021", copy.title)
        assertEquals("3 photos", copy.meta)
        assertEquals(MemoryCardVariant.Hero, copy.variant)
        assertEquals(
            "On this day. 14 November 2021. 3 photos. Opens this memory.",
            copy.description,
        )
    }

    @Test
    fun onThisDay_multipleYears_statesThemWithoutInventingARange() {
        val copy =
            MemoryCopy.card(MemoryFixtures.card(anchorYear = null, years = listOf(2021, 2019)))
        assertEquals("14 November", copy.title)
        assertEquals("3 photos · 2021, 2019", copy.meta)
    }

    @Test
    fun onThisDay_approximate_isNeverAnAnniversary() {
        val copy = MemoryCopy.card(MemoryFixtures.card(approximate = true, anchorYear = null))
        assertEquals(MemoryKicker.NearThisDay, copy.kicker)
        assertEquals("Near this day", copy.kickerLabel)
        assertEquals("Around 14 November", copy.title)
        assertEquals(MemoryCardVariant.Standard, copy.variant)
        assertTrue(copy.approximate)
    }

    @Test
    fun partSeen_isTheHairlineAndTheDescription() {
        val copy = MemoryCopy.card(MemoryFixtures.card(seen = 1))
        assertTrue(copy.partSeen)
        assertEquals(1f / 3f, copy.seenFraction, 0.0001f)
        assertTrue(copy.description.contains("Partly seen."))
        assertFalse(MemoryCopy.card(MemoryFixtures.card(seen = 3)).partSeen)
    }

    @Test
    fun person_yearsRangeAndCount() {
        val copy =
            MemoryCopy.card(
                MemoryFixtures.card(
                    id = "person:7",
                    type = MemoryType.PersonOverYears,
                    title = "Asha",
                    anchorYear = null,
                    years = listOf(2025, 2016),
                    count = 34,
                    seen = 0,
                )
            )
        assertEquals(MemoryKicker.OverTheYears, copy.kicker)
        assertEquals("Asha", copy.title)
        assertEquals("2016–2025 · 34 photos", copy.meta)
        assertEquals(MemoryCardVariant.Portrait, copy.variant)
    }

    @Test
    fun trip_keepsTheEngineTitleAndStatesTheCount() {
        val copy =
            MemoryCopy.card(
                MemoryFixtures.card(
                    id = "trip:2023-12-12",
                    type = MemoryType.Trip,
                    title = "Goa, 12–19 December 2023",
                    anchorYear = null,
                    years = listOf(2023),
                    count = 86,
                )
            )
        assertEquals(MemoryKicker.Trip, copy.kicker)
        assertEquals("Goa, 12–19 December 2023", copy.title)
        assertEquals("86 photos", copy.meta)
        assertEquals(MemoryCardVariant.Standard, copy.variant)
    }

    @Test
    fun counts_singularAndPlural() {
        assertEquals("1 photo", MemoryCopy.photos(1))
        assertEquals("3 photos", MemoryCopy.photos(3))
        assertEquals("That's all 1.", MemoryCopy.storyEndHeadline(1))
        assertEquals("That's all 12.", MemoryCopy.storyEndHeadline(12))
    }

    @Test
    fun reason_anniversary_relativeToTheReferenceYear() {
        val card = MemoryFixtures.card()
        val item = MemoryFixtures.item(0)
        assertEquals("On this day · 5 years ago", MemoryCopy.reason(card, item))
        val two = MemoryFixtures.item(0, day = MemoryFixtures.day(2024, 11, 14))
        assertEquals("On this day · 2 years ago", MemoryCopy.reason(card, two))
    }

    @Test
    fun reason_personNamesTheUserGivenNameAndYear() {
        val card =
            MemoryFixtures.card(
                id = "person:7",
                type = MemoryType.PersonOverYears,
                title = "Asha",
                years = listOf(2018),
            )
        assertEquals(
            "Asha · 2018",
            MemoryCopy.reason(card, MemoryFixtures.item(0, MemoryFixtures.day(2018, 4, 2))),
        )
    }
}
