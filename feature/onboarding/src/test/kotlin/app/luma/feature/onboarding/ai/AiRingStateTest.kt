package app.luma.feature.onboarding.ai

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRingStateTest {
    private val understanding =
        IndexProgress(
            IndexPhase.Understanding,
            downloadedMb = 388,
            understood = 2_555,
            accessible = 8_240,
            charging = true,
        )

    @Test
    fun readyAtFollowsTheSpec() {
        assertEquals(0, readyAt(0))
        assertEquals(499, readyAt(499))
        assertEquals(125, readyAt(500))
        assertEquals(2_000, readyAt(8_240))
        assertEquals(1_001, readyAt(4_001))
        assertEquals(2_000, readyAt(52_000))
    }

    @Test
    fun understandingFractionIsQuantizedToHalfAPercent() {
        val s = ringStateOf(understanding)
        assertEquals(AiRingPhase.Understanding, s.phase)
        assertEquals(0.31f, s.fraction, 1e-6f) // 2555 / 8240 = 0.31007 -> 0.310
        assertTrue(s.searchReady) // 2555 >= 2000
    }

    @Test
    fun firstPassNeverCompletesBeforeFirstIndexComplete() {
        val all = understanding.copy(understood = 8_240)
        val s = ringStateOf(all)
        assertEquals(AiRingPhase.Understanding, s.phase)
        assertEquals(AI_RING_OPEN_CAP, s.fraction, 0f)
        // Even a runtime "Done" doesn't close the ring before the flag.
        val early = ringStateOf(all.copy(phase = IndexPhase.Done))
        assertEquals(AiRingPhase.Understanding, early.phase)
        assertTrue(early.fraction < 1f)
    }

    @Test
    fun doneOnlyWithFirstIndexComplete() {
        val s = ringStateOf(understanding.copy(phase = IndexPhase.Done, firstIndexComplete = true))
        assertEquals(AiRingState(AiRingPhase.Done, 1f, true), s)
    }

    @Test
    fun offTheChargerDuringTheFirstPassIsWaitingForTheCharger() {
        assertEquals(
            AiRingPhase.PausedCharger,
            ringStateOf(understanding.copy(charging = false)).phase,
        )
        val battery = understanding.copy(phase = IndexPhase.Paused(PauseReason.Battery))
        assertEquals(AiRingPhase.PausedCharger, ringStateOf(battery).phase)
        // After the first index, the battery threshold is the honest reason.
        assertEquals(
            AiRingPhase.PausedBattery,
            ringStateOf(battery.copy(firstIndexComplete = true, understood = 8_000)).phase,
        )
        // User pauses keep their reason while charging.
        val user = understanding.copy(phase = IndexPhase.Paused(PauseReason.User))
        assertEquals(AiRingPhase.PausedUser, ringStateOf(user).phase)
    }

    @Test
    fun downloadingAndWaiting() {
        val d = ringStateOf(IndexProgress(IndexPhase.Downloading, downloadedMb = 212, packMb = 388))
        assertEquals(AiRingPhase.Downloading, d.phase)
        assertEquals(0.545f, d.fraction, 1e-6f)
        assertFalse(d.searchReady)
        val full = ringStateOf(IndexProgress(IndexPhase.Downloading, downloadedMb = 388))
        assertTrue(full.fraction < 1f)
        assertEquals(
            AiRingPhase.WaitingWifi,
            ringStateOf(IndexProgress(IndexPhase.Waiting(WaitReason.Wifi))).phase,
        )
        assertEquals(AiRingState.Off, ringStateOf(IndexProgress.Off))
        assertEquals(AiRingPhase.Upgrade, ringStateOf(IndexProgress(IndexPhase.Upgrade)).phase)
    }

    @Test
    fun smallLibraryIsReadyOnlyWhenAllAreUnderstood() {
        val small = understanding.copy(accessible = 300, understood = 299)
        assertFalse(ringStateOf(small).searchReady)
        assertTrue(ringStateOf(small.copy(understood = 300)).searchReady)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun ringStatesSampleAt4HzAndDropRepeats() = runTest {
        val source = FakeIndexProgressSource(understanding.copy(understood = 0))
        val out = mutableListOf<AiRingState>()
        val job = launch { source.progress.ringStates().toList(out) }
        // 100 updates in 1 s (100 Hz), each +1 photo: 0.012% per update.
        repeat(100) {
            source.update { p -> p.copy(understood = p.understood + 1) }
            advanceTimeBy(10)
        }
        advanceTimeBy(500)
        job.cancel()
        assertTrue("sampled ${out.size} times", out.size in 1..5)
        assertEquals(out, out.distinct()) // consecutive repeats removed
        assertEquals(0.01f, out.last().fraction, 1e-6f) // 100 / 8240 = 0.0121 -> 0.010
    }
}
