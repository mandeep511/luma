package app.luma.feature.search.state

import androidx.compose.runtime.Immutable
import app.luma.core.model.PersonId
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchQuery
import app.luma.feature.search.data.PersonLabel
import java.text.Normalizer
import java.util.Locale

/**
 * One person the query is about: either a name the user typed or a face that appears in the
 * delivered results. [name] is user-provided (or null for an unnamed group); nothing here infers an
 * attribute.
 */
@Immutable
data class PersonMatch(
    val id: PersonId,
    /** Null for an unnamed group ("Someone"). */
    val name: String?,
    /** Real visible-photo count from the People catalog. */
    val photoCount: Int,
    /** Cover media, when the person has one. Never fabricated. */
    val coverMediaId: Long?,
    /** True when the user's text names this person; false when they only appear in results. */
    val named: Boolean,
)

/**
 * Person-aware search composition.
 *
 * The catalog already resolves an exact person name to a face-scoped query. This adds the missing
 * half: when a name sits inside a longer query ("Asha in a red shirt"), a second, person-scoped
 * query contributes that person's photos while the primary query keeps every literal and semantic
 * match. Every person-scoped hit carries [SearchEvidence.Person], so "Why this matched" is honest
 * and hiding people is a pure, reversible evidence operation rather than a re-run.
 *
 * All functions are pure and allocation-bounded (people lists are short); the controller calls them
 * off the render path, once per delivered phase or edit.
 */
object PeopleInSearch {
    /** The most people the strip shows; the row scrolls, but four is one glance. */
    const val MAX_PEOPLE = 4

    /**
     * Normalized name tokens for one people directory. Build it when the directory changes, not on
     * every keystroke: a large named-face directory otherwise re-normalizes every name per edit
     * while face indexing is also updating counts.
     */
    class NameIndex(people: List<PersonLabel>) {
        private val entries: List<Pair<PersonLabel, List<String>>> =
            people.mapNotNull { person -> person.name?.let { person to tokens(it) } }

        fun matching(text: String): List<PersonMatch> {
            val words = tokens(text)
            if (words.isEmpty()) return emptyList()
            val found = ArrayList<PersonMatch>(2)
            for ((person, nameWords) in entries) {
                if (!containsTokens(words, nameWords)) continue
                found += person.toMatch(named = true)
            }
            found.sortWith(
                compareByDescending<PersonMatch> { it.name?.length ?: 0 }
                    .thenByDescending { it.photoCount }
                    .thenBy { it.id.value }
            )
            return found.take(MAX_PEOPLE)
        }
    }

    /** Names are matched as whole token sequences, never as a substring inside another word. */
    fun matchingPeople(text: String, people: List<PersonLabel>): List<PersonMatch> =
        NameIndex(people).matching(text)

    /**
     * The query to run for one named person, or null when there is nothing left to combine.
     *
     * An exact name is already a filter-only query in the engine; a longer phrase keeps its value
     * terms and adds the person to the scope. An image query is never rewritten (the face scope
     * cannot be inferred from pixels here).
     */
    fun personQuery(query: SearchQuery, person: PersonMatch): SearchQuery? {
        val name = person.name ?: return null
        if (query.image != null) return null
        // An explicit scope is the user's decision; do not quietly add an identity to it.
        if (query.scope.people.isNotEmpty()) return null
        val remainder = withoutName(query.text.orEmpty(), name)
        if (remainder.isNullOrBlank()) return null
        val next = query.copy(text = remainder, scope = query.scope.copy(people = setOf(person.id)))
        return next.takeIf { it.text != query.text }
    }

    /**
     * Primary results plus one person's results. Primary order wins; a photo already shown gains
     * the person evidence instead of moving, and new person photos append so nothing shifts under a
     * finger. [personId] is the only identity attached here.
     */
    fun overlayPerson(
        primary: List<SearchHit>,
        personHits: List<SearchHit>,
        personId: PersonId,
    ): List<SearchHit> {
        if (personHits.isEmpty()) return primary
        val byId = HashMap<Long, SearchHit>(personHits.size * 2)
        for (hit in personHits) byId[hit.mediaId.value] = hit
        val out = ArrayList<SearchHit>(primary.size + personHits.size)
        val seen = HashSet<Long>(primary.size + personHits.size)
        for (hit in primary) {
            seen += hit.mediaId.value
            val extra = byId[hit.mediaId.value]
            out += if (extra != null) withPerson(hit, personId) else hit
        }
        for (hit in personHits) {
            if (seen.add(hit.mediaId.value)) out += withPerson(hit, personId)
        }
        return out
    }

    /**
     * The face scope. Hiding people removes person evidence from every hit and drops the hits whose
     * only reason to appear was that face: the photo of the person in a red shirt remains when the
     * query also matched it literally or visually, while a person-only result disappears. Showing
     * people returns the untouched list.
     */
    fun applyFaceScope(hits: List<SearchHit>, hidePeople: Boolean): List<SearchHit> {
        if (!hidePeople) return hits
        val out = ArrayList<SearchHit>(hits.size)
        for (hit in hits) {
            val kept =
                hit.evidence.filterNot {
                    it is SearchEvidence.Person || it is SearchEvidence.PersonInPhoto
                }
            if (kept.isEmpty()) continue
            out += if (kept.size == hit.evidence.size) hit else hit.copy(evidence = kept)
        }
        return out
    }

