package app.luma.core.data.memories

import app.luma.core.data.api.PerceptualHasher
import app.luma.core.database.dao.MemoriesDao
import app.luma.core.database.dao.MemoryBucketCountRow
import app.luma.core.database.dao.MemoryMediaRow
import app.luma.core.database.dao.SearchDao
import app.luma.core.database.dao.SourceDao
import app.luma.core.database.model.MemoryBucketEntity
import app.luma.core.model.MemoriesPolicy
import app.luma.core.model.MemoryCoverMode
import app.luma.core.model.MemoryHideMode
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import app.luma.core.model.PersonId
import java.time.LocalDate
import java.util.concurrent.TimeUnit

internal data class Generated(
    val candidates: List<Candidate>,
    val notes: List<String>,
)

/**
 * Builds the candidate set from metadata only: capture days, the flashback bucket index, range
 * counts and the existing consented people groups. Every query is bounded (a day, a range, a person
 * with a LIMIT); nothing scans all 23k photos on open.
 *
 * The proprietary ranking formulas were not recovered. Ranking here is a small, transparent
 * integer: anniversary > person > week > month, plus a little for how much content a story spans.
 * It is ours and labelled as such.
 */
internal class MemoriesGenerator(
    private val dao: MemoriesDao,
    private val sources: SourceDao,
    private val vectors: SearchDao,
    private val hasher: PerceptualHasher,
    private val consentGranted: suspend () -> Boolean,
) {
    suspend fun generate(today: LocalDate, policy: MemoriesPolicy): Generated {
        if (policy.disabledTypes.containsAll(MemoryType.entries)) {
            return Generated(emptyList(), listOf("all-disabled"))
        }
        val notes = ArrayList<String>(8)
        val candidates = ArrayList<Candidate>(24)
        val consent = consentGranted()

        onThisDay(today, policy)?.let {
            candidates += it
            notes += "onThisDay=1"
        } ?: run { notes += "onThisDay=0" }
        weekRecap(today)?.let {
            candidates += it
            notes += "week=1"
        } ?: run { notes += "week=0" }
        monthRecap(today)?.let {
            candidates += it
            notes += "month=1"
        } ?: run { notes += "month=0" }
        val people =
            if (policy.isTypeEnabled(MemoryType.PersonOverYears)) {
                peopleOverYears(policy, consent)
            } else {
                emptyList()
            }
        candidates += people
        notes += "people=${people.size}"
        val annual =
            if (policy.isTypeEnabled(MemoryType.AnnualRecap)) {
                AnnualRecapProvider(dao, sources).candidate(today, policy, consent)
            } else {
                null
            }
        annual?.let { candidates += it }
        notes += "annual=${if (annual == null) 0 else 1}"
        val places =
            if (policy.isTypeEnabled(MemoryType.Trip) || policy.isTypeEnabled(MemoryType.Place)) {
                PlaceProvider(dao).candidates(today, policy)
            } else {
                emptyList()
            }
        candidates += places
        notes += "places=${places.size}"
        val similar =
            if (policy.isTypeEnabled(MemoryType.SimilarShots)) {
                SimilarShotsProvider(dao, vectors, hasher).candidates(today)
            } else {
                emptyList()
            }
        candidates += similar
        notes += "similar=${similar.size}"
        val themed =
            if (policy.isTypeEnabled(MemoryType.Themed)) {
                ThemedProvider(dao).candidates(today, policy)
            } else {
                emptyList()
            }
        candidates += themed
        notes += "themed=${themed.size}"

        return Generated(candidates, notes)
    }

    // ---- on this day ------------------------------------------------------------------------

    private suspend fun onThisDay(today: LocalDate, policy: MemoriesPolicy): Candidate? {
        val todayDay = MemoryWindows.dayOf(today)
        val plan = MemoryWindows.anniversaryPlan(today)
        val bucketDays = plan.exact.map { it.day }
        val counts = bucketCounts(bucketDays)
        val exactHits = plan.exact.filter { (counts[it.day] ?: 0) > 0 }

        val rows: List<MemoryMediaRow>
        val approximate: Boolean
        if (exactHits.isNotEmpty()) {
            rows = buildList {
                for (hit in exactHits.take(MAX_ANNIVERSARY_YEARS)) {
                    addAll(dao.mediaOnDay(hit.day, PER_YEAR_QUERY))
                }
            }
            approximate = false
        } else {
            // Sparse library or 29 February without a leap-year match: a labelled nearby window.
            val nearby = plan.nearby
            val nearbyCounts = bucketCounts(nearby.map { it.day }.distinct())
            val hits = nearby.filter { (nearbyCounts[it.day] ?: 0) > 0 }
            if (hits.isEmpty()) return null
            val nearestOffset = hits.minOf { kotlin.math.abs(it.offsetDays) }
            val nearest = hits.filter { kotlin.math.abs(it.offsetDays) == nearestOffset }
            rows = buildList {
                for (hit in nearest.take(MAX_NEARBY_YEARS)) {
                    addAll(dao.mediaOnDay(hit.day, PER_YEAR_QUERY))
                }
            }
            approximate = true
        }
        if (rows.isEmpty()) return null

        val picked = bestPerYear(rows.map(::toCandidateItem), PER_YEAR_ITEMS, MAX_ANNIVERSARY_ITEMS)
        if (picked.isEmpty()) return null
        val years = picked.map { MemoryWindows.dateOf(it.dayTaken).year }.distinct()
        val countLabel = MemoryWindows.itemCountLabel(picked.size)
        val subtitle =
            if (years.isEmpty()) countLabel
            else "${MemoryWindows.yearLabel(picked.map { it.dayTaken })} · $countLabel"
        val title = if (approximate) "Near this day" else "On this day"
        // On 29 February with no leap-year match, say what the window is; never claim the date.
        val refinedSubtitle =
            if (plan.leapDay && approximate) "Around 29 February · $countLabel" else subtitle
        return Candidate(
            id = "on_this_day:${today}",
            type = MemoryType.OnThisDay,
            windowKind =
                if (approximate) MemoryWindowKind.NearbyDay else MemoryWindowKind.SingleDay,
            windowStartDay = todayDay,
            windowEndDay = todayDay,
            anchorYear = years.singleOrNull(),
            title = title,
            titleSource = MemoryTitleSource.Date,
            subtitle = refinedSubtitle,
            ranking = 1000 + years.size * 20 + picked.size.coerceAtMost(20),
            approximateDate = approximate,
            items = picked,
        )
    }

    // ---- recaps -----------------------------------------------------------------------------

    private suspend fun weekRecap(today: LocalDate): Candidate? {
        val range = MemoryWindows.weekRange(today)
        val rows = dao.mediaInRangeRecent(range.first, range.last, WEEK_QUERY_LIMIT).reversed()
        val items =
            coherentEvents(rows.map(::toCandidateItem), EVENT_GAP_MS, MAX_WEEK_EVENTS, 8, 40)
        if (items.size < 3) return null
        val count = MemoryWindows.itemCountLabel(items.size)
        return Candidate(
            id = "recent_week:${range.last}",
            type = MemoryType.RecentWeek,
            windowKind = MemoryWindowKind.Week,
            windowStartDay = range.first,
            windowEndDay = range.last,
            anchorYear = null,
            title = "This week",
            titleSource = MemoryTitleSource.Date,
            subtitle = "${MemoryWindows.weekLabel(range.first, range.last)} · $count",
            ranking = 500 + items.size.coerceAtMost(30),
            approximateDate = false,
            items = items,
        )
    }

    private suspend fun monthRecap(today: LocalDate): Candidate? {
        val range = MemoryWindows.monthRange(today)
        val rows =
            dao.mediaInRangeRecent(range.startDay, range.endDay, MONTH_QUERY_LIMIT).reversed()
        val items =
            coherentEvents(rows.map(::toCandidateItem), EVENT_GAP_MS, MAX_MONTH_EVENTS, 6, 48)
        if (items.size < 3) return null
        val days = items.map { it.dayTaken }.distinct().size
        val title =
            if (range.toDate) MemoryWindows.monthToDateLabel(range.month)
            else MemoryWindows.monthLabel(range.month)
        val subtitle =
            "${MemoryWindows.itemCountLabel(items.size)} · " +
                if (days == 1) "1 day" else "$days days"
        return Candidate(
            id = "recent_month:${range.month}",
            type = MemoryType.RecentMonth,
            windowKind = MemoryWindowKind.Month,
            windowStartDay = range.startDay,
            windowEndDay = range.endDay,
            anchorYear = null,
            title = title,
            titleSource = MemoryTitleSource.Date,
            subtitle = subtitle,
            ranking = 400 + items.size.coerceAtMost(40),
            approximateDate = false,
            items = items,
        )
    }

    // ---- people over years ----------------------------------------------------------------

    private suspend fun peopleOverYears(
        policy: MemoriesPolicy,
        consent: Boolean,
    ): List<Candidate> {
        if (!consent) return emptyList()
        val people = dao.namedPeople(MAX_PEOPLE)
        if (people.isEmpty()) return emptyList()
        val out = ArrayList<Candidate>(people.size)
        for (person in people) {
            val block = policy.blockFor(PersonId(person.id))
            if (block == MemoryHideMode.Block) continue
            val rows = dao.personMedia(person.id, PERSON_QUERY_LIMIT)
            if (rows.size < 3) continue
            // One best photo per year, then a deterministic spread of at most six years.
            val byYear =
                rows
                    .map { it.dayTaken to it }
                    .groupBy { MemoryWindows.dateOf(it.first).year }
                    .toSortedMap()
            if (byYear.size < 2) continue
            val years = byYear.keys.toList()
            val sampled =
                if (years.size <= MAX_PERSON_YEARS) years else spread(years, MAX_PERSON_YEARS)
            val items = buildList {
                for (year in sampled) {
                    val best = byYear.getValue(year).sortedByDescending { it.first }.first().second
                    val media = dao.mediaOnDay(best.dayTaken, PER_YEAR_QUERY)
                    val match = media.firstOrNull { it.mediaId == best.mediaId }
                    if (match != null) add(toCandidateItem(match))
                }
            }
            if (items.size < 3 || items.map { it.dayTaken }.distinct().size < 2) continue
            val name = person.name?.trim().orEmpty()
            if (name.isEmpty()) continue
            val first: Int
            val last: Int
            first = items.minOf { it.dayTaken }
            last = items.maxOf { it.dayTaken }
            val span = MemoryWindows.dateOf(first).year..MemoryWindows.dateOf(last).year
            out +=
                Candidate(
                    id = "person:${person.id}",
                    type = MemoryType.PersonOverYears,
                    windowKind = MemoryWindowKind.Years,
                    windowStartDay = first,
                    windowEndDay = last,
                    anchorYear = null,
                    title = name,
                    titleSource = MemoryTitleSource.Person,
                    subtitle =
                        "${span.first}–${span.last} · " + MemoryWindows.itemCountLabel(items.size),
                    ranking = 900 + span.count() * 10 + items.size,
                    approximateDate = false,
                    items = items,
                    subjects = listOf(person.id),
                    coverMode = MemoryCoverMode.Crop,
                )
        }
        return out
    }

    // ---- helpers ----------------------------------------------------------------------------

    private suspend fun bucketCounts(days: List<Int>): Map<Int, Int> {
        if (days.isEmpty()) return emptyMap()
        val out = HashMap<Int, Int>(days.size)
        for (chunk in days.distinct().chunked(800)) {
            val rows: List<MemoryBucketCountRow> =
                dao.bucketCounts(MemoryBucketEntity.KIND_ELIGIBLE, chunk)
            for (row in rows) out[row.day] = row.count
        }
        return out
    }

    private fun toCandidateItem(row: MemoryMediaRow): CandidateItem =
        CandidateItem(
            mediaId = row.mediaId,
            uri = row.uri,
            kind = row.kind,
            durationMillis = row.durationMillis ?: 0,
            revision = row.revision,
            orientationDegrees = row.orientationDegrees,
            sortTakenMillis = row.sortTakenMillis,
            dayTaken = row.dayTaken,
            widthPx = row.widthPx,
            heightPx = row.heightPx,
            favorite = row.favorite,
        )

    /** Best frames per year, years newest first. Quality is resolution plus a favourite nudge. */
    private fun bestPerYear(
        rows: List<CandidateItem>,
        perYear: Int,
        maxTotal: Int,
    ): List<CandidateItem> {
        if (rows.isEmpty()) return emptyList()
        val byYear = rows.groupBy { MemoryWindows.dateOf(it.dayTaken).year }
        val out = ArrayList<CandidateItem>(maxTotal)
        for (year in byYear.keys.sortedDescending()) {
            val best = byYear.getValue(year).sortedWith(qualityOrder).take(perYear)
            out += best
            if (out.size >= maxTotal) break
        }
        return out.take(maxTotal)
    }

    private val qualityOrder: Comparator<CandidateItem> =
        compareByDescending<CandidateItem> { it.favorite }
            .thenByDescending { it.pixels }
            .thenByDescending { it.sortTakenMillis }
            .thenBy { it.mediaId }

    /**
     * Groups a window into events by capture gap, keeps the largest events when there are too many,
     * then returns them chronologically. A gap is a real stillness, not a heuristic topic.
     */
    private fun coherentEvents(
        rows: List<CandidateItem>,
        gapMs: Long,
        maxEvents: Int,
        perEvent: Int,
        maxItems: Int,
    ): List<CandidateItem> {
        if (rows.isEmpty()) return emptyList()
        val sorted = rows.sortedBy { it.sortTakenMillis }
        val groups = ArrayList<MutableList<CandidateItem>>()
        for (item in sorted) {
            val last = groups.lastOrNull()
            if (last == null || item.sortTakenMillis - last.last().sortTakenMillis > gapMs) {
                groups += mutableListOf(item)
            } else {
                last += item
            }
        }
        val chosen =
            if (groups.size <= maxEvents) groups
            else
                groups
                    .sortedWith(compareByDescending<MutableList<CandidateItem>> { it.size })
                    .take(maxEvents)
        val out = ArrayList<CandidateItem>(maxItems)
        for (group in chosen.sortedBy { it.first().sortTakenMillis }) {
            val ordered =
                if (group.size <= perEvent) group
                else group.sortedWith(qualityOrder).take(perEvent).sortedBy { it.sortTakenMillis }
            out += ordered
            if (out.size >= maxItems) break
        }
        return out.take(maxItems)
    }

    /** Deterministic year sample: always the first and last, then evenly spaced interior years. */
    private fun spread(years: List<Int>, count: Int): List<Int> {
        if (years.size <= count) return years
        val out = ArrayList<Int>(count)
        out += years.first()
        out += years.last()
        val step = (years.size - 1).toDouble() / (count - 1).toDouble()
        for (i in 1 until count - 1) {
            val index = Math.round(i * step).toInt().coerceIn(1, years.size - 2)
            if (!out.contains(years[index])) out += years[index]
        }
        return out.distinct().sorted()
    }

    private companion object {
        const val MAX_ANNIVERSARY_YEARS = 6
        const val MAX_NEARBY_YEARS = 4
        const val PER_YEAR_QUERY = 24
        const val PER_YEAR_ITEMS = 8
        const val MAX_ANNIVERSARY_ITEMS = 40
        const val WEEK_QUERY_LIMIT = 240
        const val MONTH_QUERY_LIMIT = 600
        const val MAX_WEEK_EVENTS = 8
        const val MAX_MONTH_EVENTS = 12
        val EVENT_GAP_MS: Long = TimeUnit.HOURS.toMillis(6)
        const val MAX_PEOPLE = 12
        const val MAX_PERSON_YEARS = 6
        const val PERSON_QUERY_LIMIT = 400
    }
}
