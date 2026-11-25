package app.luma.core.data.people

import app.luma.core.database.dao.NearbyMediaRow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Opt-in "nearby photos" for one person.
 *
 * A photo is included when it was taken within [WINDOW_MINUTES] of a strong face anchor for that
 * person **and** its whole-image vector is at least [MIN_SIMILARITY] similar to one of the up to
 * [LOCAL_ANCHORS] nearest anchors in time. Only stored vectors are compared; no original image is
 * decoded and no face table is written. See `docs/research/people-nearby-2026-11-25.md` for the
 * holdout calibration and the visual audit behind these constants.
 *
 * The pass is deliberately conservative: photos already carrying this person's face are excluded
 * at the query, and a candidate with another person's face is not automatically rejected (group
 * photos are legitimate) — the visual evidence has to carry it. Called only while the user's
 * preference is on, and its result is display-only; turning the preference off restores the exact
 * face-only album.
 */
internal object PeopleNearby {
    const val WINDOW_MINUTES = 30
    const val MIN_SIMILARITY = .97f
    const val MIN_ANCHOR_FACE_PX = 64
    const val MIN_ANCHOR_QUALITY = .85f
    const val LOCAL_ANCHORS = 8
    const val MAX_INCLUDED = 5_000
    const val DIMS = 256

    /** [Long.MIN_VALUE] is the catalog's undated key; nearby inference needs a real time. */
    const val UNDATED = Long.MIN_VALUE

    private const val MILLIS_PER_MINUTE = 60_000L

    data class Anchor(val mediaId: Long, val time: Long, val vector: FloatArray)

    data class Scored(val mediaId: Long, val time: Long, val similarity: Float)

