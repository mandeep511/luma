package app.luma.feature.editor.recipe

import kotlin.math.cos
import kotlin.math.sin

/**
 * A mutable 2D affine transform (`x' = a·x + c·y + e`, `y' = b·x + d·y + f`) with the same
 * post-concatenation semantics as `android.graphics.Matrix`. It's pure Kotlin so the recipe math is
 * unit-testable on the JVM, and mutable so gesture and draw code can reuse one instance per frame
 * without allocating.
 */
class Affine {
    var a = 1f
    var b = 0f
    var c = 0f
    var d = 1f
    var e = 0f
    var f = 0f

    fun reset(): Affine = apply {
        a = 1f
        b = 0f
        c = 0f
        d = 1f
        e = 0f
        f = 0f
    }

    fun set(o: Affine): Affine = apply {
        a = o.a
        b = o.b
        c = o.c
        d = o.d
        e = o.e
        f = o.f
    }

    /** this = M · this, where M = [ma mc me; mb md mf]. */
    private fun post(ma: Float, mb: Float, mc: Float, md: Float, me: Float, mf: Float): Affine {
        val na = ma * a + mc * b
        val nb = mb * a + md * b
        val nc = ma * c + mc * d
        val nd = mb * c + md * d
        val ne = ma * e + mc * f + me
        val nf = mb * e + md * f + mf
        a = na
        b = nb
        c = nc
        d = nd
        e = ne
        f = nf
        return this
    }

    fun postTranslate(dx: Float, dy: Float): Affine = apply {
        e += dx
        f += dy
    }

    fun postScale(sx: Float, sy: Float = sx): Affine = post(sx, 0f, 0f, sy, 0f, 0f)

    /** Clockwise on screen (y grows downward) for positive [degrees]. */
    fun postRotate(degrees: Float): Affine {
        val r = Math.toRadians(degrees.toDouble())
        val cs = cos(r).toFloat()
        val sn = sin(r).toFloat()
        return post(cs, sn, -sn, cs, 0f, 0f)
    }

    fun postConcat(o: Affine): Affine = post(o.a, o.b, o.c, o.d, o.e, o.f)

    fun mapX(x: Float, y: Float): Float = a * x + c * y + e

    fun mapY(x: Float, y: Float): Float = b * x + d * y + f

    /** Writes the inverse into [out]; returns false (leaving [out] untouched) when singular. */
    fun invertInto(out: Affine): Boolean {
        val det = a * d - b * c
        if (det == 0f || det.isNaN()) return false
        val ia = d / det
        val ib = -b / det
        val ic = -c / det
        val id = a / det
        out.a = ia
        out.b = ib
        out.c = ic
        out.d = id
        out.e = -(ia * e + ic * f)
        out.f = -(ib * e + id * f)
        return true
    }

    /** Row-major 3x3 values for `android.graphics.Matrix.setValues`. */
    fun toValues(out: FloatArray) {
        out[0] = a
        out[1] = c
        out[2] = e
        out[3] = b
        out[4] = d
        out[5] = f
        out[6] = 0f
        out[7] = 0f
        out[8] = 1f
    }

    override fun toString(): String = "Affine[$a $c $e; $b $d $f]"
}
