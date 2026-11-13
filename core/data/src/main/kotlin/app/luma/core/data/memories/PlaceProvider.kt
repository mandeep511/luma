package app.luma.core.data.memories

import app.luma.core.database.dao.MemoriesDao
import app.luma.core.database.dao.MemoryLocatedRow
import app.luma.core.model.MemoriesPolicy
import app.luma.core.model.MemoryDetail
import app.luma.core.model.MemoryGeo
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Time-gap + EXIF-coordinate clustering. There is no network call and no reverse geocoder: a name
 * is used only when the catalog already carries one (`media_metadata.place_name`). Otherwise the
 * card is titled "Trip"/"Place" and exposes the centroid and window as structured [MemoryGeo].
 *
 * A trip is a coherent multi-day, away-from-usual cluster; a place is a recurring cluster across
 * years. Both are our transparent heuristics, not Google/Snapchat parity.
 */
internal class PlaceProvider(private val dao: MemoriesDao) {
    suspend fun candidates(today: LocalDate, policy: MemoriesPolicy): List<Candidate> {
        val endDay = MemoryWindows.dayOf(today)
        val tripStart = MemoryWindows.dayOf(today.minusDays(TRIP_SCAN_DAYS.toLong()))
        val placeStart = MemoryWindows.dayOf(today.minusDays(PLACE_SCAN_DAYS.toLong()))
        val tripRows = dao.locatedMedia(tripStart, endDay, LOCATED_LIMIT)
        val placeRows = dao.locatedMedia(placeStart, endDay, PLACE_LOCATED_LIMIT)
        if (tripRows.size < 3 && placeRows.size < PLACE_MIN_ITEMS) return emptyList()
        val points = tripRows.map(::toPoint).sortedBy { it.atMillis }
        val allPoints = placeRows.map(::toPoint).sortedBy { it.atMillis }
        val usual =
            if (allPoints.size >= USUAL_MIN_POINTS) {
                MemoryGeoMath.median(allPoints.map { it.lat }) to
                    MemoryGeoMath.median(allPoints.map { it.lon })
            } else {
                null
            }
        val trips = if (points.size >= 3) clusterTrips(points, usual) else emptyList()
        val tripIds = trips.flatMapTo(HashSet()) { trip -> trip.map { it.mediaId } }
        val candidates = ArrayList<Candidate>(trips.size + 4)
        candidates += trips.mapNotNull { trip -> tripCandidate(trip, policy) }
        candidates += placeCandidates(allPoints, tripIds, policy)
        return candidates
    }

    // ---- trips ------------------------------------------------------------------------------

    private fun clusterTrips(
        points: List<Located>,
        usual: Pair<Double, Double>?,
    ): List<List<Located>> {
        if (points.isEmpty()) return emptyList()
        val sessions = ArrayList<MutableList<Located>>()
        var current = ArrayList<Located>()
        for (point in points) {
            val last = current.lastOrNull()
            val newSession =
                last == null ||
                    point.atMillis - last.atMillis > SESSION_GAP_MS ||
                    MemoryGeoMath.distanceMeters(last.lat, last.lon, point.lat, point.lon) >
                        SESSION_MAX_JUMP_M
            if (newSession) {
                if (current.isNotEmpty()) sessions += current
                current = ArrayList()
            }
            current += point
        }
        if (current.isNotEmpty()) sessions += current
        if (sessions.isEmpty()) return emptyList()

        val merged = ArrayList<MutableList<Located>>()
        var trip = ArrayList<Located>()
        var tripCentroid: Pair<Double, Double>? = null
        for (session in sessions) {
            val centroid = MemoryGeoMath.centroid(session.map { it.lat to it.lon })
            val gap =
                if (trip.isEmpty()) Long.MAX_VALUE
                else session.first().atMillis - trip.last().atMillis
            val closeEnough =
                tripCentroid == null ||
                    MemoryGeoMath.distanceMeters(
                        centroid.first,
                        centroid.second,
                        tripCentroid.first,
                        tripCentroid.second,
                    ) <= TRIP_MERGE_DISTANCE_M
            if (trip.isNotEmpty() && gap <= TRIP_MERGE_GAP_MS && closeEnough) {
                trip += session
            } else {
                if (trip.isNotEmpty()) merged += trip
                trip = ArrayList(session)
            }
            tripCentroid = MemoryGeoMath.centroid(trip.map { it.lat to it.lon })
        }
        if (trip.isNotEmpty()) merged += trip

        return merged.filter { group ->
            val days = group.map { it.day }.distinct()
            if (days.size < 2 || group.size < 3) return@filter false
            val centroid = MemoryGeoMath.centroid(group.map { it.lat to it.lon })
            val awayFromUsual =
                usual != null &&
                    MemoryGeoMath.distanceMeters(
                        centroid.first,
                        centroid.second,
                        usual.first,
                        usual.second,
                    ) >= TRIP_MIN_AWAY_M
            val internalSpan = group.maxOf { a ->
                group.maxOf { b ->
                    MemoryGeoMath.distanceMeters(a.lat, a.lon, b.lat, b.lon)
                }
            }
            awayFromUsual || internalSpan >= TRIP_MIN_INTERNAL_SPAN_M
        }
    }

