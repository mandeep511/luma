package app.luma.feature.onboarding.hang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HangDecisionTest {
    @Test
    fun startsAsSoonAsAllEightAreReady() {
        assertSame(HangDecision.Start, hangDecision(8, 0, reducedMotion = false))
        assertSame(HangDecision.Start, hangDecision(8, 120, reducedMotion = false))
        assertSame(HangDecision.Start, hangDecision(8, 299, reducedMotion = false))
    }

    @Test
    fun waitsUntilTheDeadline() {
        assertSame(HangDecision.Wait, hangDecision(0, 0, reducedMotion = false))
        assertSame(HangDecision.Wait, hangDecision(7, 299, reducedMotion = false))
    }

    @Test
    fun skipsWhenNotReadyAtThreeHundredMs() {
        val d = hangDecision(7, 300, reducedMotion = false)
        assertSame(HangDecision.Skip.Slow, d)
        assertEquals(240, (d as HangDecision.Skip).wallFadeMs)
        assertSame(HangDecision.Skip.Slow, hangDecision(0, 1_000, reducedMotion = false))
    }

    @Test
    fun reducedMotionAlwaysSkipsWithA120msFade() {
        for (ready in listOf(0, 8)) {
            val d = hangDecision(ready, 0, reducedMotion = true)
            assertSame(HangDecision.Skip.ReducedMotion, d)
            assertEquals(120, (d as HangDecision.Skip).wallFadeMs)
            assertTrue(d.reducedMotion)
        }
    }

    @Test
    fun developsInTheFrameStaggered40ms() {
        assertEquals(0f, hangPhotoAlpha(0, 0), EPS)
        assertEquals(1f, hangPhotoAlpha(0, 260), EPS)
        // Photo reaches full opacity at 60% of the develop (spec §6.4).
        assertEquals(1f, hangPhotoAlpha(0, 156), EPS)
        assertEquals(0f, hangPhotoAlpha(1, 40), EPS)
        assertEquals(0f, hangPhotoAlpha(7, 280), EPS)
        assertEquals(1f, hangPhotoAlpha(7, 280 + 260), EPS)
        // All eight developed before the hang begins.
        for (i in 0 until HANG_COUNT) assertEquals(1f, hangPhotoAlpha(i, 560), EPS)
    }

    @Test
    fun exposureFadesFrom55PercentToZero() {
        assertEquals(0f, hangExposureAlpha(2, 79), EPS) // not yet developing
        assertEquals(0.55f, hangExposureAlpha(2, 80), EPS)
        assertEquals(0f, hangExposureAlpha(2, 80 + 260), EPS)
        val mid = hangExposureAlpha(0, 130)
        assertTrue("mid exposure $mid", mid > 0f && mid < 0.55f)
    }

    @Test
    fun fliesAt560For420msWith18msStagger() {
        assertEquals(0f, hangFlightProgress(0, 560), EPS)
        assertEquals(1f, hangFlightProgress(0, 980), EPS)
        assertEquals(0f, hangFlightProgress(3, 560 + 54), EPS)
        // Emphasized: well past half way at half time.
        assertTrue(hangFlightProgress(0, 770) > 0.7f)
        assertEquals(980L, hangLandMs(0))
        assertEquals(980L + 7 * 18, hangLandMs(7))
        assertEquals(hangLandMs(7), HANG_END_MS)
    }

    @Test
    fun landedCountFollowsLandTimes() {
        assertEquals(0, hangLandedCount(979))
        assertEquals(1, hangLandedCount(980))
        assertEquals(2, hangLandedCount(998))
        assertEquals(7, hangLandedCount(hangLandMs(7) - 1))
        assertEquals(8, hangLandedCount(hangLandMs(7)))
    }

    @Test
    fun wallFadesAt560Over240AndDockArrivesAt860Over240() {
        assertEquals(1f, hangWallAlpha(560), EPS)
        assertEquals(0f, hangWallAlpha(800), EPS)
        assertEquals(0f, hangDockArrival(860), EPS)
        assertEquals(1f, hangDockArrival(1100), EPS)
    }

    @Test
    fun timelineFillsAReusedPose() {
        val pose = HangPose()
        assertSame(pose, hangTimeline(760, pose))
        assertEquals(1f, pose.photoAlpha[7], EPS)
        assertEquals(hangFlightProgress(4, 760), pose.flight[4], EPS)
        assertEquals(hangWallAlpha(760), pose.wallAlpha, EPS)
        assertEquals(0, pose.landedCount)
        hangTimeline(1200, pose)
        assertEquals(8, pose.landedCount)
        assertEquals(0f, pose.wallAlpha, EPS)
        assertEquals(1f, pose.dockArrival, EPS)
    }

    private companion object {
        const val EPS = 1e-3f
    }
}
