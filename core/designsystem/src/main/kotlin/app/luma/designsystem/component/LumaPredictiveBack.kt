package app.luma.designsystem.component

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import app.luma.designsystem.theme.LumaMotion
import app.luma.designsystem.theme.LumaTheme
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Back-gesture progress for one surface, 0 at rest to 1 at the system's full progress. Read it only
 * in layout or draw ([applyPredictiveBack]) so a gesture never recomposes.
 */
@Stable
internal class LumaBackProgress {
    var value by mutableFloatStateOf(0f)
        internal set

    internal var cancelJob: Job? = null

    /** Back to rest instantly, e.g. when the surface is shown again after a committed back. */
    fun reset() {
        cancelJob?.cancel()
        value = 0f
    }
}

/**
 * Wires a surface to Android 14+ predictive back. While the gesture runs the returned progress
 * follows it; when the user releases past the system threshold [onBack] runs (the surface's own
 * exit then plays from the shrunken state); a cancelled gesture springs back with
 * [LumaMotion.predictiveBackCancel]. Below API 34 the same callback simply fires on back.
 *
 * No-op when there is no back dispatcher (previews, screenshot hosts without an activity).
 */
@Composable
internal fun rememberLumaPredictiveBack(enabled: Boolean, onBack: () -> Unit): LumaBackProgress {
    val state = remember { LumaBackProgress() }
    if (LocalOnBackPressedDispatcherOwner.current == null) return state
    val cancelSpec = LumaTheme.motion.predictiveBackCancel
    val currentOnBack by rememberUpdatedState(onBack)
    val scope = rememberCoroutineScope()
    PredictiveBackHandler(enabled) { events ->
        state.cancelJob?.cancel()
        try {
            events.collect { state.value = it.progress }
            currentOnBack()
        } catch (e: CancellationException) {
            // The gesture's own coroutine is being cancelled, so settle in the composition scope.
            state.cancelJob = scope.launch {
                animate(state.value, 0f, animationSpec = cancelSpec) { v, _ -> state.value = v }
            }
            throw e
        }
    }
    return state
}

/**
 * Applies predictive-back motion inside a graphics layer block: scale toward [scaleAtFull] about
 * [origin], or under reduced motion a fade only. Returns the alpha multiplier so callers can
 * combine it with their own enter/exit alpha.
 */
internal fun GraphicsLayerScope.applyPredictiveBack(
    progress: Float,
    motion: LumaMotion,
    scaleAtFull: Float,
    origin: TransformOrigin,
): Float {
    if (progress <= 0f) return 1f
    if (motion.reduced) return 1f - progress * (1f - motion.predictiveBack.reducedAlpha)
    val s = 1f - progress * (1f - scaleAtFull)
    scaleX = s
    scaleY = s
    transformOrigin = origin
    return 1f
}
