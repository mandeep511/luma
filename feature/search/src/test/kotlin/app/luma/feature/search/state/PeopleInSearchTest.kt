package app.luma.feature.search.state

import app.luma.core.model.MatchStrength
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.PersonId
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.feature.search.data.PersonLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleInSearchTest {
    private val asha = PersonLabel(PersonId(1), "Asha", 42, MediaId(10))
    private val rohan = PersonLabel(PersonId(2), "Rohan", 7, null)
    private val unnamed = PersonLabel(PersonId(3), null, 4, MediaId(30))
    private val people = listOf(asha, rohan, unnamed)

    @Test
    fun namesMatchAsWholeTokensOnly() {
        assertEquals(
            listOf(PersonId(1)),
            PeopleInSearch.matchingPeople("Asha in red", people).map { it.id },
        )
        assertEquals(
            listOf(PersonId(1)),
            PeopleInSearch.matchingPeople("a photo of ASHA", people).map { it.id },
        )
        assertTrue(
            "a substring is not a name",
            PeopleInSearch.matchingPeople("ashamed", people).isEmpty(),
        )
        assertTrue(PeopleInSearch.matchingPeople("", people).isEmpty())
        assertTrue(
            "unnamed groups cannot match text",
            PeopleInSearch.matchingPeople("someone", people).isEmpty(),
        )
    }

    @Test
    fun diacriticsDoNotChangeANameMatch() {
        val jose = PersonLabel(PersonId(4), "José", 3, null)
        assertEquals(
            listOf(PersonId(4)),
            PeopleInSearch.matchingPeople("jose at the beach", listOf(jose)).map { it.id },
        )
    }

    @Test
    fun personQueryKeepsTheValueTermsAndAddsThePerson() {
        val query = SearchQuery(text = "Asha in a red shirt")
        val match = PeopleInSearch.matchingPeople(query.text!!, people).single()
        val composed = PeopleInSearch.personQuery(query, match)!!
        assertEquals("in a red shirt", composed.text)
        assertEquals(setOf(PersonId(1)), composed.scope.people)
        assertNull(
            "an exact name is already handled by the engine",
            PeopleInSearch.personQuery(SearchQuery(text = "Asha"), match),
        )
        assertNull(
            "an explicit scope is the user's decision",
            PeopleInSearch.personQuery(
                SearchQuery(text = "Asha red", scope = SearchScope(people = setOf(PersonId(2)))),
                match,
            ),
        )
    }

    @Test
    fun overlayKeepsPrimaryOrderAndAddsPersonEvidence() {
        val primary = listOf(hit(10, visual), hit(11, visual))
        val extra = listOf(hit(9, visual), hit(10, visual))
        val merged = PeopleInSearch.overlayPerson(primary, extra, PersonId(1))
        assertEquals(listOf(10L, 11L, 9L), merged.map { it.mediaId.value })
        assertTrue(merged[0].evidence.any { it is SearchEvidence.Person })
        assertFalse(merged[1].evidence.any { it is SearchEvidence.Person })
        assertTrue(merged[2].evidence.any { it is SearchEvidence.Person })
    }

    /**
     * The mandatory contract: hiding people removes face-only hits and strips face evidence from
     * mixed hits, while a literal or visual hit survives untouched.
     */
    @Test
    fun faceScopeExcludesPersonOnlyHitsAndKeepsTextAndVisualHits() {
        val personOnly = hit(1, listOf(SearchEvidence.Person(PersonId(1), null)))
        val mixed =
            hit(
                2,
                listOf(
                    SearchEvidence.Person(PersonId(1), null),
                    SearchEvidence.Visual(MatchStrength.Good),
                ),
            )
        val text =
            hit(
                3,
                listOf(SearchEvidence.Text("boarding pass", listOf(0 until 8))),
            )
        val visual = hit(4, visual)

        val shown = PeopleInSearch.applyFaceScope(listOf(personOnly, mixed, text, visual), true)

        assertEquals(listOf(2L, 3L, 4L), shown.map { it.mediaId.value })
        assertTrue(shown.all { h -> h.evidence.none { it is SearchEvidence.Person } })
        assertEquals(
            4,
            PeopleInSearch.applyFaceScope(listOf(personOnly, mixed, text, visual), false).size,
        )
    }

    @Test
    fun peopleInResultsUsesOnlyRealDirectoryRows() {
        val hits =
            listOf(
                hit(1, listOf(SearchEvidence.Person(PersonId(1), null))),
                hit(2, listOf(SearchEvidence.Person(PersonId(99), null))),
            )
        val found = PeopleInSearch.peopleInResults(hits, people)
        assertEquals(listOf(PersonId(1)), found.map { it.id })
        assertFalse(found.single().named)
    }

    @Test
    fun combinedStripPutsNamedPeopleFirstWithoutDuplicates() {
        val named = PeopleInSearch.matchingPeople("Asha", people)
        val inResults =
            PeopleInSearch.peopleInResults(
                listOf(hit(1, listOf(SearchEvidence.Person(PersonId(1), null)))),
                people,
            )
        val combined = PeopleInSearch.combine(named, inResults)
        assertEquals(listOf(PersonId(1)), combined.map { it.id })
        assertTrue(combined.single().named)
    }

    private val visual = listOf(SearchEvidence.Visual(MatchStrength.Good))

    private fun hit(id: Long, evidence: List<SearchEvidence>) =
        SearchHit(
            mediaId = MediaId(id),
            uri = "content://test/$id",
            kind = MediaKind.Image,
            revision = 1L,
            orientationDegrees = 0,
            durationMillis = 0L,
            score = 1f,
            evidence = evidence,
        )
}
