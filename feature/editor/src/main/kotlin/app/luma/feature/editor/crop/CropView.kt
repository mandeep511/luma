package app.luma.feature.editor.crop

import app.luma.feature.editor.recipe.Affine
import app.luma.feature.editor.recipe.CropBox
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * How base space lands on screen: `screen = T + k·R(θ)·base`. At rest the view is *derived* from
 * the crop (the frame is fitted and centred in the viewport), so pinch, pan, straighten and ratio
 * animations only change the crop and the view follows. Only a handle drag freezes the view (the
 * photo must stay still under the finger while the frame changes); on release the view settles
 * from the frozen pose back to the derived one, carrying photo and frame together.
 */
class CropView(var k: Float = 1f, var tx: Float = 0f, var ty: Float = 0f) {
    fun set(o: CropView): CropView = apply {
        k = o.k
        tx = o.tx
        ty = o.ty
    }

    /** Fit [box] at [deg] into the viewport (centre [vcx],[vcy], size [vw]×[vh]). */
    fun fit(box: CropBox, deg: Float, vcx: Float, vcy: Float, vw: Float, vh: Float): CropView {
        k = min(vw / box.w, vh / box.h)
        val r = Math.toRadians(deg.toDouble())
        val cs = cos(r).toFloat()
        val sn = sin(r).toFloat()
        tx = vcx - k * (cs * box.cx - sn * box.cy)
        ty = vcy - k * (sn * box.cx + cs * box.cy)
        return this
    }

    fun lerp(from: CropView, to: CropView, t: Float): CropView {
        k = from.k + (to.k - from.k) * t
        tx = from.tx + (to.tx - from.tx) * t
        ty = from.ty + (to.ty - from.ty) * t
        return this
    }

    /** Base -> screen affine. */
    fun baseToScreen(deg: Float, out: Affine): Affine =
        out.reset().postRotate(deg).postScale(k).postTranslate(tx, ty)

    /** Screen rect of the (axis-aligned on screen) crop frame, into [out] as l,t,r,b. */
    fun frameRect(box: CropBox, deg: Float, out: FloatArray) {
        val r = Math.toRadians(deg.toDouble())
        val cs = cos(r).toFloat()
        val sn = sin(r).toFloat()
        val sx = tx + k * (cs * box.cx - sn * box.cy)
        val sy = ty + k * (sn * box.cx + cs * box.cy)
        val hw = box.w * k / 2f
        val hh = box.h * k / 2f
        out[0] = sx - hw
        out[1] = sy - hh
        out[2] = sx + hw
        out[3] = sy + hh
    }

    /** Inverse of [frameRect]: the crop whose frame is the screen rect l,t,r,b. */
    fun boxFromFrame(l: Float, t: Float, r: Float, b: Float, deg: Float, out: CropBox): CropBox {
        val rad = Math.toRadians(deg.toDouble())
        val cs = cos(rad).toFloat()
        val sn = sin(rad).toFloat()
        val dx = ((l + r) / 2f - tx) / k
        val dy = ((t + b) / 2f - ty) / k
        // R(-θ)
        return out.set(cs * dx + sn * dy, -sn * dx + cs * dy, (r - l) / k, (b - t) / k)
    }
}
