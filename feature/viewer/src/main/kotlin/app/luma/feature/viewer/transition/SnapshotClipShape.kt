package app.luma.feature.viewer.transition

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * The flying photo's clip, in the photo box's local coordinates. graphicsLayer only rebuilds the
 * outline when the shape instance changes, so the transition alternates between two mutable
 * instances ([SnapshotClips.next]) instead of allocating a shape per frame.
 */
class SnapshotClipShape : Shape {
    private var l = 0f
    private var t = 0f
    private var r = 0f
    private var b = 0f
    private var radius = 0f

    fun set(s: PhotoSnapshot) {
        l = s.clipL
        t = s.clipT
        r = s.clipR
        b = s.clipB
        radius = s.corner
    }

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val right = if (r <= l) size.width else r
        val bottom = if (b <= t) size.height else b
        return Outline.Rounded(RoundRect(l, t, right, bottom, CornerRadius(radius, radius)))
    }
}

/** Double buffer of [SnapshotClipShape]s. */
class SnapshotClips {
    private val a = SnapshotClipShape()
    private val b = SnapshotClipShape()
    private var flip = false

    fun next(s: PhotoSnapshot): Shape {
        flip = !flip
        val shape = if (flip) a else b
        shape.set(s)
        return shape
    }
}
