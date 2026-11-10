package app.luma.designsystem

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.geometry.Rect
import app.luma.designsystem.component.LumaBarSeries
import app.luma.designsystem.component.LumaBatteryThresholdMath
import app.luma.designsystem.component.LumaDockOrientation
import app.luma.designsystem.component.LumaHighlightDefaults
import app.luma.designsystem.component.LumaRingSeries
import app.luma.designsystem.component.lumaPetalAlpha
import app.luma.designsystem.foundation.LumaAdaptiveColumns
import app.luma.designsystem.foundation.LumaAdaptiveGrid
import app.luma.designsystem.foundation.LumaBackSurface
import app.luma.designsystem.foundation.LumaGlintPolicy
import app.luma.designsystem.foundation.LumaHeightClass
import app.luma.designsystem.foundation.LumaMediaSnapshot
import app.luma.designsystem.foundation.LumaNavPlacement
import app.luma.designsystem.foundation.LumaPosture
import app.luma.designsystem.foundation.LumaPredictiveBackMapping
import app.luma.designsystem.foundation.LumaSharedMedia
import app.luma.designsystem.foundation.LumaSheetPhysics
import app.luma.designsystem.foundation.LumaWidthClass
import app.luma.designsystem.foundation.LumaWindowInfo
import app.luma.designsystem.theme.LumaLens
import app.luma.designsystem.theme.LumaMotion
import app.luma.designsystem.theme.LumaPredictiveBackTokens
import app.luma.designsystem.theme.LumaSprings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure lens physics, adaptive, settings and chart math (motion.md, adaptive-layouts.md). */
class LensHelpersTest {

    @Test
    fun progressVelocityProjectsOntoTravelAndClamps() {
        // Travel 100px right; a 100px/s flick right is 1 progress/s.
        assertEquals(1f, LumaLens.progressVelocity(100f, 0f, 100f, 0f), 1e-5f)
        // Perpendicular motion carries nothing.
        assertEquals(0f, LumaLens.progressVelocity(0f, 500f, 100f, 0f), 1e-5f)
        // Clamped to [-4, 10].
        assertEquals(10f, LumaLens.progressVelocity(1e6f, 0f, 100f, 0f), 0f)
        assertEquals(-4f, LumaLens.progressVelocity(-1e6f, 0f, 100f, 0f), 0f)
        assertEquals(0f, LumaLens.progressVelocity(10f, 10f, 0f, 0f), 0f)
    }

    @Test
    fun commitsAndNearestStopUseTheProjection() {
        // 20dp drag plus a 600dp/s flick projects to 128dp: past 120.
        assertTrue(LumaLens.commits(20f, 600f, 120f))
        assertFalse(LumaLens.commits(100f, 0f, 120f))
        assertEquals(400f, LumaLens.nearestStop(250f, 900f, floatArrayOf(0f, 400f, 800f)), 0f)
    }

    @Test
    fun criticalSpringSettlesWithoutOvershoot() {
        assertEquals(1f, LumaLens.criticalRemaining(0f, LumaSprings.GLIDE), 0f)
        var last = 1f
        var t = 0f
        while (t < 0.6f) {
            val r = LumaLens.criticalRemaining(t, LumaSprings.GLIDE)
            assertTrue("monotonic, never negative", r <= last && r >= 0f)
            last = r
            t += 1f / 120f
        }
        // About 2% left at the table's 300ms settle.
        assertEquals(0.02f, LumaLens.criticalRemaining(0.3f, LumaSprings.GLIDE), 0.01f)
        assertTrue(
            LumaLens.criticalRemaining(
                LumaLens.criticalRestSeconds(LumaSprings.GLIDE),
                LumaSprings.GLIDE,
            ) < 0.001f
        )
    }

    @Test
    fun staggersAreCapped() {
        assertEquals(0, LumaLens.rippleDelayMillis(0f))
        assertEquals(80, LumaLens.rippleDelayMillis(1000f))
        assertEquals(160, LumaLens.rippleDelayMillis(10_000f))
        assertEquals(50, LumaLens.flipStaggerMillis(5))
        assertEquals(120, LumaLens.flipStaggerMillis(500))
        assertTrue(LumaLens.shouldCut(2.5f))
        assertFalse(LumaLens.shouldCut(1.5f))
    }

    @Test
    fun speedLowPassFollowsItsTimeConstant() {
        // After one time constant the smoothed value covers about 63% of a step.
        val v = LumaLens.smoothSpeed(0f, 100f, LumaLens.SPEED_SMOOTHING_MILLIS.toFloat())
        assertEquals(63.2f, v, 0.5f)
        assertEquals(5f, LumaLens.smoothSpeed(5f, 100f, 0f), 0f)
    }

