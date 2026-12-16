package app.luma.feature.editor.recipe

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The live crop in base *pixels*: centre plus width and height. Mutable on purpose: gestures update
 * it in place every frame without allocating. The rectangle is rotated by `-straighten` in base
 * space (on screen the frame is axis-aligned and the photo turns beneath it).
 */
class CropBox(var cx: Float = 0f, var cy: Float = 0f, var w: Float = 0f, var h: Float = 0f) {
    fun set(o: CropBox): CropBox = apply {
        cx = o.cx
        cy = o.cy
        w = o.w
        h = o.h
    }

    fun set(cx: Float, cy: Float, w: Float, h: Float): CropBox = apply {
        this.cx = cx
        this.cy = cy
        this.w = w
        this.h = h
    }

    fun copy(): CropBox = CropBox(cx, cy, w, h)

    val ratio: Float
        get() = if (h > 0f) w / h else 1f

    override fun toString(): String = "CropBox(cx=$cx, cy=$cy, w=$w, h=$h)"
}

/**
 * Pure crop geometry. Base space is `bw × bh` pixels. The key identity: a rectangle rotated about
 * its centre lies inside the axis-aligned image exactly when its axis-aligned bounding box does
 * (the box is spanned by the corners), so every containment test reduces to the half extents
 * [halfX]/[halfY]. Those are linear in (w, h), which makes the valid set convex: interpolating
 * between two valid crops at the same angle (a ratio animation) never leaves the photo.
 */
object CropMath {
    const val MaxStraighten = 45f

    /** Smallest crop edge, in source pixels. */
    const val MinCropPx = 32f

    private const val Eps = 1e-3f

    fun baseWidth(srcW: Int, srcH: Int, quarterTurns: Int): Int =
        if (quarterTurns % 2 == 0) srcW else srcH

    fun baseHeight(srcW: Int, srcH: Int, quarterTurns: Int): Int =
        if (quarterTurns % 2 == 0) srcH else srcW

    private fun absCos(deg: Float) = abs(cos(Math.toRadians(deg.toDouble())).toFloat())

    private fun absSin(deg: Float) = abs(sin(Math.toRadians(deg.toDouble())).toFloat())

    fun halfX(w: Float, h: Float, deg: Float): Float = (absCos(deg) * w + absSin(deg) * h) / 2f

    fun halfY(w: Float, h: Float, deg: Float): Float = (absSin(deg) * w + absCos(deg) * h) / 2f

    fun fits(box: CropBox, deg: Float, bw: Float, bh: Float): Boolean {
        val ex = halfX(box.w, box.h, deg)
        val ey = halfY(box.w, box.h, deg)
        return box.cx - ex >= -Eps * bw &&
            box.cx + ex <= bw * (1 + Eps) &&
            box.cy - ey >= -Eps * bh &&
            box.cy + ey <= bh * (1 + Eps)
    }

    /** Largest uniform scale of (w, h) that fits *somewhere* in the image at [deg]. */
    fun coverScale(w: Float, h: Float, deg: Float, bw: Float, bh: Float): Float {
        val ex = halfX(w, h, deg)
        val ey = halfY(w, h, deg)
        return min(bw / (2f * ex), bh / (2f * ey))
    }

    /** Largest uniform scale of the box that fits while keeping its centre. */
    fun scaleAtCenter(box: CropBox, deg: Float, bw: Float, bh: Float): Float {
        val ex = halfX(box.w, box.h, deg)
        val ey = halfY(box.w, box.h, deg)
        val cx = box.cx.coerceIn(0f, bw)
        val cy = box.cy.coerceIn(0f, bh)
        return min(min(cx / ex, (bw - cx) / ex), min(cy / ey, (bh - cy) / ey))
    }

    /** Moves the centre the least distance that puts the box inside the image. */
    fun clampCenter(box: CropBox, deg: Float, bw: Float, bh: Float) {
        val ex = halfX(box.w, box.h, deg)
        val ey = halfY(box.w, box.h, deg)
        box.cx = if (2f * ex >= bw) bw / 2f else box.cx.coerceIn(ex, bw - ex)
        box.cy = if (2f * ey >= bh) bh / 2f else box.cy.coerceIn(ey, bh - ey)
    }

