package app.luma.feature.viewer.image

import kotlin.math.PI
import kotlin.math.cos

/**
 * The colour facts of the sharpest frame on the page the user is looking at.
 *
 * This is the viewer's equivalent of Google Photos' `ColorInfo(colorSpace, hasGainmap)`
 * (`ymr.java`, decompiled 2026-11-27): the fact that decides the window's colour mode is
 * per-photo, not per-screen. [mediaId] lets a late report from a page that has already left
 * the pager be ignored.
 */
data class ViewerColorFacts(
    val mediaId: Long,
    /** True when the decoded frame carries an Ultra HDR / ISO gain map (API 34+). */
    val hasGainMap: Boolean,
    /** True when the frame's own colour space is wider than sRGB (typically Display P3). */
    val wideGamut: Boolean,
)

/**
 * The four states Google Photos' `ScreenColorModeMixin` can ask a window for
 * (`yny.i()`): no change, SDR, wide gamut, HDR. We collapse their "default" and "SDR"
 * because the platform default is already sRGB for an sRGB photo.
 */
enum class ViewerColorMode {
    Default,
    WideGamut,
    Hdr,
}

/**
 * Pure decision for the window mode. Mirrors Google's precedence:
 *
 * 1. A gain map wins, but only on API 34+ and only when the display exposes an HDR/SDR ratio
 *    (`Display.isHdrSdrRatioAvailable()`); otherwise the platform has no HDR path.
 * 2. A wide-gamut frame asks for the wide-colour window even without HDR.
 * 3. Everything else keeps the app's default window.
 *
 * Kept out of the composable so every branch is unit-tested without an Activity or a Bitmap.
 */
object ViewerColorPolicy {
    fun modeFor(facts: ViewerColorFacts?, hdrDisplay: Boolean, sdk: Int): ViewerColorMode =
        when {
            facts == null -> ViewerColorMode.Default
            facts.hasGainMap && sdk >= 34 && hdrDisplay -> ViewerColorMode.Hdr
            facts.wideGamut -> ViewerColorMode.WideGamut
            else -> ViewerColorMode.Default
        }
}

/**
 * The reveal Google Photos performs when the window enters HDR (`azcd` case 19): the gain
 * map's per-channel `ratioMax` is animated from `ratioMin` to its stored maximum over 1.5 s
 * with the platform's accelerate–decelerate curve, invalidating the photo every frame.
 *
 * It is a *lighting* ramp, not a filter: below the first frame the photo is simply the SDR
 * rendition; at the end it is the HDR rendition the file already carried. No pixels are
 * synthesised. Parameterised only by elapsed time, so it is deterministic and testable.
 */
internal object HdrReveal {
    /** `ObjectAnimator.setDuration(1500L)` in Google Photos. */
    const val DURATION_MS: Long = 1500L

    /**
     * AccelerateDecelerateInterpolator: `cos((t + 1)π) / 2 + 0.5`. The same curve Android's
     * `ObjectAnimator` uses when no interpolator is set.
     */
    fun fraction(elapsedMs: Long): Float = eased(elapsedMs.toFloat() / DURATION_MS)

    /** The curve alone, for a reveal that resumes from a partial progress. */
    fun eased(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return cos((t + 1f) * PI.toFloat()) / 2f + 0.5f
    }

    fun ratioAt(min: Float, max: Float, fraction: Float): Float = min + (max - min) * fraction
}