    @Test
    fun lensRolesReplaceTweens() {
        val full = LumaMotion()
        for (spec in
            listOf(
                full.tab,
                full.dockSwitch,
                full.sheetEnter,
                full.sheetExit,
                full.snackbarEnter,
                full.snackbarExit,
                full.datePillIn,
                full.datePillOut,
                full.toggle,
                full.predictiveBackCancel,
            )) {
            assertTrue("$spec is a spring", spec is SpringSpec<Float>)
            assertEquals(1f, (spec as SpringSpec<Float>).dampingRatio, 0f)
        }
        assertEquals(LumaSprings.LOCK, (full.dockLead as SpringSpec<Float>).stiffness, 0f)
        val reduced = LumaMotion(reduced = true)
        assertTrue(reduced.tab is SnapSpec)
        assertTrue(reduced.toggle is SnapSpec)
        assertTrue(reduced.sheetEnter is TweenSpec)
        assertTrue(reduced.datePillIn is TweenSpec)
    }

    @Test
    fun snapshotsCropFitAndLerp() {
        val tile =
            LumaSharedMedia.tile(LumaMediaSnapshot(), Rect(0f, 0f, 100f, 100f), 400f, 200f, 8f)
        // A 2:1 photo covers a square tile: 200 wide, centred.
        assertEquals(-50f, tile.imageLeft, 1e-3f)
        assertEquals(200f, tile.imageWidth, 1e-3f)
        assertEquals(100f, tile.clipWidth, 1e-3f)
        val fit = LumaSharedMedia.fit(LumaMediaSnapshot(), Rect(0f, 0f, 400f, 800f), 400f, 200f)
        assertEquals(400f, fit.imageWidth, 1e-3f)
        assertEquals(300f, fit.imageTop, 1e-3f)
        assertEquals(0f, fit.corner, 0f)
        val mid = LumaSharedMedia.lerp(LumaMediaSnapshot(), tile, fit, 0.5f)
        assertEquals(4f, mid.corner, 1e-3f)
        assertEquals(250f, mid.clipWidth, 1e-3f)
        assertEquals(0.85f, LumaSharedMedia.dismissScale(300f, 600f), 1e-4f)
        assertEquals(0.08f, LumaSharedMedia.dismissCanvasAlpha(1000f, 260f), 1e-4f)
    }

    @Test
    fun sheetReleaseDecidesOnProjection() {
        val stops = floatArrayOf(800f)
        // Dragged to 500 visible, closing at 1000px/s: 500 - 180 = 320 < 400, dismiss.
        assertEquals(0f, LumaSheetPhysics.releaseTarget(500f, -1000f, 800f, stops), 0f)
        // Same height, no velocity: stays open.
        assertEquals(800f, LumaSheetPhysics.releaseTarget(500f, 0f, 800f, stops), 0f)
        assertEquals(0.5f, LumaSheetPhysics.scrimFraction(400f, 800f), 0f)
        assertTrue(LumaSheetPhysics.overdrag(1000f, 32f) < 32f)
    }

    @Test
    fun predictiveBackMapping() {
        val t = LumaPredictiveBackTokens()
        val m = LumaPredictiveBackMapping
        assertEquals(0.95f, m.surfaceScale(LumaBackSurface.Sheet, 1f, t), 1e-5f)
        assertEquals(0.94f, m.surfaceScale(LumaBackSurface.Dialog, 1f, t), 1e-5f)
        assertEquals(0.9f, m.surfaceScale(LumaBackSurface.Viewer, 1f, t), 1e-5f)
        assertEquals(1f, m.surfaceScale(LumaBackSurface.Sheet, 0f, t), 0f)
        assertEquals(0.8f, m.surfaceAlpha(LumaBackSurface.Dialog, 1f, t, reduced = false), 1e-5f)
        assertEquals(1f, m.surfaceAlpha(LumaBackSurface.Sheet, 1f, t, reduced = false), 0f)
        assertEquals(0.8f, m.surfaceAlpha(LumaBackSurface.Sheet, 1f, t, reduced = true), 1e-5f)
        assertEquals(0.6f, m.scrim(1f, t), 1e-5f)
        assertEquals(0.65f, m.viewerCanvas(1f, t), 1e-5f)
    }

    @Test
    fun glintIsRareByRule() {
        LumaGlintPolicy.reset()
        assertTrue(LumaGlintPolicy.tryAcquire(10_000L))
        assertFalse(LumaGlintPolicy.tryAcquire(12_000L))
        assertTrue(LumaGlintPolicy.tryAcquire(10_000L + LumaGlintPolicy.MIN_INTERVAL_MILLIS))
        LumaGlintPolicy.reset()
    }

