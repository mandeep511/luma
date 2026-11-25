package app.luma.core.data.people

import app.luma.core.database.dao.NearbyMediaRow
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleNearbyTest {
    @Test
    fun adjacentWindowsMergeAndGapsStaySeparate() {
        val minute = 60_000L
        val anchors =
            listOf(
                anchor(1, 10 * minute, axis(0)),
                anchor(2, 20 * minute, axis(1)),
                anchor(3, 90 * minute, axis(2)),
            )

        val ranges = PeopleNearby.mergedRanges(anchors, PeopleNearby.WINDOW_MINUTES * minute)

        assertEquals(2, ranges.size)
        assertEquals(-20 * minute, ranges[0].first)
        assertEquals(50 * minute, ranges[0].second)
        assertEquals(60 * minute, ranges[1].first)
        assertEquals(120 * minute, ranges[1].second)
    }

    @Test
    fun onlyCandidatesInsideAMergedWindowAreConsidered() {
        val minute = 60_000L
        val anchors =
            listOf(
                anchor(1, 10 * minute, axis(0)),
                anchor(2, 20 * minute, axis(1)),
            )
        val candidates =
            listOf(
                row(1, 11 * minute),
                row(2, 49 * minute),
                row(3, 51 * minute),
                row(4, 1_000 * minute),
            )

        val inside =
            PeopleNearby.inWindows(anchors, candidates, PeopleNearby.WINDOW_MINUTES * minute)

        assertEquals(listOf(1L, 2L), inside.map { it.id })
    }

    @Test
    fun strongVisualEvidenceNearAStrongAnchorIsIncluded() {
        val minute = 60_000L
        val anchors =
            listOf(
                anchor(10, 100 * minute, axis(0)),
                anchor(11, 200 * minute, axis(1)),
            )
        val candidates =
            listOf(
                row(1, 101 * minute),
                row(2, 202 * minute),
                row(3, 103 * minute),
                row(4, 500 * minute),
            )
        val vectors =
            mapOf(
                1L to axis(0), // same scene as the anchor, 1 min later
                2L to axis(1), // same scene as the other anchor
                3L to blend(0, 1, .90f), // below the 0.97 floor
                4L to axis(0), // same vector, but far outside the window
            )

        val scored = PeopleNearby.score(anchors, candidates, vectors)

        assertEquals(listOf(1L, 2L), scored.map { it.mediaId })
        assertTrue(scored.all { it.similarity >= PeopleNearby.MIN_SIMILARITY })
    }

    @Test
    fun aDismissedPhotoIsNotIncludedAgain() {
        val minute = 60_000L
        val anchors = listOf(anchor(10, 100 * minute, axis(0)))
        val candidates = listOf(row(1, 101 * minute), row(2, 102 * minute))
        val vectors = mapOf(1L to axis(0), 2L to axis(0))

        val scored = PeopleNearby.score(anchors, candidates, vectors, excluded = setOf(1L))

        assertEquals(listOf(2L), scored.map { it.mediaId })
    }

    @Test
    fun missingOrStaleVectorsAreSkipped() {
        val minute = 60_000L
        val anchors = listOf(anchor(10, 100 * minute, axis(0)))
        val candidates = listOf(row(1, 101 * minute), row(2, 102 * minute))

        val scored = PeopleNearby.score(anchors, candidates, mapOf(1L to axis(0)))

        assertEquals(listOf(1L), scored.map { it.mediaId })
    }

    @Test
    fun quantizedVectorDecodesToUnitLengthOrNull() {
        val scales = FloatArray(PeopleNearby.DIMS) { 1f / 127f }
        val quant = ByteArray(PeopleNearby.DIMS)
        quant[0] = 127
        quant[1] = 127
        val vector = PeopleNearby.decode(quant, scales)
        assertNotNull(vector)
        val norm = sqrt(vector!!.fold(0f) { acc, v -> acc + v * v })
        assertEquals(1f, norm, 1e-4f)

        assertNull(PeopleNearby.decode(ByteArray(3), scales))
        assertNull(PeopleNearby.decode(quant, FloatArray(3)))
        assertNull(PeopleNearby.decode(ByteArray(PeopleNearby.DIMS), scales))
    }

    @Test
    fun scalesRequirePositiveFiniteValues() {
        val bytes = ByteArray(PeopleNearby.DIMS * 4)
        assertNull(PeopleNearby.decodeScales(bytes))
        val scales = PeopleNearby.decodeScales(ByteArray(PeopleNearby.DIMS * 4) { 1 })
        assertNotNull(scales)
    }

    @Test
    fun exclusionsRoundTripAndIgnoreCorruptTokens() {
        assertEquals(setOf(4L, 9L), PeopleNearby.parseExclusions("9, oops,4,,0,-1"))
        assertEquals("4,9", PeopleNearby.encodeExclusions(listOf(9, 4, 9, 0)))
        assertEquals(emptySet<Long>(), PeopleNearby.parseExclusions(null))
    }

    @Test
    fun lowerBoundIsTheFirstNotLess() {
        val times = longArrayOf(10, 20, 20, 30)
        assertEquals(0, PeopleNearby.lowerBound(times, 0))
        assertEquals(0, PeopleNearby.lowerBound(times, 10))
        assertEquals(1, PeopleNearby.lowerBound(times, 11))
        assertEquals(1, PeopleNearby.lowerBound(times, 20))
        assertEquals(3, PeopleNearby.lowerBound(times, 21))
        assertEquals(4, PeopleNearby.lowerBound(times, 99))
    }

    private fun anchor(mediaId: Long, time: Long, vector: FloatArray) =
        PeopleNearby.Anchor(mediaId, time, vector)

    private fun row(id: Long, time: Long) = NearbyMediaRow(id, time)

    /** A unit vector on one axis; [blend] creates a controlled cosine. */
    private fun axis(index: Int): FloatArray =
        FloatArray(PeopleNearby.DIMS) { if (it == index) 1f else 0f }

    private fun blend(a: Int, b: Int, cosine: Float): FloatArray {
        val out = FloatArray(PeopleNearby.DIMS)
        out[a] = 1f
        out[b] = sqrt(1f - cosine * cosine) / cosine
        val norm = sqrt(out[a] * out[a] + out[b] * out[b])
        out[a] /= norm
        out[b] /= norm
        return out
    }
}
