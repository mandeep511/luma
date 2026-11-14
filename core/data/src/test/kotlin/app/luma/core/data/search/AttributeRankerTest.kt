package app.luma.core.data.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Calibration from the owner's 1,050-vector index (SEARCH_PROBE, 14 Nov 2026). The full-phrase
 * scores are almost tied (0.69–0.73); only the independent colour/item bands separate a black
 * t-shirt from a teal t-shirt (colour ratio 0.858, item 0.998) or a black object (1.000/0.856).
 */
class AttributeRankerTest {
    private fun score(id: Long, full: Float, colour: Float, item: Float) =
        AttributeRanker.Score(id, full, colour, item)

    private val ownerTop = listOf(
        score(964, 0.7267f, 0.6749f, 0.7168f), // black t-shirt
        score(992, 0.7242f, 0.6741f, 0.7027f), // black t-shirt
        score(995, 0.7127f, 0.6961f, 0.6890f), // black t-shirt
        score(991, 0.7098f, 0.6633f, 0.7080f), // black t-shirt
        score(965, 0.7077f, 0.6759f, 0.7164f), // black t-shirt
        score(1012, 0.7011f, 0.6284f, 0.7583f), // t-shirt, not black
        score(1001, 0.6993f, 0.6715f, 0.6963f), // black t-shirt
        score(546, 0.6986f, 0.6271f, 0.7046f), // black-ish, not a t-shirt
        score(547, 0.6907f, 0.6269f, 0.7014f), // black-ish, not a t-shirt
        score(602, 0.6881f, 0.7325f, 0.6502f), // any black object
    )

    @Test
    fun bothBandsMustHold() {
        val ranked = AttributeRanker.rankScores(ownerTop, limit = 20)
        assertEquals(listOf(965L, 964L, 992L, 1001L, 995L, 991L), ranked.map { it.mediaId })
        assertTrue(ranked.all { it.colourRatio >= AttributeRanker.FLOOR_RATIO })
        assertTrue(ranked.all { it.itemRatio >= AttributeRanker.FLOOR_RATIO })
        assertTrue(ranked.none { it.mediaId in setOf(1012L, 546L, 547L, 602L) })
    }

    @Test
    fun limitAndEmptyInputs() {
        assertEquals(2, AttributeRanker.rankScores(ownerTop, limit = 2).size)
        assertTrue(AttributeRanker.rankScores(emptyList(), limit = 10).isEmpty())
        assertTrue(AttributeRanker.rankScores(ownerTop, limit = 0).isEmpty())
    }
}
