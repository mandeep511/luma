package app.luma.feature.viewer.image

import app.luma.designsystem.theme.LumaDurations
import kotlin.math.abs

/** What is on screen when a sharper frame lands. */
internal enum class DevelopPrevious {
    /** Nothing: the first frame has arrived on an empty box. */
    NONE,
    /** The grid's cached whole-frame thumbnail — the layer the develop exists to hide. */
    THUMBNAIL,
    /** A frame decoded by the viewer itself (screen nail or preview). */
    IMAGE,
}

/** What the swap does with the layer underneath. */
internal enum class DevelopSwap {
    /** Nothing to fade and nothing to cut: draw the new frame. */
    NONE,
    /** Draw the new frame, then the previous layer at alpha 1 → 0. */
    FADE,
    /** Drop the previous layer in the same frame. Never animate across a shape change. */
    CUT,
}

/**
 * The quality-swap rules of the viewer's develop (Google Photos teardown 2026-11-13, §3.3).
 *
 * Two rules, both pure and unit tested:
 *
 * - **The old layer leaves, the new one never arrives translucent.** The new frame is drawn opaque
 *   underneath; the layer it replaces fades out over it, so the canvas never shows through and the
 *   picture never goes milky.
 * - **Never animate across a shape change.** If the two bitmaps' aspects disagree by more than 3 %
 *   the swap is a hard cut. A video poster, an EXIF-rotated stored frame and a tiny bitmap are the
 *   cases where the stored thumbnail and the freshly decoded frame can disagree; cutting is always
 *   better than morphing one shape into another.
 *
 * The fade is only for the thumbnail. Two frames decoded by the viewer itself share the same
 * geometry (same decoder, same aspect), so the sharper one replaces the other in place — Google's
 * tiers "deliver to the same target" for exactly this reason, and a second fade would only read as
 * a flicker.
 */
internal object ViewerDevelop {
    /**
     * How long the previous layer takes to leave (teardown §3.3: `PhotoView.c`, [LumaDurations]).
     */
    const val FADE_MS = LumaDurations.DEVELOP_VIEWER

    /** Aspects must agree this closely before anything is crossfaded (teardown §3.3). */
    const val ASPECT_TOLERANCE = 0.03f

    /**
     * True when the two frames may be crossfaded. Non-positive dimensions fail safe (cut), which is
     * what a decoder that reported nothing usable should do.
     */
    fun aspectsAgree(
        previousWidthPx: Int,
        previousHeightPx: Int,
        incomingWidthPx: Int,
        incomingHeightPx: Int,
    ): Boolean {
        if (
            previousWidthPx <= 0 ||
                previousHeightPx <= 0 ||
                incomingWidthPx <= 0 ||
                incomingHeightPx <= 0
        )
            return false
        val previous = previousWidthPx.toFloat() / previousHeightPx
        val incoming = incomingWidthPx.toFloat() / incomingHeightPx
        return abs(1f - previous / incoming) <= ASPECT_TOLERANCE
    }

    /**
     * What to do when [incoming] lands over [previous]: fade only a same-shaped thumbnail out under
     * reduced-motion-off; cut everything else. Reduced motion always cuts — there is no develop.
     */
    fun swap(
        previous: DevelopPrevious,
        previousWidthPx: Int,
        previousHeightPx: Int,
        incomingWidthPx: Int,
        incomingHeightPx: Int,
        reducedMotion: Boolean,
        /**
         * A deliberately sharper decode of the same image (the HDR detail upgrade at zoom).
         * Unlike the ladder's tiers, this one fades: the photo is already settled on screen and
         * the new pixels arrive from a different decode, so a focus pull is smoother than a pop.
         */
        qualityUpgrade: Boolean = false,
    ): DevelopSwap =
        when {
            previous == DevelopPrevious.NONE -> DevelopSwap.NONE
            reducedMotion -> DevelopSwap.CUT
            !aspectsAgree(previousWidthPx, previousHeightPx, incomingWidthPx, incomingHeightPx) ->
                DevelopSwap.CUT
            previous == DevelopPrevious.THUMBNAIL -> DevelopSwap.FADE
            qualityUpgrade -> DevelopSwap.FADE
            // Same geometry, only sharpness changed: replace it in place, no second fade.
            else -> DevelopSwap.CUT
        }
}
