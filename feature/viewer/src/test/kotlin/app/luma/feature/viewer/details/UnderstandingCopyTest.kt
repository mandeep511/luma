package app.luma.feature.viewer.details

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnderstandingCopyTest {
    private val copy = DetailsCopy()

    @Test
    fun queuedAndWorkingNeverClaimUnderstanding() {
        val queued = copy.understandingLine(PhotoUnderstanding.Queued)!!
        val working = copy.understandingLine(PhotoUnderstanding.Working)!!
        assertTrue(queued.startsWith("Queued."))
        assertTrue(working.contains("queue"))
        assertTrue(!queued.contains("saved", ignoreCase = true))
        assertTrue(!working.contains("saved", ignoreCase = true))
    }

    @Test
    fun onlyACommittedIndexIsDone() {
        assertNull(copy.understandingLine(PhotoUnderstanding.Idle))
        assertEquals("Visual index saved on this phone.", copy.understandingLine(PhotoUnderstanding.Done))
    }

    @Test
    fun blockersNameTheReasonAndSetupStatesAreActionable() {
        assertEquals(
            "The on-device runtime isn't connected right now. Try again.",
            copy.understandingLine(
                PhotoUnderstanding.Failed(UnderstandFailure.RuntimeUnavailable)
            ),
        )
        assertEquals(
            "Photo understanding is off. Turn it on in AI & search.",
            copy.understandingLine(PhotoUnderstanding.NeedsConsent),
        )
        assertEquals(
            "The search model isn't ready on this phone. Set it up in AI & search.",
            copy.understandingLine(PhotoUnderstanding.NeedsModel),
        )
        assertNotNull(
            copy.understandingLine(PhotoUnderstanding.Failed(UnderstandFailure.NotEligible))
        )
    }
}
