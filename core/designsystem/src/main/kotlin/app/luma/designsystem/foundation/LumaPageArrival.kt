package app.luma.designsystem.foundation

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaTheme
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch

/** One explicit navigation event. Never saved: launch and restoration always paint at rest. */
class PageArrivalRequest {
    private val claimed = AtomicBoolean(false)

    fun claim(): Boolean = claimed.compareAndSet(false, true)
}

/**
 * The arrival's draw state. [liftFraction] is always zero: the entrance is opacity-only, so no
 * header, tab or selection rule is ever moved by it. The field stays in the contract because the
 * frame shape is pinned by tests.
 */
internal data class PageArrivalFrame(val alpha: Float, val liftFraction: Float)

internal fun pageArrivalFrame(progress: Float, reduced: Boolean): PageArrivalFrame {
    val remaining = 1f - progress.coerceIn(0f, 1f)
    // Opacity only. A vertical lift moves the title, the scope tabs and their selection rule under
    // the eye; on the first frame, before the header boundary is measured, it moves the whole page.
    // That reads as a glitch, not as an entrance.
    return PageArrivalFrame(1f - .08f * remaining, 0f)
}

/** Header geometry belongs to this viewport, even when the header scrolls with a lazy grid. */
class PageArrivalViewport {
    var top by mutableFloatStateOf(0f)
    var headerBottom by mutableFloatStateOf(0f)
}

val LocalPageArrivalViewport = staticCompositionLocalOf<PageArrivalViewport?> { null }

/** Descendant shelves may defer additions during root manipulation, but never privacy removals. */
val LocalRootPageInteracting = staticCompositionLocalOf<() -> Boolean> { { false } }

/** Mark the last stationary chrome boundary without moving it out of its scrolling container. */
@Composable
fun Modifier.stationaryPageHeader(): Modifier {
    val viewport = LocalPageArrivalViewport.current ?: return this
    return onGloballyPositioned { coordinates ->
        viewport.headerBottom = coordinates.positionInRoot().y + coordinates.size.height
    }
}

/**
 * A navigation-owned body arrival: the final 8% of opacity over 160ms, **draw-phase only, no
 * translation and no offscreen recording**. A null request is fully at rest. The consumed request
 * prevents a child return/recreation from replaying the event.
 *
 * The fade is one layer alpha on the already-painted page. It used to record the dense grid into a
 * graphics layer, clip header from body and `saveLayer` both every frame: that recording was itself
 * the slow frame during a tab switch, and with the lift gone the split buys nothing.
 */
@Composable
fun Modifier.lumaPageArrival(
    request: PageArrivalRequest? = null,
    stationaryTop: () -> Float = { 0f },
): Modifier {
    val reduced = LumaTheme.motion.reduced
    val animationsEnabled = ValueAnimator.areAnimatorsEnabled()
    val arrival = remember(request) {
        val requested = request?.claim() == true
        Animatable(if (requested && animationsEnabled) 0f else 1f)
    }
    var placed by remember(request) { mutableStateOf(false) }
    val interruptionScope = rememberCoroutineScope()
    LaunchedEffect(arrival, placed, reduced, animationsEnabled) {
        if (!animationsEnabled) arrival.snapTo(1f)
        else if (placed && arrival.value < 1f) {
            arrival.animateTo(
                1f,
                tween(
                    durationMillis =
                        if (reduced) LumaDurations.FADE_REDUCED else PAGE_ARRIVAL_MILLIS,
                    easing = LumaEasing.Standard,
                ),
            )
        }
    }
    val canvas = LumaTheme.colors.canvas
    return this
        .onPlaced { placed = true }
        .pointerInput(arrival) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Direct manipulation wins over the last few pixels of a decorative arrival.
                if (arrival.value < 1f) interruptionScope.launch { arrival.snapTo(1f) }
            }
        }
        .drawWithContent {
            drawContent()
            val frame = pageArrivalFrame(arrival.value, reduced)
            if (frame.alpha < 1f) {
                // The page sits on the canvas, so a canvas veil is exactly the 8% alpha settle -
                // without recording the grid into a layer, and without moving anything.
                val boundary = stationaryTop().coerceIn(0f, size.height)
                drawRect(
                    color = canvas,
                    topLeft = Offset(0f, boundary),
                    size = Size(size.width, size.height - boundary),
                    alpha = 1f - frame.alpha,
                )
            }
        }
}

/** A quick, quiet settle: long enough to read as motion, short enough not to feel slow. */
private const val PAGE_ARRIVAL_MILLIS = 160
