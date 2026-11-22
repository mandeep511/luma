package app.luma.feature.search.explore

import app.luma.core.model.FaceLearning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Explore's People card follows the same real rebuild signal and omits an absent count. */
class ExplorePeopleGroupingTest {
    @Test
    fun ordinaryStateIsNotARebuild() {
        assertEquals(
            ExplorePeopleGrouping(regrouping = false, faces = null),
            explorePeopleGrouping(FaceLearning(detected = 8_957, learned = 5_703)),
        )
    }

    @Test
    fun aRebuildCarriesTheRealLearnedCount() {
        assertEquals(
            ExplorePeopleGrouping(regrouping = true, faces = 5_703),
            explorePeopleGrouping(FaceLearning(8_957, 5_703, regrouping = true)),
        )
    }

    @Test
    fun aZeroCountIsOmittedRatherThanShown() {
        val state = explorePeopleGrouping(FaceLearning(0, 0, regrouping = true))
        assertEquals(true, state.regrouping)
        assertNull(state.faces)
    }
}
