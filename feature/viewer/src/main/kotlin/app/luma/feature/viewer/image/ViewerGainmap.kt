package app.luma.feature.viewer.image

import android.graphics.Bitmap
import android.graphics.Gainmap
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * The API-agnostic face of [HdrGainmap] for the draw node.
 *
 * The node runs on every API level, while the concrete handle only exists on API 34+. Calling
 * through this interface keeps the platform type out of the node's call sites (and out of lint's
 * `NewApi` analysis); the only place the platform class is touched is behind the guarded
 * [HdrGainmap.of] factory.
 */
internal interface HdrGainmapHandle {
    fun arm()

    fun setFraction(fraction: Float)

    fun full()
}

/**
 * The live gain map of the viewer's sharpest frame.
 *
 * Google Photos keeps the `Gainmap` object itself and animates its `ratioMax` during the HDR
 * reveal (`azcd` case 19 / `yng`); the same mutable object is read by the hardware canvas on
 * every draw. We do the same.
 *
 * Only created on API 34+ (Ultra HDR decoding) and only when the map can actually boost
 * something. Nothing here is on a per-frame path except [setFraction], which writes three
 * floats into an existing native object.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal class HdrGainmap private constructor(
    private val gainmap: Gainmap,
    private val ratioMin: FloatArray,
    private val ratioMax: FloatArray,
) : HdrGainmapHandle {
    override fun arm() {
        gainmap.setRatioMax(ratioMin[0], ratioMin[1], ratioMin[2])
    }

    override fun setFraction(fraction: Float) {
        gainmap.setRatioMax(
            HdrReveal.ratioAt(ratioMin[0], ratioMax[0], fraction),
            HdrReveal.ratioAt(ratioMin[1], ratioMax[1], fraction),
            HdrReveal.ratioAt(ratioMin[2], ratioMax[2], fraction),
        )
    }

    /** Back to the file's own rendition: used when the page leaves, closes or motion is cut. */
    override fun full() {
        gainmap.setRatioMax(ratioMax[0], ratioMax[1], ratioMax[2])
    }

    companion object {
        @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        fun of(bitmap: Bitmap): HdrGainmap? {
            if (Build.VERSION.SDK_INT < 34 || !bitmap.hasGainmap()) return null
            val gainmap = bitmap.gainmap ?: return null
            val min = gainmap.ratioMin.copyOf()
            val max = gainmap.ratioMax.copyOf()
            if (min.size != 3 || max.size != 3) return null
            // Invalid metadata must fall back to the SDR rendition, never invent a boost.
            if (max.indices.any { max[it] < min[it] }) return null
            // A map that cannot raise any channel above its own minimum has nothing to reveal;
            // keeping it would only add metadata and a needless window-mode switch.
            if (max[0] <= min[0] && max[1] <= min[1] && max[2] <= min[2]) return null
            return HdrGainmap(gainmap, min, max)
        }
    }
}