    @Test
    fun petalsDimInSequence() {
        // At phase 0 the first petal is full and the next ones are already dimming.
        assertEquals(1f, lumaPetalAlpha(0f, 0), 1e-4f)
        assertTrue(lumaPetalAlpha(0f, 1) < 1f)
        // Lowest point is 0.35, half a period in.
        assertEquals(0.35f, lumaPetalAlpha(0.5f, 0), 1e-4f)
        for (i in 0 until 4) assertTrue(lumaPetalAlpha(0.3f, i) in 0.35f..1f)
    }

    @Test
    fun windowClassesAndNavigation() {
        val phone = LumaWindowInfo.from(412f, 915f)
        assertEquals(LumaWidthClass.Compact, phone.widthClass)
        assertEquals(LumaNavPlacement.BottomDock, phone.navigation)
        assertEquals(LumaDockOrientation.Horizontal, phone.dockOrientation)
        val landscape = LumaWindowInfo.from(915f, 412f)
        assertEquals(LumaHeightClass.Compact, landscape.heightClass)
        assertEquals(LumaNavPlacement.Rail, landscape.navigation)
        assertFalse("phone landscape has no list-detail", landscape.listDetail)
        val tablet = LumaWindowInfo.from(800f, 1280f)
        assertEquals(LumaNavPlacement.BottomDock, tablet.navigation)
        val fold = LumaWindowInfo.from(851f, 882f)
        assertEquals(LumaNavPlacement.Rail, fold.navigation)
        assertTrue(fold.listDetail)
        val tabletop = LumaWindowInfo.from(851f, 882f, posture = LumaPosture.Tabletop)
        assertEquals(LumaNavPlacement.RailLowerHalf, tabletop.navigation)
        assertEquals(LumaWidthClass.ExtraLarge, LumaWidthClass.of(1600f))
    }

    @Test
    fun gridColumnsMatchTheAdaptiveTable() {
        fun cols(pane: Float, w: Float, h: Float) =
            LumaAdaptiveColumns.columns(pane, LumaWindowInfo.from(w, h).photoGrid)
        assertEquals(3, cols(412f, 412f, 915f))
        assertEquals(6, cols(827f, 915f, 412f))
        assertEquals(4, cols(763f, 851f, 882f))
        assertEquals(5, cols(800f, 800f, 1280f))
        assertEquals(7, cols(1192f, 1280f, 800f))
        assertEquals(9, cols(1512f, 1600f, 1000f))
        assertEquals(12, LumaAdaptiveColumns.columns(10_000f, LumaAdaptiveGrid.Expanded))
        assertEquals(3, LumaAdaptiveColumns.columns(100f, LumaAdaptiveGrid.Medium))
    }

    @Test
    fun batteryThresholdDetents() {
        assertEquals(50, LumaBatteryThresholdMath.snap(0.52f))
        assertEquals(20, LumaBatteryThresholdMath.snap(0.05f))
        assertEquals(90, LumaBatteryThresholdMath.snap(1f))
        assertEquals(60, LumaBatteryThresholdMath.step(50, 1))
        assertEquals(90, LumaBatteryThresholdMath.step(90, 1))
        assertEquals(20, LumaBatteryThresholdMath.step(20, -1))
        assertEquals(6, LumaBatteryThresholdMath.STEPS)
        assertEquals(0.2f, LumaBatteryThresholdMath.clampFraction(0f), 0f)
    }

    @Test
    fun deepLinkHighlightTimeline() {
        val hold = LumaHighlightDefaults.DURATION_MILLIS * LumaHighlightDefaults.HOLD_SHARE
        assertEquals(0.9f, LumaHighlightDefaults.washAlpha(0f), 0f)
        assertEquals(0.9f, LumaHighlightDefaults.washAlpha(hold), 0f)
        assertTrue(LumaHighlightDefaults.washAlpha(hold + 400f) < 0.9f)
        assertEquals(0f, LumaHighlightDefaults.washAlpha(2600f), 0f)
        assertEquals(0.5f, LumaHighlightDefaults.ringAlpha(100f), 1e-4f)
        assertEquals(0.98f, LumaHighlightDefaults.ringScale(0f), 1e-4f)
        assertEquals(1f, LumaHighlightDefaults.ringScale(500f), 0f)
    }

    @Test
    fun ringSeriesKeepsTheNewestInOrder() {
        val s = LumaRingSeries(3)
        s.push(1f)
        s.push(2f)
        assertEquals(2, s.size)
        assertEquals(1f, s[0], 0f)
        s.push(3f)
        s.push(4f)
        assertEquals(3, s.size)
        assertEquals(2f, s[0], 0f)
        assertEquals(4f, s[2], 0f)
        val bars = LumaBarSeries(4)
        bars[2] = 7f
        assertEquals(7f, bars[2], 0f)
    }
}
