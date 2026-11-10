package app.luma.designsystem

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.graphics.Color
import app.luma.designsystem.theme.LumaColorSchemes
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaLens
import app.luma.designsystem.theme.LumaMotion
import app.luma.designsystem.theme.LumaScrubTokens
import app.luma.designsystem.theme.LumaSprings
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lens motion tokens (motion.md 3.1, 4.1 to 4.3) and first-run tokens (first-run.md 3). */
class LensMotionTest {

    @Test
    fun springRolesAreCriticallyDampedWithSpecStiffness() {
        val roles =
            mapOf(
                LumaSprings.detent to 2360f,
                LumaSprings.lock to 1400f,
                LumaSprings.focus to 900f,
                LumaSprings.carry to 600f,
                LumaSprings.glide to 380f,
                LumaSprings.drift to 160f,
            )
        for ((spec, k) in roles) {
            assertEquals(1f, spec.dampingRatio, 0f)
            assertEquals(k, spec.stiffness, 0f)
        }
        val generic: SpringSpec<Int> = LumaSprings.glide()
        assertEquals(380f, generic.stiffness, 0f)
        assertEquals(1f, generic.dampingRatio, 0f)
    }

    @Test
    fun springSettleTimesMatchTheTable() {
        // 2% settle of a critically damped unit-mass spring is about 5.83 / sqrt(k).
        fun settleMs(k: Float) = 5830f / sqrt(k)
        assertEquals(120f, settleMs(LumaSprings.DETENT), 3f)
        assertEquals(155f, settleMs(LumaSprings.LOCK), 3f)
        assertEquals(195f, settleMs(LumaSprings.FOCUS), 3f)
        assertEquals(240f, settleMs(LumaSprings.CARRY), 3f)
        assertEquals(300f, settleMs(LumaSprings.GLIDE), 3f)
        assertEquals(460f, settleMs(LumaSprings.DRIFT), 3f)
        // detent equals the scrub release settle.
        assertEquals(
            LumaScrubTokens.criticallyDampedStiffness(120),
            LumaSprings.DETENT,
            LumaSprings.DETENT * 0.01f,
        )
    }

    @Test
    fun springsReachableThroughMotion() {
        val motion = LumaMotion()
        assertEquals(380f, motion.springs.glide.stiffness, 0f)
        assertEquals(600f, motion.springs.carry.stiffness, 0f)
        assertEquals(1400f, motion.springs.lock.stiffness, 0f)
        assertEquals(900f, motion.springs.focus.stiffness, 0f)
    }

    @Test
    fun reducedMotionHasNoTravelOrScaleOnlyFades() {
        val reduced = LumaMotion(reduced = true)
        assertTrue(reduced.spatial(LumaSprings.glide) is SnapSpec)
        val fade = reduced.opacity(LumaSprings.focus)
        assertTrue(fade is TweenSpec && fade.durationMillis == LumaDurations.FADE_REDUCED)
        assertTrue(reduced.sheetSettle is SnapSpec)
        assertTrue(reduced.hang is SnapSpec)
        val s = reduced.scales
        for (v in
            floatArrayOf(
                s.arrivalFrom,
                s.departTo,
                s.recedeTo,
                s.exitTo,
                s.press,
                s.lockRingFrom,
            )) {
            assertEquals(1f, v, 0f)
        }
        // Develop is opacity only, so it stays.
        assertTrue(reduced.develop is TweenSpec)

        val full = LumaMotion()
        assertTrue(full.spatial(LumaSprings.glide) === LumaSprings.glide)
        assertTrue(full.opacity(LumaSprings.focus) === LumaSprings.focus)
    }

    @Test
    fun arrivalAndPressScales() {
        val s = LumaMotion().scales
        assertEquals(1.015f, s.arrivalFrom, 0f)
        assertEquals(0.99f, s.departTo, 0f)
        assertEquals(0.985f, s.recedeTo, 0f)
        assertEquals(0.92f, s.exitTo, 0f)
        assertEquals(0.975f, s.press, 0f)
        assertEquals(1.18f, s.lockRingFrom, 0f)
        assertEquals(0.70f, s.dismissMin, 0f)
    }

    @Test
    fun developAndFirstRunDurations() {
        assertEquals(120, LumaDurations.DEVELOP)
        assertEquals(160, LumaDurations.DEVELOP_VIEWER)
        assertEquals(90, LumaDurations.EXIT_QUICK)
        assertEquals(260, LumaDurations.FIRST_RUN_DEVELOP)
        assertEquals(420, LumaDurations.HANG)
        assertEquals(18, LumaDurations.HANG_STAGGER)
        assertEquals(22, LumaDurations.REVEAL_STAGGER)
        assertEquals(520, LumaDurations.REVEAL_STAGGER_CAP)
        assertEquals(0, LumaDurations.revealDelay(0))
        assertEquals(220, LumaDurations.revealDelay(10))
        assertEquals(520, LumaDurations.revealDelay(1000))
    }

    @Test
    fun projectionAndViscousEdge() {
        assertEquals(118f, LumaLens.project(100f, 100f), 1e-4f)
        assertEquals(32f, LumaLens.viscous(64f, 64f), 1e-4f)
        assertTrue(LumaLens.viscous(10_000f, 64f) < 64f)
    }

    @Test
    fun firstRunColourRoles() {
        val light = LumaColorSchemes.PearlLight
        val dark = LumaColorSchemes.PearlDark
        assertEquals(Color(0xFFECE4D7), light.tileUnexposed)
        assertEquals(Color(0xFFEFE7DA), light.wallMat)
        assertEquals(Color(0xFFFFF8EC), light.exposure)
        assertEquals(Color(0xFF1E1B17), dark.tileUnexposed)
        assertEquals(Color(0xFF1A1714), dark.wallMat)
        assertEquals(Color(0xFF3A3229), dark.exposure)
        assertEquals(light.wallMat, light.copy(accent = Color.Red).wallMat)
    }
}