    /** Shrinks (never grows) the box until it fits anywhere, then clamps the centre. */
    fun constrain(box: CropBox, deg: Float, bw: Float, bh: Float) {
        val s = coverScale(box.w, box.h, deg, bw, bh)
        if (s < 1f) {
            box.w *= s
            box.h *= s
        }
        clampCenter(box, deg, bw, bh)
    }

    /** Width of the largest crop of [ratio] (w / h) that fits the image at [deg]. */
    fun maxWidth(ratio: Float, deg: Float, bw: Float, bh: Float): Float {
        val cs = absCos(deg)
        val sn = absSin(deg)
        return min(bw / (cs + sn / ratio), bh / (sn + cs / ratio))
    }

    /** The largest crop of [ratio] centred in the image. */
    fun maxCrop(ratio: Float, deg: Float, bw: Float, bh: Float, out: CropBox = CropBox()): CropBox {
        val w = maxWidth(ratio, deg, bw, bh)
        return out.set(bw / 2f, bh / 2f, w, w / ratio)
    }

    /** How zoomed in [box] is: its area relative to the largest crop of the same shape, 0..1. */
    fun relativeZoom(box: CropBox, deg: Float, bw: Float, bh: Float): Float {
        val r = box.ratio
        val mw = maxWidth(r, deg, bw, bh)
        val maxArea = mw * (mw / r)
        return ((box.w * box.h) / maxArea).coerceIn(0f, 1f)
    }

    /**
     * Ratio switch. The new crop keeps the current focal centre and the current *relative* zoom: an
     * unzoomed crop becomes the largest crop of the new shape (as much content as possible), and a
     * tight crop stays equally tight instead of jumping back out. Then the centre is clamped.
     */
    fun reproject(
        box: CropBox,
        deg: Float,
        newRatio: Float,
        bw: Float,
        bh: Float,
        out: CropBox = CropBox(),
    ): CropBox {
        val zoom = relativeZoom(box, deg, bw, bh)
        val mw = maxWidth(newRatio, deg, bw, bh)
        // Snap tiny residuals so Original -> 1:1 -> Original returns to the full photo exactly.
        val s = if (zoom > 0.995f) 1f else sqrt(zoom)
        val w = max(mw * s, MinCropPx * max(1f, newRatio)).coerceAtMost(mw)
        out.set(box.cx, box.cy, w, w / newRatio)
        constrain(out, deg, bw, bh)
        return out
    }

    /**
     * Straighten: rotate about the crop centre keeping its shape. The crop shrinks only as much as
     * the new angle requires, measured from [start] (the crop when the gesture began), so turning
     * back towards 0° grows it back to where it was.
     */
    fun straighten(
        start: CropBox,
        newDeg: Float,
        bw: Float,
        bh: Float,
        out: CropBox = CropBox(),
    ): CropBox {
        out.set(start)
        val s = scaleAtCenter(out, newDeg, bw, bh)
        if (s < 1f) {
            out.w *= s
            out.h *= s
        }
        if (min(out.w, out.h) < MinCropPx) {
            val g = MinCropPx / min(out.w, out.h)
            out.w *= g
            out.h *= g
            constrain(out, newDeg, bw, bh)
        }
        return out
    }

    /**
     * Pinch and pan of the photo under a fixed frame. [zoom] > 1 magnifies (the crop gets smaller);
     * the base point under the focal point stays under it. [focalX]/[focalY] are relative to the
     * frame centre in screen pixels, [panX]/[panY] the centroid motion this frame, [k] the current
     * screen pixels per base pixel. Results are clamped: the photo always covers the frame.
     */
    fun pinch(
        box: CropBox,
        deg: Float,
        bw: Float,
        bh: Float,
        k: Float,
        zoom: Float,
        focalX: Float,
        focalY: Float,
        panX: Float,
        panY: Float,
        maxK: Float,
    ) {
        val r = Math.toRadians(deg.toDouble())
        val cs = cos(r).toFloat()
        val sn = sin(r).toFloat()
        // Inverse rotation R(-deg) maps a screen offset into base space.
        fun bx(x: Float, y: Float) = cs * x + sn * y

        fun by(x: Float, y: Float) = -sn * x + cs * y
        // Base point under the focal point before the change.
        val px = box.cx + bx(focalX, focalY) / k
        val py = box.cy + by(focalX, focalY) / k
        // Zoom limits: never smaller than MinCropPx or than maxK allows; never larger than fits.
        var z = zoom
        val minEdge = min(box.w, box.h)
        val maxZ = min(minEdge / MinCropPx, maxK / k).coerceAtLeast(1f)
        z = min(z, maxZ)
        val grow = coverScale(box.w, box.h, deg, bw, bh)
        z = max(z, 1f / grow)
        box.w /= z
        box.h /= z
        val k2 = k * z
        // Keep the focal point and follow the centroid.
        val fx = focalX + panX
        val fy = focalY + panY
        box.cx = px - bx(fx, fy) / k2
        box.cy = py - by(fx, fy) / k2
        clampCenter(box, deg, bw, bh)
    }

