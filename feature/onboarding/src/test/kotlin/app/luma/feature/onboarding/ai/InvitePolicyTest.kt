package app.luma.feature.onboarding.ai

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class InvitePolicyTest {
    private val idle =
        InviteSignals(
            viewportCompletedAtMs = 1_000L,
            lastTouchAtMs = null,
            scrolling = false,
            sheetOpen = false,
            visiblePhotos = 12,
        )

    private fun at(now: Long, s: InviteSignals = idle, shown: Boolean = false) =
        inviteDecision(now, s, shownOnThisInstall = shown)

    @Test
    fun waitsForTheViewport() {
        assertEquals(InviteDecision.Wait, at(99_000, idle.copy(viewportCompletedAtMs = null)))
    }

    @Test
    fun showsExactly2400msAfterTheViewportWhenIdle() {
        assertEquals(InviteDecision.Wait, at(1_000 + 2_399))
        assertEquals(InviteDecision.Show, at(1_000 + 2_400))
    }

    @Test
    fun onceperInstall() {
        assertEquals(InviteDecision.Never, at(5_000, shown = true))
    }

    @Test
    fun recentTouchWaitsForA1200msIdleWindow() {
        val touched = idle.copy(lastTouchAtMs = 3_000)
        assertEquals(InviteDecision.Wait, at(3_400, touched))
        assertEquals(InviteDecision.Wait, at(4_199, touched))
        assertEquals(InviteDecision.Show, at(4_200, touched))
    }

    @Test
    fun scrollSheetOrNoPhotosWait() {
        assertEquals(InviteDecision.Wait, at(4_000, idle.copy(scrolling = true)))
        assertEquals(InviteDecision.Wait, at(4_000, idle.copy(sheetOpen = true)))
        assertEquals(InviteDecision.Wait, at(4_000, idle.copy(visiblePhotos = 0)))
    }

    @Test
    fun givesUpAfterTheWindow() {
        val busy = idle.copy(scrolling = true)
        assertEquals(InviteDecision.Wait, at(1_000 + 2_400 + 60_000, busy))
        assertEquals(InviteDecision.GiveUp, at(1_000 + 2_400 + 60_001, busy))
        // Even an idle moment after the window doesn't bring it back this session.
        assertEquals(InviteDecision.GiveUp, at(1_000 + 2_400 + 60_001))
        assertEquals(
            InviteDecision.GiveUp,
            inviteDecision(4_000, idle, shownOnThisInstall = false, gaveUpThisSession = true),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun awaitShowsOnTheFirstIdleWindowAfterTheDelay() = runTest {
        // Touching until t = 10 s; the first 1.2 s idle window then opens at 11.2 s.
        val signals = { idle.copy(lastTouchAtMs = minOf(currentTime, 10_000L)) }
        val d = awaitInviteDecision({ currentTime }, signals, shownOnThisInstall = false)
        assertEquals(InviteDecision.Show, d)
        assertEquals(true, currentTime in 11_200L..11_400L)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun awaitGivesUpWhenAlwaysBusy() = runTest {
        val d =
            awaitInviteDecision(
                { currentTime },
                { idle.copy(scrolling = true) },
                shownOnThisInstall = false,
            )
        assertEquals(InviteDecision.GiveUp, d)
    }
}
