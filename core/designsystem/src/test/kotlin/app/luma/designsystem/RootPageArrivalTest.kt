package app.luma.designsystem

import app.luma.designsystem.foundation.PageArrivalRequest
import app.luma.designsystem.foundation.pageArrivalFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootPageArrivalTest {
    @Test fun anActivationCanOnlyAnimateOnceEvenIfItsPageIsRecreated() {
        val request = PageArrivalRequest()
        assertTrue(request.claim())
        assertFalse(request.claim())
        assertFalse(request.claim())
    }

    @Test fun reducedMotionNeverMovesTheBody() {
        for (progress in listOf(0f, .25f, .75f, 1f)) {
            assertEquals(0f, pageArrivalFrame(progress, reduced = true).liftFraction)
        }
    }

    @Test fun theFinishedBodyIsOpaqueAndAtRest() {
        val frame = pageArrivalFrame(1f, reduced = false)
        assertEquals(1f, frame.alpha)
        assertEquals(0f, frame.liftFraction)
    }

    @Test
    fun fullMotionFadesWithoutMovingThePage() {
        val frame = pageArrivalFrame(0f, reduced = false)
        assertEquals(.92f, frame.alpha)
        assertEquals("the entrance must never translate the page", 0f, frame.liftFraction)
    }

    @Test
    fun everyProgressLeavesThePageInPlace() {
        for (progress in listOf(0f, .1f, .5f, .9f, 1f)) {
            assertEquals(0f, pageArrivalFrame(progress, reduced = false).liftFraction)
        }
    }
}