    /**
     * Candidates inside at least one merged `anchor ± window` interval. Equal or adjacent intervals
     * are merged so a burst is visited once, never once per anchor. [candidates] must be sorted by
     * [NearbyMediaRow.sortKey] descending; [anchors] by time ascending.
     */
    fun inWindows(
        anchors: List<Anchor>,
        candidates: List<NearbyMediaRow>,
        windowMillis: Long = WINDOW_MINUTES * MILLIS_PER_MINUTE,
    ): List<NearbyMediaRow> {
        if (anchors.isEmpty() || candidates.isEmpty()) return emptyList()
        val ranges = mergedRanges(anchors, windowMillis)
        val starts = LongArray(ranges.size) { ranges[it].first }
        val out = ArrayList<NearbyMediaRow>(min(candidates.size, 512))
        for (candidate in candidates) {
            val time = candidate.sortKey
            var lo = 0
            var hi = starts.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (starts[mid] <= time) lo = mid + 1 else hi = mid
            }
            val index = lo - 1
            if (index >= 0 && time <= ranges[index].second) out += candidate
        }
        return out
    }

    /** Merged inclusive `[start, end]` ranges, in ascending order. Visible for tests. */
    fun mergedRanges(anchors: List<Anchor>, windowMillis: Long): List<Pair<Long, Long>> {
        if (anchors.isEmpty()) return emptyList()
        val sorted = anchors.sortedBy { it.time }
        val ranges = ArrayList<Pair<Long, Long>>(min(sorted.size, 64))
        var start = sorted[0].time - windowMillis
        var end = sorted[0].time + windowMillis
        for (anchor in sorted.drop(1)) {
            val nextStart = anchor.time - windowMillis
            val nextEnd = anchor.time + windowMillis
            if (nextStart <= end) {
                if (nextEnd > end) end = nextEnd
            } else {
                ranges += start to end
                start = nextStart
                end = nextEnd
            }
        }
        ranges += start to end
        return ranges
    }

    /**
     * Scores [candidates] against the nearest anchors in time and keeps the strong ones. [vectors]
     * holds normalized whole-image vectors; a candidate without a current vector is skipped.
     * [excluded] are the durable per-person dismissals.
     */
    fun score(
        anchors: List<Anchor>,
        candidates: List<NearbyMediaRow>,
        vectors: Map<Long, FloatArray>,
        excluded: Set<Long> = emptySet(),
    ): List<Scored> {
        if (anchors.isEmpty() || candidates.isEmpty()) return emptyList()
        val sorted = anchors.sortedBy { it.time }
        val times = LongArray(sorted.size) { sorted[it].time }
        val out = ArrayList<Scored>(min(candidates.size, 256))
        val windowMillis = WINDOW_MINUTES * MILLIS_PER_MINUTE
        for (candidate in candidates) {
            if (candidate.id in excluded) continue
            val vector = vectors[candidate.id] ?: continue
            if (vector.size < DIMS) continue
            val i = lowerBound(times, candidate.sortKey)
            var lo = (i - LOCAL_ANCHORS / 2).coerceAtLeast(0)
            var hi = (i + LOCAL_ANCHORS / 2).coerceAtMost(sorted.size)
            if (hi - lo < LOCAL_ANCHORS) {
                if (lo == 0) hi = min(sorted.size, LOCAL_ANCHORS)
                else if (hi == sorted.size) lo = (sorted.size - LOCAL_ANCHORS).coerceAtLeast(0)
            }
            var best = -1f
            var nearestGap = Long.MAX_VALUE
            for (j in lo until hi) {
                val anchor = sorted[j]
                val gap = abs(anchor.time - candidate.sortKey)
                if (gap < nearestGap) nearestGap = gap
                val similarity = dot(vector, anchor.vector)
                if (similarity > best) best = similarity
            }
            if (nearestGap > windowMillis) continue
            if (best >= MIN_SIMILARITY) {
                out += Scored(candidate.id, candidate.sortKey, best)
            }
        }
        if (out.size <= MAX_INCLUDED) return out
        out.sortWith(compareByDescending<Scored> { it.time }.thenByDescending { it.mediaId })
        return out.subList(0, MAX_INCLUDED)
    }

    /** Decodes one quantized image vector to a normalized float vector, or null when unusable. */
    fun decode(quant: ByteArray, scales: FloatArray): FloatArray? {
        if (quant.size < DIMS || scales.size < DIMS) return null
        val value = FloatArray(DIMS)
        var normSquared = 0f
        for (d in 0 until DIMS) {
            val v = quant[d].toFloat() * scales[d]
            value[d] = v
            normSquared += v * v
        }
        if (normSquared <= 0f) return null
        val inverse = 1f / sqrt(normSquared)
        for (d in 0 until DIMS) value[d] *= inverse
        return value
    }

    /** Little-endian float32 scales written by [app.luma.core.data.search.FlatVectorIndex]. */
    fun decodeScales(bytes: ByteArray): FloatArray? {
        if (bytes.size < DIMS * 4) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val scales = FloatArray(DIMS)
        for (d in 0 until DIMS) {
            val value = buffer.float
            if (!value.isFinite() || value <= 0f) return null
            scales[d] = value
        }
        return scales
    }

    /** First index with `times[index] >= value` (times ascending). */
    fun lowerBound(times: LongArray, value: Long): Int {
        var lo = 0
        var hi = times.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] < value) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return -1f
        var sum = 0f
        for (d in a.indices) sum += a[d] * b[d]
        return sum
    }

    /** A parsed nearby dismissal list is a plain media-id set. Blank/corrupt tokens are ignored. */
    fun parseExclusions(value: String?): Set<Long> {
        if (value.isNullOrBlank()) return emptySet()
        val out = HashSet<Long>()
        for (part in value.split(',')) {
            part.trim().toLongOrNull()?.takeIf { it > 0L }?.let(out::add)
        }
        return out
    }

    fun encodeExclusions(ids: Collection<Long>): String =
        ids.asSequence().filter { it > 0L }.distinct().sorted().joinToString(",")
}