    private fun tripCandidate(points: List<Located>, policy: MemoriesPolicy): Candidate? {
        if (points.size < 3) return null
        val startDay = points.minOf { it.day }
        val endDay = points.maxOf { it.day }
        val centroid = MemoryGeoMath.centroid(points.map { it.lat to it.lon })
        val name = dominantName(points)
        val key = "trip:$startDay:${MemoryGeoMath.cellKey(centroid.first, centroid.second)}"
        val geo = MemoryGeo(key, centroid.first, centroid.second, name)
        if (geo.key in policy.blockedPlaces) return null
        if (name != null && MemoryGeoMath.nameKey(name) in policy.blockedPlaces) return null
        val members = bestPerDay(points, PER_DAY, TRIP_MEMBERS)
        if (members.size < 3) return null
        val days = points.map { it.day }.distinct().size
        val range = MemoryWindows.weekLabel(startDay, endDay)
        val title = if (name != null) "$name, $range" else "Trip"
        return Candidate(
            id = "trip:${startDay}:${MemoryGeoMath.cellKey(centroid.first, centroid.second)}",
            type = MemoryType.Trip,
            windowKind = MemoryWindowKind.Trip,
            windowStartDay = startDay,
            windowEndDay = endDay,
            anchorYear = null,
            title = title,
            titleSource = if (name != null) MemoryTitleSource.Place else MemoryTitleSource.Fallback,
            subtitle =
                if (name == null) "$range · ${members.size} items" else "${members.size} items",
            ranking = 800 + days * 10 + points.size.coerceAtMost(60),
            approximateDate = false,
            items = members,
            eventKey = key,
            coverId = bestFrame(points)?.mediaId,
            detail = MemoryDetail(geo = geo, totalItems = points.size),
        )
    }

    // ---- places -----------------------------------------------------------------------------

    private fun placeCandidates(
        points: List<Located>,
        tripIds: Set<Long>,
        policy: MemoriesPolicy,
    ): List<Candidate> {
        val grouped = LinkedHashMap<String, MutableList<Located>>()
        for (point in points) {
            if (point.mediaId in tripIds) continue
            val key = MemoryGeoMath.placeKey(point.name, point.lat, point.lon)
            grouped.getOrPut(key) { mutableListOf() } += point
        }
        val out = ArrayList<Candidate>(grouped.size)
        for ((key, group) in grouped) {
            if (group.size < PLACE_MIN_ITEMS) continue
            val days = group.map { it.day }.distinct()
            val years = group.map { MemoryWindows.dateOf(it.day).year }.distinct()
            if (years.size < 2 && days.size < 4) continue
            val centroid = MemoryGeoMath.centroid(group.map { it.lat to it.lon })
            val name = dominantName(group)
            val geoKey = key
            if (geoKey in policy.blockedPlaces) continue
            val members = bestPerYear(group, PLACE_PER_YEAR, PLACE_MEMBERS)
            if (members.size < PLACE_MIN_ITEMS) continue
            val label = if (name != null) name else "Place"
            val yearsLabel = MemoryWindows.yearLabel(group.map { it.day })
            out +=
                Candidate(
                    id = "place:$key",
                    type = MemoryType.Place,
                    windowKind = MemoryWindowKind.Years,
                    windowStartDay = group.minOf { it.day },
                    windowEndDay = group.maxOf { it.day },
                    anchorYear = null,
                    title = label,
                    titleSource =
                        if (name != null) MemoryTitleSource.Place else MemoryTitleSource.Fallback,
                    subtitle = "$yearsLabel · ${members.size} items",
                    ranking = 700 + years.size * 10 + group.size.coerceAtMost(80),
                    approximateDate = false,
                    items = members,
                    eventKey = "place:$key",
                    coverId = bestFrame(group)?.mediaId,
                    detail =
                        MemoryDetail(
                            geo = MemoryGeo(geoKey, centroid.first, centroid.second, name),
                            totalItems = group.size,
                        ),
                )
        }
        return out
    }

