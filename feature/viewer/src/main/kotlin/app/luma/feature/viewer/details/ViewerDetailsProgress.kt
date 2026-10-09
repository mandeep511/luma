package app.luma.feature.viewer.details

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue

/**
 * Open progress `p` of the details sheet (docs/design/viewer-details.md §3, §9). 0 = pure viewing,
 * 1 = details open. One [Animatable] owned by the viewer; read [value] only in layout/draw lambdas.
 * [isOpen] / [isEngaged] are coarse derived states that recompose only when they flip.
 *
 * Gestures: the viewer's swipe-up and the sheet's own swipe-down both call [dragBy] then [settle].
 * Touching while it moves calls [stop] (catch mid-flight).
 */
@Stable
class ViewerDetailsProgress(private val travelPx: Float, private val reducedMotion: Boolean) {
    private val anim = Animatable(0f)

    val value: Float
        get() = anim.value

    /** True once mostly open: paging is disabled, Back closes details first. */
    val isOpen: Boolean by derivedStateOf { anim.targetValue > 0.5f || anim.value > 0.5f }

    /** True whenever details is at all visible (chrome stops receiving input above 0.4). */
    val isEngaged: Boolean by derivedStateOf { anim.value > 0.001f || anim.targetValue > 0f }

    suspend fun stop() = anim.stop()

    /** Finger moved by [dyPx] (negative = up, opening). 1:1, clamped to [0, 1]. */
    suspend fun dragBy(dyPx: Float) {
        anim.snapTo((anim.value - dyPx / travelPx).coerceIn(0f, 1f))
    }

    /**
     * Release with vertical velocity [vyPxPerSec] (negative = upward). Open if the fling is upward
     * faster than 0.3 dp/ms, close if downward faster than that, else by p > 0.35.
     */
    suspend fun settle(vyPxPerSec: Float, flingThresholdPxPerSec: Float) {
        val open =
            when {
                vyPxPerSec < -flingThresholdPxPerSec -> true
                vyPxPerSec > flingThresholdPxPerSec -> false
                else -> anim.value > OPEN_THRESHOLD
            }
        animateTo(if (open) 1f else 0f, -vyPxPerSec / travelPx)
    }

    suspend fun open() = animateTo(1f, 0f)

    suspend fun close() = animateTo(0f, 0f)

    suspend fun snapTo(p: Float) = anim.snapTo(p)

    private suspend fun animateTo(target: Float, velocity: Float) {
        if (reducedMotion) {
            anim.animateTo(target, tween(REDUCED_FADE_MS))
        } else {
            anim.animateTo(
                target,
                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = GLIDE_STIFFNESS),
                initialVelocity = velocity.coerceIn(-10f, 10f),
            )
        }
    }

    companion object {
        /** Finger travel for p = 1 (spec: 420dp). */
        const val TRAVEL_DP = 420f
        const val OPEN_THRESHOLD = 0.35f
        /** 0.3 dp/ms. */
        const val FLING_DP_PER_SEC = 300f
        /** Shared bounds token (glide): damping 1, stiffness 380. */
        const val GLIDE_STIFFNESS = 380f
        const val REDUCED_FADE_MS = 120
    }
}
