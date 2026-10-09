package app.luma.feature.onboarding.ai

import app.luma.core.model.MediaAccessLevel
import app.luma.feature.onboarding.access.level
import app.luma.feature.onboarding.flow.AccessOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadyMomentsTest {
    private fun understanding(understood: Int, accessible: Int = 8_000, first: Boolean = false) =
        IndexProgress(
            phase = IndexPhase.Understanding,
            understood = understood,
            accessible = accessible,
            firstIndexComplete = first,
            charging = true,
        )

    @Test
    fun nothingBeforeConsent() {
        assertEquals(Moment.None, nextMoment(IndexProgress.Off, false, false))
    }

    @Test
    fun readyOnceAQuarterIsUnderstood() {
        assertEquals(Moment.None, nextMoment(understanding(1_999), false, false))
        assertEquals(Moment.Ready, nextMoment(understanding(2_000), false, false))
    }

    @Test
    fun readyIsDeliveredOnce() {
        assertEquals(
            Moment.None,
            nextMoment(understanding(5_000), readyDelivered = true, doneDelivered = false),
        )
    }

    @Test
    fun doneWinsOverReady_andIsDeliveredOnce() {
        val done =
            IndexProgress(
                IndexPhase.Done,
                understood = 8_000,
                accessible = 8_000,
                firstIndexComplete = true,
            )
        assertEquals(Moment.Done, nextMoment(done, false, false))
        assertEquals(Moment.Done, nextMoment(done, true, false))
        assertEquals(Moment.None, nextMoment(done, true, true))
    }

    @Test
    fun noReadyAfterDone() {
        assertEquals(Moment.None, nextMoment(understanding(6_000, first = true), false, true))
    }

    @Test
    fun outcomeLevels() {
        assertEquals(MediaAccessLevel.Full, AccessOutcome.Full.level())
        assertEquals(MediaAccessLevel.Partial, AccessOutcome.Partial.level())
        assertEquals(MediaAccessLevel.None, AccessOutcome.Blocked.level())
        assertEquals(MediaAccessLevel.None, AccessOutcome.Denied.level())
    }
}
