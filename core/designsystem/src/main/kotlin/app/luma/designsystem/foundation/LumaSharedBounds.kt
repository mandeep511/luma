package app.luma.designsystem.foundation

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Rect
import app.luma.designsystem.theme.LumaLens
import kotlin.math.max
import kotlin.math.min

/**
 * One frame of the grid to viewer hand-off (motion.md 8a): the photo is always a single snapshot of
 * {clip rect, image rect, corner radius}, in px in the shared overlay's coordinates. The open is
 * `lerp(tile, fit, p)` with `p` on [app.luma.designsystem.theme.LumaSprings.glide]; bounds, crop
 * and corners ride the same progress, so the photo stays one continuous object.
 *
 * Mutable on purpose: a screen keeps one instance per role (tile, fit, current) and rewrites it in
 * place every frame, so the transition allocates nothing. Read it only in layout or draw (for
 * example `graphicsLayer { }` or a draw node), never in composition.
 */
@Stable
class LumaMediaSnapshot {
    var clipLeft = 0f
    var clipTop = 0f
    var clipRight = 0f
    var clipBottom = 0f
    var imageLeft = 0f
    var imageTop = 0f
    var imageRight = 0f
    var imageBottom = 0f
    /** Corner radius of the clip (px). */
    var corner = 0f

    val clipWidth: Float
        get() = clipRight - clipLeft

    val clipHeight: Float
        get() = clipBottom - clipTop

    val imageWidth: Float
        get() = imageRight - imageLeft

    val imageHeight: Float
        get() = imageBottom - imageTop

    fun setClip(left: Float, top: Float, right: Float, bottom: Float) {
        clipLeft = left
        clipTop = top
        clipRight = right
        clipBottom = bottom
    }

    fun setImage(left: Float, top: Float, right: Float, bottom: Float) {
        imageLeft = left
        imageTop = top
        imageRight = right
        imageBottom = bottom
    }

    fun set(other: LumaMediaSnapshot) {
        setClip(other.clipLeft, other.clipTop, other.clipRight, other.clipBottom)
        setImage(other.imageLeft, other.imageTop, other.imageRight, other.imageBottom)
        corner = other.corner
    }

    /** Allocates; for tests and logging, never per frame. */
    fun clipRect(): Rect = Rect(clipLeft, clipTop, clipRight, clipBottom)

    /** Allocates; for tests and logging, never per frame. */
    fun imageRect(): Rect = Rect(imageLeft, imageTop, imageRight, imageBottom)
}

/** Pure geometry for the shared photo (motion.md 8a). Every function writes into [out]. */
object LumaSharedMedia {
    /**
     * The tile snapshot: clip = the tile's rect, image = the photo centre-cropped to cover it (the
     * grid's own crop), corner = the tile radius.
     */
    fun tile(
        out: LumaMediaSnapshot,
        tile: Rect,
        imageWidth: Float,
        imageHeight: Float,
        cornerPx: Float,
    ): LumaMediaSnapshot {
        out.setClip(tile.left, tile.top, tile.right, tile.bottom)
        coverInto(out, tile.left, tile.top, tile.width, tile.height, imageWidth, imageHeight)
        out.corner = cornerPx
        return out
    }

    /**
     * The fit snapshot: the whole photo fitted inside [container] (centred), with the clip equal to
     * the image and square corners (viewer, motion.md 8a: corners go 8 to 0dp).
     */
    fun fit(
        out: LumaMediaSnapshot,
        container: Rect,
        imageWidth: Float,
        imageHeight: Float,
        cornerPx: Float = 0f,
    ): LumaMediaSnapshot {
        val w = max(imageWidth, 1f)
        val h = max(imageHeight, 1f)
        val s = min(container.width / w, container.height / h)
        val dw = w * s
        val dh = h * s
        val l = container.left + (container.width - dw) / 2f
        val t = container.top + (container.height - dh) / 2f
        out.setImage(l, t, l + dw, t + dh)
        out.setClip(l, t, l + dw, t + dh)
        out.corner = cornerPx
        return out
    }

    /** `out = a + (b - a) * p` for every field. [p] may leave 0..1 (velocity-carried overshoot). */
    fun lerp(
        out: LumaMediaSnapshot,
        a: LumaMediaSnapshot,
        b: LumaMediaSnapshot,
        p: Float,
    ): LumaMediaSnapshot {
        out.setClip(
            LumaLens.lerp(a.clipLeft, b.clipLeft, p),
            LumaLens.lerp(a.clipTop, b.clipTop, p),
            LumaLens.lerp(a.clipRight, b.clipRight, p),
            LumaLens.lerp(a.clipBottom, b.clipBottom, p),
        )
        out.setImage(
            LumaLens.lerp(a.imageLeft, b.imageLeft, p),
            LumaLens.lerp(a.imageTop, b.imageTop, p),
            LumaLens.lerp(a.imageRight, b.imageRight, p),
            LumaLens.lerp(a.imageBottom, b.imageBottom, p),
        )
        out.corner = max(0f, LumaLens.lerp(a.corner, b.corner, p))
        return out
    }

    /**
     * Progress velocity for a release that flies from [from] to [to] with finger velocity ([vx],
     * [vy]) px/s: the velocity projected onto the clip-centre travel (motion.md 3.2).
     */
    fun progressVelocity(
        from: LumaMediaSnapshot,
        to: LumaMediaSnapshot,
        vx: Float,
        vy: Float,
    ): Float {
        val dx = (to.clipLeft + to.clipRight - from.clipLeft - from.clipRight) / 2f
        val dy = (to.clipTop + to.clipBottom - from.clipTop - from.clipBottom) / 2f
        return LumaLens.progressVelocity(vx, vy, dx, dy)
    }

    /** Drag-to-dismiss scale: `1 - (1 - min) × clamp(dy / range)` (motion.md 8a). */
    fun dismissScale(dyPx: Float, rangePx: Float, minScale: Float = 0.70f): Float {
        if (rangePx <= 0f) return 1f
        return 1f - (1f - minScale) * (dyPx / rangePx).coerceIn(0f, 1f)
    }

    /** Viewer canvas opacity during drag-to-dismiss: `1 - 0.92 × clamp(dy / range)`. */
    fun dismissCanvasAlpha(dyPx: Float, rangePx: Float): Float {
        if (rangePx <= 0f) return 1f
        return 1f - 0.92f * (dyPx / rangePx).coerceIn(0f, 1f)
    }

    private fun coverInto(
        out: LumaMediaSnapshot,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        imageWidth: Float,
        imageHeight: Float,
    ) {
        val w = max(imageWidth, 1f)
        val h = max(imageHeight, 1f)
        val s = max(width / w, height / h)
        val dw = w * s
        val dh = h * s
        val l = left + (width - dw) / 2f
        val t = top + (height - dh) / 2f
        out.setImage(l, t, l + dw, t + dh)
    }
}
