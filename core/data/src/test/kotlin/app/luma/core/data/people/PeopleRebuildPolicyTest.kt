package app.luma.core.data.people

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleRebuildPolicyTest {
    @Test
    fun deletionsAndLargeLibrariesWithBoundedComparableEvidenceAreHandled() {
        assertTrue(PeopleRebuildPolicy.shouldRun(true, 6976, 6975, 5913))
        assertTrue(PeopleRebuildPolicy.shouldRun(true, 15000, 16000, 7000))
    }

    @Test
    fun growthPastTheOldSixThousandCutoffStillRefines() {
        assertTrue(PeopleRebuildPolicy.shouldRun(true, 5915, 6976))
        assertFalse(PeopleRebuildPolicy.shouldRun(true, 6976, 6977))
    }

    @Test
    fun smallGrowthIsALightRefreshAndABacklogIsAFullRebuild() {
        assertFalse(PeopleRebuildPolicy.lightRefresh(1_000, 1_049))
        assertTrue(PeopleRebuildPolicy.lightRefresh(1_000, 1_050))
        assertTrue(PeopleRebuildPolicy.lightRefresh(1_000, 1_399))
        assertFalse(PeopleRebuildPolicy.lightRefresh(1_000, 1_400))
        assertFalse(PeopleRebuildPolicy.lightRefresh(1_000, 1_000))
        assertFalse(PeopleRebuildPolicy.lightRefresh(1_000, 900))
    }

    @Test
    fun anUncompletedGenerationStillObeysTheBatchCapacity() {
        val capacity = PeopleRebuildPolicy.MAX_FACES.toLong()
        assertTrue(PeopleRebuildPolicy.shouldRun(false, 0, capacity))
        assertFalse(PeopleRebuildPolicy.shouldRun(false, 0, capacity + 1))
    }
}