    /** Clockwise ([cw]) or counter-clockwise quarter turn of the whole picture, crop included. */
    fun rotateQuarter(box: CropBox, cw: Boolean, bw: Float, bh: Float) {
        val cx = box.cx
        val cy = box.cy
        if (cw) {
            box.cx = bh - cy
            box.cy = cx
        } else {
            box.cx = cy
            box.cy = bw - cx
        }
        val w = box.w
        box.w = box.h
        box.h = w
    }

    /** Horizontal mirror of the picture; the straighten angle changes sign (caller negates). */
    fun flip(box: CropBox, bw: Float) {
        box.cx = bw - box.cx
    }

    fun toNorm(box: CropBox, bw: Float, bh: Float): NormRect =
        NormRect(box.cx / bw, box.cy / bh, box.w / bw, box.h / bh)

    fun fromNorm(r: NormRect, bw: Float, bh: Float, out: CropBox = CropBox()): CropBox =
        out.set(r.cx * bw, r.cy * bh, r.w * bw, r.h * bh)

    /** Output pixel size at full resolution (oriented source pixels). */
    fun outputSize(g: Geometry, srcW: Int, srcH: Int): IntSize2 {
        val bw = baseWidth(srcW, srcH, g.quarterTurns)
        val bh = baseHeight(srcW, srcH, g.quarterTurns)
        return IntSize2(
            (g.crop.w * bw).roundToInt().coerceAtLeast(1),
            (g.crop.h * bh).roundToInt().coerceAtLeast(1),
        )
    }

    /** Oriented source pixels -> base pixels (quarter turns, then flip). */
    fun orientedToBase(g: Geometry, srcW: Int, srcH: Int, out: Affine): Affine =
        orientedToBase(g.quarterTurns, g.flipH, srcW, srcH, out)

    fun orientedToBase(
        quarterTurns: Int,
        flipH: Boolean,
        srcW: Int,
        srcH: Int,
        out: Affine,
    ): Affine {
        out.reset()
        when (Math.floorMod(quarterTurns, 4)) {
            1 -> out.postRotate(90f).postTranslate(srcH.toFloat(), 0f)
            2 -> out.postRotate(180f).postTranslate(srcW.toFloat(), srcH.toFloat())
            3 -> out.postRotate(270f).postTranslate(0f, srcW.toFloat())
        }
        if (flipH) {
            out.postScale(-1f, 1f).postTranslate(baseWidth(srcW, srcH, quarterTurns).toFloat(), 0f)
        }
        return out
    }

    /**
     * Oriented source pixels -> output pixels, where the output is the crop scaled by [scale] (1 =
     * full resolution). Preview and export both use this, so they agree by construction.
     */
    fun orientedToOutput(g: Geometry, srcW: Int, srcH: Int, scale: Float, out: Affine): Affine {
        val bw = baseWidth(srcW, srcH, g.quarterTurns).toFloat()
        val bh = baseHeight(srcW, srcH, g.quarterTurns).toFloat()
        orientedToBase(g, srcW, srcH, out)
        out.postTranslate(-g.crop.cx * bw, -g.crop.cy * bh)
        out.postRotate(g.straighten)
        out.postTranslate(g.crop.w * bw / 2f, g.crop.h * bh / 2f)
        out.postScale(scale)
        return out
    }
}

/** Width × height in pixels (pure Kotlin, so the math stays off android.util.Size). */
data class IntSize2(val width: Int, val height: Int) {
    val pixels: Long
        get() = width.toLong() * height
}
