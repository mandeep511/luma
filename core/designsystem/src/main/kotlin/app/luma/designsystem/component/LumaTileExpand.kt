package app.luma.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/**
 * The quiet "open this photo in the viewer, still selecting" affordance on a selected tile:
 * bottom-end (the check is top-start, video/burst top-end, source/favourite bottom-start), an
 * on-media disc with a 48dp target in a comfortable grid. In a dense grid the target shrinks to
 * 36dp so it cannot swallow the tile; the disc is still present on **every** selected photo.
 *
 * It arrives on the design system's small-arrival motion. Leaving is a snap, because a lazy cell
 * reused for an unselected photo must not show a ghost of the last item's button.
 */
@Composable
fun LumaTileExpandButton(
    visible: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val motion = LumaTheme.motion
    val appear = remember { Animatable(0f) }
    LaunchedEffect(visible) {
        if (visible) {
            appear.animateTo(1f, motion.arrive)
        } else {
            appear.snapTo(0f)
        }
    }
    if (appear.value <= 0.001f) return
    val pop = if (motion.reduced) 1f else 0.9f + 0.1f * appear.value
    LumaIconButton(
        icon = LumaIcons.FitScreen,
        contentDescription = contentDescription,
        onClick = { if (visible) onClick() },
        style = LumaIconButtonStyle.OnMedia,
        visualSize = if (compact) 24.dp else 26.dp,
        iconSize = if (compact) 13.dp else 14.dp,
        touchTarget = if (compact) 36.dp else LumaTheme.layout.minTouchTarget,
        modifier =
            modifier.graphicsLayer {
                alpha = appear.value
                scaleX = pop
                scaleY = pop
            },
    )
}
