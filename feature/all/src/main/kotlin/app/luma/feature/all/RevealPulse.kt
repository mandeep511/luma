package app.luma.feature.all

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The short landing ring for a deliberate reveal (Details > Show in All). The holder owns the one
 * timeout so the change invalidates only the landed tile's draw leaf; nothing recomposes AllScreen
 * and no per-frame state lives in composition.
 */
@Stable
internal class RevealPulse(private val scope: CoroutineScope) {
    val mediaId = mutableStateOf<Long?>(null)

    private var job: Job? = null

    fun show(id: Long) {
        mediaId.value = id
        job?.cancel()
        job =
            scope.launch {
                delay(1_750)
                if (mediaId.value == id) mediaId.value = null
            }
    }
}

/**
 * The landing cue for "Show in All": one 2dp accent ring that arrives over 180 ms, holds while the
 * eye finds the photo, then leaves. Transform/alpha only, and only this cell composes it; the
 * alpha is read in [graphicsLayer], so no frame recomposes anything.
 */
@Composable
internal fun BoxScope.RevealHalo() {
    val colors = LumaTheme.colors
    val reduced = LumaTheme.motion.reduced
    val radius = LumaTheme.shapes.gridTileRadius
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (reduced) {
            alpha.snapTo(1f)
            delay(900)
            alpha.animateTo(0f, tween(160))
        } else {
            alpha.animateTo(1f, tween(180))
            delay(1_050)
            alpha.animateTo(0f, tween(360))
        }
    }
    Box(
        Modifier.matchParentSize()
            .graphicsLayer { this.alpha = alpha.value }
            .drawWithCache {
                val stroke = 2.dp.toPx()
                val r = radius.toPx()
                onDrawBehind {
                    drawRoundRect(
                        colors.accent,
                        topLeft = Offset(stroke / 2f, stroke / 2f),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = CornerRadius(r),
                        style = Stroke(stroke),
                    )
                }
            }
    )
}
