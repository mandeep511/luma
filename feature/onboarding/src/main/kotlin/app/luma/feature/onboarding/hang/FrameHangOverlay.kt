package app.luma.feature.onboarding.hang

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.ui.OnboardingTokens
import kotlinx.coroutines.flow.first

/** Frame aperture corner radius on the wall; lerps to the grid tile radius as it lands. */
private val FrameCornerRadius = 3.dp

/**
 * The hang (first-run.md §6.3): ONE full-screen Canvas above the grid and the wall. Each of the
 * eight photos develops in its frame, then flies to its tile as a clip that lerps between the two
 * rects while the bitmap is scaled uniformly to cover it (centre-crop, no distortion).
 *
 * Non-interactive: no pointer input, so touches reach the grid. Put [finishHangOnTouch] on the
 * parent that holds both. Composes once; every frame is a draw invalidation from the controller's
 * clock. Draw allocates nothing. One light haptic tick when the last photo lands.
 */
@Composable
fun FrameHangOverlay(controller: FrameHangController, modifier: Modifier = Modifier) {
    HangProbe.onCompose?.let { probe -> SideEffect { probe() } }
    val exposure = OnboardingTokens.exposure
    val tileRadius = LumaTheme.shapes.gridTileRadius
    val scratch = remember { OverlayScratch() }

    val view = LocalView.current
    val hapticsOn = LumaTheme.haptics.enabled
    LaunchedEffect(controller, hapticsOn) {
        if (!hapticsOn) return@LaunchedEffect
        snapshotFlow { controller.finished }.first { it }
        if (controller.outcome == HangOutcome.Completed) {
            view.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
                    HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                else HapticFeedbackConstants.CLOCK_TICK
            )
        }
    }

    Canvas(
        modifier.fillMaxSize().onPlaced {
            val p = it.positionInRoot()
            scratch.originX = p.x
            scratch.originY = p.y
        }
    ) {
        drawHang(controller, scratch, exposure, FrameCornerRadius.toPx(), tileRadius.toPx())
    }
}

/** Reused per-overlay objects, so draw allocates nothing. */
private class OverlayScratch {
    val path = Path()
    var originX = 0f
    var originY = 0f
}

private fun DrawScope.drawHang(
    c: FrameHangController,
    s: OverlayScratch,
    exposure: Color,
    radiusFrom: Float,
    radiusTo: Float,
) {
    if (!c.isHanging) return
    val pose = hangTimeline(c.elapsedMs, c.pose)
    translate(-s.originX, -s.originY) {
        for (i in 0 until HANG_COUNT) {
            if (!c.flies(i) || pose.isLanded(i)) continue
            val image = c.bitmaps[i] ?: continue
            val f = pose.flight[i]
            val k = i * 4
            val l = lerp(c.from[k], c.to[k], f)
            val t = lerp(c.from[k + 1], c.to[k + 1], f)
            val r = lerp(c.from[k + 2], c.to[k + 2], f)
            val b = lerp(c.from[k + 3], c.to[k + 3], f)
            val w = r - l
            val h = b - t
            val radius = lerp(radiusFrom, radiusTo, f)
            s.path.rewind()
            s.path
                .asAndroidPath()
                .addRoundRect(l, t, r, b, radius, radius, android.graphics.Path.Direction.CW)
            clipPath(s.path) {
                // Cover: one uniform scale for both axes, centred, so the crop changes, never the
                // shape.
                val iw = image.width.toFloat()
                val ih = image.height.toFloat()
                val cover = maxOf(w / iw, h / ih)
                val dx = l + (w - iw * cover) / 2f
                val dy = t + (h - ih * cover) / 2f
                withTransform({
                    translate(dx, dy)
                    scale(cover, cover, Offset.Zero)
                }) {
                    drawImage(image, alpha = pose.photoAlpha[i])
                }
                val e = pose.exposureAlpha[i]
                if (e > 0f) drawRect(exposure, Offset(l, t), Size(w, h), alpha = e)
            }
        }
    }
}

private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f

/**
 * For the PARENT of the grid and the overlay: any pointer down (seen first, in the Initial pass,
 * and not consumed, so the grid still gets it) completes the choreography on the next frame.
 */
fun Modifier.finishHangOnTouch(controller: FrameHangController): Modifier =
    pointerInput(controller) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!controller.finished) controller.finish()
        }
    }

/** The dock's first-run arrival: rises 12dp with opacity (fades in place under reduced motion). */
fun Modifier.firstRunDockArrival(controller: FrameHangController): Modifier = graphicsLayer {
    val p = controller.dockArrival()
    alpha = p
    translationY = if (controller.dockRises) (1f - p) * DOCK_RISE_DP.dp.toPx() else 0f
}

/** Test hook: counts overlay compositions. Null (one field read) in the app. */
internal object HangProbe {
    @Volatile var onCompose: (() -> Unit)? = null
}
