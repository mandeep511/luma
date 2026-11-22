package app.luma.feature.people.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Regrouping is a real state with two presentations: inline over a list, or the whole page. */
class PeopleRegroupingTest {
    @Test
    fun noRebuildLeavesTheNormalScreenAlone() {
        assertEquals(
            PeopleGroupingState(PeopleGroupingMode.None, faces = null),
            peopleGroupingState(listLoaded = true, stage = PeopleStage.UpToDate(8_957)),
        )
    }

    @Test
    fun aRebuildOverAnExistingListIsAnInlineLead() {
        assertEquals(
            PeopleGroupingState(PeopleGroupingMode.AboveGrid, faces = 5_703),
            peopleGroupingState(listLoaded = true, stage = PeopleStage.Regrouping(5_703)),
        )
    }

    @Test
    fun aRebuildBeforeTheFirstListIsTheFullPage() {
        assertEquals(
            PeopleGroupingState(PeopleGroupingMode.FullPage, faces = 5_703),
            peopleGroupingState(listLoaded = false, stage = PeopleStage.Regrouping(5_703)),
        )
    }

    @Test
    fun absentOrInvalidFaceCountsAreOmittedRatherThanShownAsZero() {
        assertNull(peopleGroupingState(listLoaded = true, stage = PeopleStage.Regrouping(0)).faces)
        assertNull(
            peopleGroupingState(listLoaded = false, stage = PeopleStage.Regrouping(-1)).faces
        )
    }
}
