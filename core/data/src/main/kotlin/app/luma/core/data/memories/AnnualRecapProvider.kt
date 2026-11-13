package app.luma.core.data.memories

import app.luma.core.database.dao.MemoriesDao
import app.luma.core.database.dao.MemoryMediaRow
import app.luma.core.database.dao.SourceDao
import app.luma.core.model.MemoriesPolicy
import app.luma.core.model.MemoryDetail
import app.luma.core.model.MemoryStats
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import app.luma.core.model.SourceAccess
import java.time.LocalDate

/**
 * A finite year: real counts, real days, places only when derivable, named people only when the
 * user consented. In season from 15 December (year-to-date, labelled "so far") through 31 January
 * (the completed previous year). No persona, colour or life-event claim.
 */
internal class AnnualRecapProvider(
    private val dao: MemoriesDao,
    private val sources: SourceDao,
) {
    suspend fun candidate(
        today: LocalDate,
        policy: MemoriesPolicy,
        peopleConsent: Boolean,
    ): Candidate? {
        val season = season(today) ?: return null
        val start = LocalDate.of(season.year, 1, 1)
        val end = if (season.toDate) today else LocalDate.of(season.year, 12, 31)
        val startDay = MemoryWindows.dayOf(start)
        val endDay = MemoryWindows.dayOf(end)
        val stats = dao.yearStats(startDay, endDay)
        if (stats.photos + stats.videos == 0) return null

        val rows = dao.mediaInRangeRecent(startDay, endDay, MEMBER_LIMIT)
        if (rows.isEmpty()) return null
        val members = bestPerMonth(rows)
        if (members.isEmpty()) return null

        val partial =
            stats.inaccessible > 0 || sources.all().any { it.access != SourceAccess.Full.ordinal }

        val places = placeCount(startDay, endDay, policy)
        val peopleRows =
            if (peopleConsent) dao.yearPeople(startDay, endDay, PEOPLE_LIMIT) else emptyList()
        val blocked =
            policy.personBlocks
                .filter { it.mode == app.luma.core.model.MemoryHideMode.Block }
                .map { it.personId.value }
                .toSet()
        val personIds = peopleRows.map { it.personId }.filterNot { it in blocked }.distinct()
        val people = if (peopleConsent && peopleRows.size < PEOPLE_LIMIT) personIds.size else null
        val itemCount = stats.photos + stats.videos
        val coverage = buildString {
            append("Based on ")
            append(itemCount)
            append(if (itemCount == 1) " item dated " else " items dated ")
            append(season.year)
            append('.')
            if (partial) append(" Some photos are not available.")
        }
        val memoryStats =
            MemoryStats(
                photoCount = stats.photos,
                videoCount = stats.videos,
                dayCount = stats.days,
                placeCount = places,
                personCount = people,
                partial = partial,
                coverage = coverage,
            )
        val subtitle = buildString {
            append(itemCount)
            append(" items · ")
            append(stats.days)
            append(if (stats.days == 1) " day" else " days")
            places?.let { append(if (it == 1) " · 1 place" else " · $it places") }
            people?.let { append(if (it == 1) " · 1 person" else " · $it people") }
            if (partial) append(" · partial")
        }
        return Candidate(
            id = "annual:${season.year}",
            type = MemoryType.AnnualRecap,
            windowKind = MemoryWindowKind.Year,
            windowStartDay = startDay,
            windowEndDay = endDay,
            anchorYear = season.year,
            title = if (season.toDate) "${season.year} so far" else "${season.year}, in review",
            titleSource = MemoryTitleSource.Date,
            subtitle = subtitle,
            ranking = 1_200 + stats.days.coerceAtMost(100),
            approximateDate = false,
            items = members,
            subjects = personIds,
            eventKey = "annual:${season.year}",
            detail = MemoryDetail(stats = memoryStats, totalItems = itemCount),
        )
    }

    private fun season(today: LocalDate): Season? =
        when {
            today.monthValue == 12 && today.dayOfMonth >= 15 -> Season(today.year, toDate = true)
            today.monthValue == 1 -> Season(today.year - 1, toDate = false)
            else -> null
        }

    private fun bestPerMonth(rows: List<MemoryMediaRow>): List<CandidateItem> {
        val byMonth = LinkedHashMap<Int, MemoryMediaRow>()
        for (row in rows) {
            val key = MemoryWindows.monthOf(row.dayTaken)
            val previous = byMonth[key]
            if (previous == null || better(row, previous)) byMonth[key] = row
        }
        return byMonth.values.sortedBy { it.dayTaken }.take(12).map(::toItem)
    }

    private fun better(a: MemoryMediaRow, b: MemoryMediaRow): Boolean =
        compareByDescending<MemoryMediaRow> { it.favorite }
            .thenByDescending { it.widthPx.toLong() * it.heightPx.toLong() }
            .thenByDescending { it.sortTakenMillis }
            .thenBy { it.mediaId }
            .let { it.compare(a, b) < 0 }

    /**
     * Distinct named or coordinate-cell places in the year; null when the bounded read is partial.
     */
    private suspend fun placeCount(
        startDay: Int,
        endDay: Int,
        policy: MemoriesPolicy,
    ): Int? {
        val located = dao.locatedMedia(startDay, endDay, LOCATED_LIMIT)
        if (located.isNotEmpty()) {
            if (located.size >= LOCATED_LIMIT) return null
            return located
                .map {
                    MemoryGeoMath.placeKey(it.placeName, it.latitude, it.longitude)
                }
                .filterNot { it in policy.blockedPlaces }
                .distinct()
                .size
        }
        val names = dao.yearPlaceNames(startDay, endDay, PLACE_LIMIT)
        if (names.isEmpty() || names.size >= PLACE_LIMIT) return null
        return names
            .map { MemoryGeoMath.nameKey(it.placeName) }
            .filterNot { it in policy.blockedPlaces }
            .distinct()
            .size
    }

    private fun toItem(row: MemoryMediaRow): CandidateItem =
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

    private data class Season(val year: Int, val toDate: Boolean)

    private companion object {
        const val MEMBER_LIMIT = 1_000
        const val LOCATED_LIMIT = 2_000
        const val PLACE_LIMIT = 100
        const val PEOPLE_LIMIT = 500
    }
}
