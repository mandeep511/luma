package app.luma.feature.onboarding.hang

import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.PHONE
import app.luma.feature.onboarding.Snapshotter
import app.luma.feature.onboarding.Themes
import app.luma.feature.onboarding.ui.OnboardingTokens
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The hang over a fake 3-column grid (first-run.md §6.1, §6.3). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class FrameHangScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun poses() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.screen("hang/developing_$theme", dark, settleMillis = 200) { HangScene() }
            snap.screen("hang/midflight_$theme", dark, settleMillis = 760) { HangScene() }
            snap.screen("hang/landed_$theme", dark, settleMillis = 1_200) { HangScene() }
        }
    }

    /**
     * Animated values are draw-phase only: the overlay composes once or twice for the whole hang.
     */
    @Test
    fun overlayDoesNotRecomposePerFrame() {
        var compositions = 0
        HangProbe.onCompose = { compositions++ }
        try {
            rule.mainClock.autoAdvance = false
            rule.setContent { LumaTheme(darkTheme = false, reducedMotion = false) { HangScene() } }
            repeat(100) { rule.mainClock.advanceTimeByFrame() } // ~1.6s: develop, flight, landing
            rule.waitForIdle()
            assertTrue("overlay compositions: $compositions", compositions in 1..2)
        } finally {
            HangProbe.onCompose = null
        }
    }
}

/**
 * Salon wall apertures in dp (x, y, w, h): portrait, landscape and square frames in the upper area.
 */
private val FramesDp =
    listOf(
        floatArrayOf(28f, 92f, 96f, 128f),
        floatArrayOf(144f, 116f, 124f, 92f),
        floatArrayOf(288f, 84f, 100f, 100f),
        floatArrayOf(44f, 248f, 120f, 90f),
        floatArrayOf(184f, 228f, 84f, 112f),
        floatArrayOf(288f, 204f, 100f, 76f),
        floatArrayOf(76f, 362f, 96f, 96f),
        floatArrayOf(196f, 360f, 92f, 124f),
    )

private const val SCENE_TILES = 21

private class SceneGeometry(
    val host: FakeFirstGridHost,
    val frames: List<Rect>,
    val tiles: List<Rect>,
)

/**
 * Stand-in for All under the welcome wall: header, a 3-column grid of unexposed tiles (the first
 * eight show their thumbnail once [FrameHangController.isGhost] turns false, as feature/all's tile
 * draw node will), the wall with eight empty mats, the overlay, and the dock.
 */
@Composable
private fun HangScene() {
    val density = LocalDensity.current
    val geo =
        remember(density) {
            with(density) {
                val host =
                    FakeFirstGridHost(
                        rootWidthPx = 412.dp.toPx(),
                        gridTopPx = 112.dp.toPx(),
                        insetPx = 8.dp.toPx(),
                        gutterPx = 4.dp.toPx(),
                    )
                SceneGeometry(
                    host,
                    FramesDp.map { (x, y, w, h) ->
                        Rect(x.dp.toPx(), y.dp.toPx(), (x + w).dp.toPx(), (y + h).dp.toPx())
                    },
                    List(SCENE_TILES) { host.tileRectInRoot(it)!! },
                )
            }
        }
    val controller = remember { FrameHangController() }
    LaunchedEffect(controller) {
        controller.run(geo.host, { geo.frames[it] }, reducedMotion = false)
    }

    val colors = LumaTheme.colors
    val unexposed = OnboardingTokens.tileUnexposed
    val wallFrame = OnboardingTokens.wallFrame
    val wallMat = OnboardingTokens.wallMat
    val outline = colors.outline
    val tilePath = remember { Path() }
    Box(Modifier.fillMaxSize().background(colors.canvas).finishHangOnTouch(controller)) {
        BasicText(
            "All",
            Modifier.padding(start = 16.dp, top = 52.dp),
            style = LumaTheme.typography.headline.copy(color = colors.content),
        )
        Canvas(Modifier.fillMaxSize()) {
            val radius = 4.dp.toPx()
            for (p in geo.tiles.indices) {
                val r = geo.tiles[p]
                val image =
                    if (p < HANG_COUNT && !controller.isGhost(p)) geo.host.thumbnail(p) else null
                if (image == null) {
                    drawRoundRect(unexposed, r.topLeft, r.size, CornerRadius(radius))
                } else {
                    drawCover(image, r, radius, tilePath)
                }
            }
        }
        // The welcome wall (owned by welcome/ in the app): fades as a whole via graphicsLayer.
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = controller.wallAlpha() }
                .background(colors.canvas)
                .drawBehind {
                    val pad = 6.dp.toPx()
                    for (f in geo.frames) {
                        drawRoundRect(
                            outline,
                            Offset(f.left - pad - 1.dp.toPx(), f.top - pad - 1.dp.toPx()),
                            Size(f.width + 2 * pad + 2.dp.toPx(), f.height + 2 * pad + 2.dp.toPx()),
                            CornerRadius(5.dp.toPx()),
                        )
                        drawRoundRect(
                            wallFrame,
                            Offset(f.left - pad, f.top - pad),
                            Size(f.width + 2 * pad, f.height + 2 * pad),
                            CornerRadius(4.dp.toPx()),
                        )
                        drawRoundRect(wallMat, f.topLeft, f.size, CornerRadius(3.dp.toPx()))
                    }
                }
        ) {
            BasicText(
                "Gallery",
                Modifier.align(Alignment.TopCenter).padding(top = 540.dp),
                style = OnboardingTokens.brand.copy(color = colors.content),
            )
        }
        FrameHangOverlay(controller)
        Box(
            Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
                .firstRunDockArrival(controller)
                .size(204.dp, 52.dp)
                .clip(LumaTheme.shapes.pill)
                .background(colors.surfaceRaised)
        )
    }
}

/** Centre-crop [image] into [r] with rounded corners (what the real tile does). */
private fun DrawScope.drawCover(
    image: androidx.compose.ui.graphics.ImageBitmap,
    r: Rect,
    radius: Float,
    path: Path,
) {
    path.reset()
    path.addRoundRect(RoundRect(r, CornerRadius(radius)))
    clipPath(path) {
        val s = maxOf(r.width / image.width, r.height / image.height)
        withTransform({
            translate(
                r.left + (r.width - image.width * s) / 2f,
                r.top + (r.height - image.height * s) / 2f,
            )
            scale(s, s, Offset.Zero)
        }) {
            drawImage(image)
        }
    }
}
