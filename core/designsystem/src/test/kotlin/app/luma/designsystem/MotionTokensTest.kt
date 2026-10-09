package app.luma.designsystem

import app.luma.designsystem.component.LumaDateAttraction
import app.luma.designsystem.component.LumaMediaBadges
import app.luma.designsystem.theme.LumaDetentTokens
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaScrubTokens
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTokensTest {

    @Test
    fun specDurations() {
        assertEquals(90, LumaDurations.PRESS)
        assertEquals(240, LumaDurations.SHEET)
        assertEquals(180, LumaDurations.TAB)
    }

    @Test
    fun editorDetentTokensFollowMotionDoc() {
        val t = LumaDetentTokens()
        assertEquals(0.6f, t.straightenWindowDegrees, 0f) // the warp half-width
        assertEquals(0.8f, t.depth, 0f)
        assertEquals(1.2f, t.straightenRearmDegrees, 0f)
        // The slider re-arms at the same multiple of its window as straighten (2x).
        assertEquals(
            t.straightenRearmDegrees / t.straightenWindowDegrees,
            t.neutralRearmFraction / t.neutralWindowFraction,
            1e-4f,
        )
    }

    @Test
    fun scrubWarpTokens() {
        val t = LumaScrubTokens()
        assertEquals(14f, t.detentHalfWidthYear.value, 0f)
        assertEquals(10f, t.detentHalfWidthMonth.value, 0f)
        assertEquals(8f, t.detentHalfWidthDay.value, 0f)
        assertTrue(t.detentDepthYear > t.detentDepthMonth && t.detentDepthMonth > t.detentDepthDay)
        // Monotonic warp needs depth < 1.
        assertTrue(t.detentDepthYear < 1f)
        assertEquals(80f, t.assistFadeStart.value, 0f)
        assertEquals(240f, t.assistFadeEnd.value, 0f)
    }

    @Test
    fun scrubTokensStayInsideResearchRanges() {
        val t = LumaScrubTokens()
        assertTrue(t.captureWindow.value in 6f..10f)
        assertTrue(t.settleMillis in 90..150)
        // Faster settle needs a stiffer spring.
        assertTrue(
            LumaScrubTokens.criticallyDampedStiffness(90) >
                LumaScrubTokens.criticallyDampedStiffness(150)
        )
    }

    private fun attraction() =
        LumaDateAttraction(
            captureWindowPx = 8f,
            maxAssistVelocityPxPerSec = 120f,
            releaseHysteresisPx = 12f,
            maxPull = 0.35f,
        )

    @Test
    fun fastDragIsNeverAssisted() {
        assertEquals(
            100f,
            attraction().adjust(100f, velocityPxPerSec = 2000f, nearestBoundaryPx = 104f),
        )
    }

    @Test
    fun slowDragNearBoundaryIsPulledWeakly() {
        val out = attraction().adjust(100f, velocityPxPerSec = 40f, nearestBoundaryPx = 104f)
        assertTrue(out > 100f && out < 104f)
        // Bounded: never more than maxPull of the gap.
        assertTrue(out - 100f <= 4f * 0.35f + 1e-4f)
    }

    @Test
    fun outsideWindowNoPull() {
        assertEquals(100f, attraction().adjust(100f, 10f, 120f))
    }

    @Test
    fun hysteresisPreventsTremorRecapture() {
        val a = attraction()
        a.adjust(100f, 2000f, 104f) // fast pass marks yield
        assertEquals(101f, a.adjust(101f, 10f, 104f)) // still inside hysteresis: no pull
        assertTrue(abs(a.adjust(114f, 10f, 108f) - 114f) > 0f) // different boundary can attract
        assertFalse(a.shouldSettle(100f, 500f, 104f))
    }

    @Test
    fun badgesPackAndUnpack() {
        val b = LumaMediaBadges.of(video = true, durationSeconds = 3725, favorite = true)
        assertTrue(b.isVideo && b.isFavorite && !b.isBurst && !b.isUnavailable)
        assertEquals(3725, b.durationSeconds)
    }
}