    // ---- helpers ----------------------------------------------------------------------------

    private fun toPoint(row: MemoryLocatedRow): Located =
        Located(
            mediaId = row.mediaId,
            uri = row.uri,
            kind = row.kind,
            durationMillis = row.durationMillis ?: 0,
            revision = row.revision,
            orientationDegrees = row.orientationDegrees,
            sortTakenMillis = row.sortTakenMillis,
            day = row.dayTaken,
            widthPx = row.widthPx,
            heightPx = row.heightPx,
            favorite = row.favorite,
            lat = row.latitude,
            lon = row.longitude,
            name = row.placeName?.trim()?.takeIf { it.isNotEmpty() },
            atMillis = row.sortTakenMillis,
        )

    /** An existing catalog name only; a coordinate-only cluster stays anonymous. */
    private fun dominantName(points: List<Located>): String? {
        val names = points.mapNotNull { it.name }
        if (names.isEmpty()) return null
        val top =
            names.groupingBy { it.lowercase(Locale.ROOT) }.eachCount().maxByOrNull { it.value }
                ?: return null
        if (top.value * 100 / points.size < NAME_SHARE_PERCENT) return null
        return names.first { it.lowercase(Locale.ROOT) == top.key }
    }

    private fun bestPerDay(points: List<Located>, perDay: Int, limit: Int): List<CandidateItem> {
        val byDay = points.groupBy { it.day }
        val out = ArrayList<CandidateItem>(limit)
        for (day in byDay.keys.sorted()) {
            out += byDay.getValue(day).sortedWith(frameOrder).take(perDay).map(::toItem)
            if (out.size >= limit) break
        }
        return out.take(limit)
    }

    private fun bestPerYear(points: List<Located>, perYear: Int, limit: Int): List<CandidateItem> {
        val byYear = points.groupBy { MemoryWindows.dateOf(it.day).year }
        val out = ArrayList<CandidateItem>(limit)
        for (year in byYear.keys.sortedDescending()) {
            out += byYear.getValue(year).sortedWith(frameOrder).take(perYear).map(::toItem)
            if (out.size >= limit) break
        }
        return out.take(limit)
    }

    private fun bestFrame(points: List<Located>): Located? = points.minWithOrNull(frameOrder)

    private val frameOrder: Comparator<Located> =
        compareByDescending<Located> { it.favorite }
            .thenByDescending { it.widthPx.toLong() * it.heightPx.toLong() }
            .thenByDescending { it.sortTakenMillis }
            .thenBy { it.mediaId }

    private fun toItem(point: Located): CandidateItem =
        CandidateItem(
            mediaId = point.mediaId,
            uri = point.uri,
            kind = point.kind,
            durationMillis = point.durationMillis,
            revision = point.revision,
            orientationDegrees = point.orientationDegrees,
            sortTakenMillis = point.sortTakenMillis,
            dayTaken = point.day,
            widthPx = point.widthPx,
            heightPx = point.heightPx,
            favorite = point.favorite,
        )

    private data class Located(
        val mediaId: Long,
        val uri: String,
        val kind: Int,
        val durationMillis: Long,
        val revision: Long,
        val orientationDegrees: Int,
        val sortTakenMillis: Long,
        val day: Int,
        val widthPx: Int,
        val heightPx: Int,
        val favorite: Boolean,
        val lat: Double,
        val lon: Double,
        val name: String?,
        val atMillis: Long,
    )

    private companion object {
        const val TRIP_SCAN_DAYS = 730
        const val PLACE_SCAN_DAYS = 2_190
        const val LOCATED_LIMIT = 3_000
        const val PLACE_LOCATED_LIMIT = 4_000
        const val USUAL_MIN_POINTS = 8
        const val TRIP_MEMBERS = 40
        const val PER_DAY = 6
        const val PLACE_MIN_ITEMS = 6
        const val PLACE_PER_YEAR = 6
        const val PLACE_MEMBERS = 24
        const val NAME_SHARE_PERCENT = 60
        val SESSION_GAP_MS: Long = TimeUnit.HOURS.toMillis(18)
        val TRIP_MERGE_GAP_MS: Long = TimeUnit.HOURS.toMillis(48)
        const val SESSION_MAX_JUMP_M = 80_000.0
        const val TRIP_MERGE_DISTANCE_M = 200_000.0
        const val TRIP_MIN_AWAY_M = 50_000.0
        const val TRIP_MIN_INTERNAL_SPAN_M = 80_000.0
    }
}
