package app.luma.core.data.memories

import app.luma.core.database.dao.MemoriesDao
import app.luma.core.database.dao.ThemeObjectRow
import app.luma.core.model.MemoriesPolicy
import app.luma.core.model.MemoryDetail
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import java.time.LocalDate

/**
 * Themed memories from **existing object labels only** (COCO classes from `media_objects`), with a
 * conservative score floor and the semantic document verdict as a safety veto. No theme is invented
 * from an untagged photo; a low-confidence theme keeps its neutral date title.
 */
internal class ThemedProvider(private val dao: MemoriesDao) {
    suspend fun candidates(today: LocalDate, policy: MemoriesPolicy): List<Candidate> {
        if (!policy.isTypeEnabled(MemoryType.Themed)) return emptyList()
        val endDay = MemoryWindows.dayOf(today)
        val startDay = MemoryWindows.dayOf(today.minusDays(SCAN_DAYS.toLong()))
        val rows =
            dao.themeObjects(
                labels = MemoryThemes.labels.toList(),
                floor = SCORE_FLOOR,
                startDay = startDay,
                endDay = endDay,
                limit = OBJECT_LIMIT,
            )
        if (rows.isEmpty()) return emptyList()

        val byTheme = HashMap<String, MutableMap<Long, ThemeObjectRow>>()
        for (row in rows) {
            val theme = MemoryThemes.all.firstOrNull { row.label in it.labels } ?: continue
            val media = byTheme.getOrPut(theme.id) { LinkedHashMap() }
            val previous = media[row.mediaId]
            if (previous == null || row.bestScore > previous.bestScore) media[row.mediaId] = row
        }
        val out = ArrayList<Candidate>(byTheme.size)
        for (theme in MemoryThemes.all) {
            val media = byTheme[theme.id] ?: continue
            if (media.size < MIN_ITEMS) continue
            val picked = diverse(media.values.toList())
            if (picked.size < MIN_ITEMS) continue
            val confidence = media.values.map { it.bestScore }.average().toFloat().coerceIn(0f, 1f)
            val confident = media.size >= CONFIDENT_ITEMS && confidence >= CONFIDENCE_FLOOR
            val years = MemoryWindows.yearLabel(picked.map { it.dayTaken })
            val title = if (confident) theme.label else "Photos from $years"
            out +=
                Candidate(
                    id = "theme:${theme.id}",
                    type = MemoryType.Themed,
                    windowKind = MemoryWindowKind.Years,
                    windowStartDay = picked.minOf { it.dayTaken },
                    windowEndDay = picked.maxOf { it.dayTaken },
                    anchorYear = null,
                    title = title,
                    titleSource =
                        if (confident) MemoryTitleSource.Theme else MemoryTitleSource.Fallback,
                    subtitle = "${picked.size} items · $years",
                    ranking = 600 + years.split(',').size * 10 + picked.size,
                    approximateDate = false,
                    items = picked.map(::toItem),
                    eventKey = "theme:${theme.id}",
                    coverId = picked.maxByOrNull { it.bestScore }?.mediaId,
                    detail =
                        MemoryDetail(
                            theme = MemoryThemes.info(theme, confidence),
                            totalItems = media.size,
                        ),
                )
        }
        return out
    }

    /** Two best frames per year, then chronological; never lets one year dominate the card. */
    private fun diverse(rows: List<ThemeObjectRow>): List<ThemeObjectRow> {
        val byYear = rows.groupBy { MemoryWindows.dateOf(it.dayTaken).year }
        val out = ArrayList<ThemeObjectRow>(MAX_ITEMS)
        for (year in byYear.keys.sortedDescending()) {
            out += byYear.getValue(year).sortedWith(frameOrder).take(PER_YEAR)
            if (out.size >= MAX_ITEMS) break
        }
        return out.take(MAX_ITEMS).sortedBy { it.dayTaken }
    }

    private val frameOrder: Comparator<ThemeObjectRow> =
        compareByDescending<ThemeObjectRow> { it.bestScore }
            .thenByDescending { it.widthPx.toLong() * it.heightPx.toLong() }
            .thenByDescending { it.sortTakenMillis }
            .thenBy { it.mediaId }

    private fun toItem(row: ThemeObjectRow): CandidateItem =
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

    private companion object {
        const val SCAN_DAYS = 2_190
        const val OBJECT_LIMIT = 1_500
        const val MIN_ITEMS = 4
        const val CONFIDENT_ITEMS = 4
        const val MAX_ITEMS = 12
        const val PER_YEAR = 2
        const val SCORE_FLOOR = 0.45f
        const val CONFIDENCE_FLOOR = 0.55f
    }
}