    /** True when any delivered hit was matched, wholly or partly, by a face. */
    fun hasPersonEvidence(hits: List<SearchHit>): Boolean = hits.any { hit ->
        hit.evidence.any { it is SearchEvidence.Person }
    }

    /**
     * People whose face evidence appears in the delivered results. The strip shows them beside name
     * matches so a query answered by faces ("the person in this photo") still has a face shortcut.
     * Only real, visible people in [people] are returned; an id with no directory row is not
     * invented.
     */
    fun peopleInResults(hits: List<SearchHit>, people: List<PersonLabel>): List<PersonMatch> {
        if (hits.isEmpty() || people.isEmpty()) return emptyList()
        val byId = HashMap<Long, PersonLabel>(people.size * 2)
        for (p in people) byId[p.id.value] = p
        val ids = LinkedHashSet<PersonId>()
        for (hit in hits) for (e in hit.evidence) when (e) {
            is SearchEvidence.Person -> ids += e.personId
            is SearchEvidence.PersonInPhoto -> ids += e.personId
            else -> Unit
        }
        if (ids.isEmpty()) return emptyList()
        val out = ArrayList<PersonMatch>(ids.size)
        for (id in ids) byId[id.value]?.let { out += it.toMatch(named = false) }
        return out.take(MAX_PEOPLE)
    }

    /** Name matches first, then people only found in results; one row per person. */
    fun combine(named: List<PersonMatch>, inResults: List<PersonMatch>): List<PersonMatch> {
        if (inResults.isEmpty()) return named
        val out = ArrayList<PersonMatch>(named.size + inResults.size)
        val seen = HashSet<Long>(named.size + inResults.size)
        for (m in named) if (seen.add(m.id.value)) out += m
        for (m in inResults) if (seen.add(m.id.value)) out += m
        return out.take(MAX_PEOPLE)
    }

    private fun PersonLabel.toMatch(named: Boolean) =
        PersonMatch(
            id = id,
            name = name,
            photoCount = photoCount,
            coverMediaId = coverMediaId?.value,
            named = named,
        )

    private fun withPerson(hit: SearchHit, personId: PersonId): SearchHit {
        if (hit.evidence.any { it is SearchEvidence.Person && it.personId == personId }) return hit
        return hit.copy(evidence = hit.evidence + SearchEvidence.Person(personId, null))
    }

    /**
     * Adds "this person is in the photo" evidence to a hit without claiming it matched by face.
     * Idempotent and bounded by the caller's [ids] (the top rows of the result list).
     */
    fun withPeopleInPhoto(hit: SearchHit, ids: List<PersonId>): SearchHit {
        if (ids.isEmpty()) return hit
        val existing =
            hit.evidence.filterIsInstance<SearchEvidence.PersonInPhoto>().mapTo(HashSet()) {
                it.personId
            }
        val add = ids.filter { it !in existing }
        if (add.isEmpty()) return hit
        return hit.copy(evidence = hit.evidence + add.map { SearchEvidence.PersonInPhoto(it) })
    }

    /** True when [name]'s tokens occur contiguously in [words]. */
    internal fun containsName(words: List<String>, name: String): Boolean =
        containsTokens(words, tokens(name))

    private fun containsTokens(words: List<String>, nameWords: List<String>): Boolean {
        if (nameWords.isEmpty() || nameWords.size > words.size) return false
        for (start in 0..words.size - nameWords.size) {
            var ok = true
            for (i in nameWords.indices) {
                if (words[start + i] != nameWords[i]) {
                    ok = false
                    break
                }
            }
            if (ok) return true
        }
        return false
    }

    /**
     * [text] with the first whole-token occurrence of [name] removed, or null when nothing remains.
     */
    internal fun withoutName(text: String, name: String): String? {
        val words = tokens(text)
        val nameWords = tokens(name)
        if (words.isEmpty() || nameWords.isEmpty() || nameWords.size > words.size) return null
        for (start in 0..words.size - nameWords.size) {
            var ok = true
            for (i in nameWords.indices) {
                if (words[start + i] != nameWords[i]) {
                    ok = false
                    break
                }
            }
            if (!ok) continue
            val remaining = ArrayList<String>(words.size - nameWords.size)
            for (i in words.indices) {
                if (i < start || i >= start + nameWords.size) remaining += words[i]
            }
            return remaining.joinToString(" ").trim().ifEmpty { null }
        }
        return null
    }

    private val WORD = Regex("[\\p{L}\\p{N}]+")

    /** Case, diacritics and punctuation never change a name match. */
    internal fun tokens(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val normalized =
            Normalizer.normalize(text, Normalizer.Form.NFD)
                .replace(DIACRITICS, "")
                .lowercase(Locale.ROOT)
        return WORD.findAll(normalized).map { it.value }.filter { it.isNotEmpty() }.toList()
    }

    private val DIACRITICS = Regex("\\p{Mn}+")
}
