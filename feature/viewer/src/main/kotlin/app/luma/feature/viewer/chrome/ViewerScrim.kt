package app.luma.feature.viewer.chrome

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme

/**
 * A quiet canvas fade under the viewer's top chrome.
 *
 * The viewer is edge-to-edge by design, so the date, Back and More sit over the photo. On a white
 * sky, a document scan or a bright panorama, light-on-media controls disappear. This is a constant,
 * theme-owned gradient (the viewer canvas colour, never a new overlay colour): a deep stop at the
 * very top easing to transparent, tall enough to cover the status bar plus the bar itself. In Umber
 * night it reads as a dark scrim; in the light viewer it is an ivory veil that restores the ink
 * chrome's contrast on a dark photo. It exists only while the chrome is shown, so a tap that hides
 * chrome leaves the photo untouched. No blur, no sampling, no motion of its own; reduced motion
 * simply snaps with the chrome.
 */
@Composable
internal fun ViewerTopScrim(alpha: () -> Float, modifier: Modifier = Modifier) {
    val canvas = LumaTheme.colors.canvas
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val height = statusBar + TOP_FADE
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { this.alpha = alpha() }
            .background(
                Brush.verticalGradient(
                    0f to canvas.copy(alpha = 0.88f),
                    0.5f to canvas.copy(alpha = 0.52f),
                    1f to Color.Transparent,
                )
            )
    )
}

/** The same quiet fade under the action bar / corner caption on the bottom edge. */
@Composable
internal fun ViewerBottomScrim(alpha: () -> Float, modifier: Modifier = Modifier) {
    val canvas = LumaTheme.colors.canvas
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val height = navigationBar + BOTTOM_FADE
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { this.alpha = alpha() }
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.5f to canvas.copy(alpha = 0.46f),
                    1f to canvas.copy(alpha = 0.82f),
                )
            )
    )
}

/** Status-bar inset plus the chrome's own height, with room for the gradient's falloff. */
private val TOP_FADE: Dp = 104.dp

/** Navigation inset plus the action bar, with room for the gradient's falloff. */
private val BOTTOM_FADE: Dp = 112.dp
