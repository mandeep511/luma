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
    fun anUncompletedGenerationStillObeysTheBatchCapacity() {
        assertTrue(PeopleRebuildPolicy.shouldRun(false, 0, 12000))
        assertFalse(PeopleRebuildPolicy.shouldRun(false, 0, 12001))
    }
}
