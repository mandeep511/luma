package app.luma.feature.viewer.zoom

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.MutableRect

/**
 * Read-only view of a page's zoom for the image layer (tile selection) and the video layer. Values
 * are snapshot-state backed: read them in draw or in snapshotFlow, never in composition.
 *
 * Coordinates: the image is laid out at its fit size; zoom is a graphicsLayer transform of that
 * box.
 */
@Stable
interface ViewerZoomReadout {
    /** Scale relative to fit. 1 = fit; > 1 zoomed in. */
    val scale: Float

    /** True when no gesture or animation is moving the transform (tile decoding waits for this). */
    val isSettled: Boolean

    /**
     * Writes the visible part of the image into [out] as normalized coordinates (0..1 of the
     * oriented image), clamped to the image. Allocation-free.
     */
    fun visibleRegion(out: MutableRect)
}
