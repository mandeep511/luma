package app.luma.feature.editor.recipe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AffineTest {
    private val tol = 1e-4f

    private fun assertMaps(m: Affine, x: Float, y: Float, ex: Float, ey: Float, eps: Float = tol) {
        assertEquals("x of ($x,$y)", ex, m.mapX(x, y), eps)
        assertEquals("y of ($x,$y)", ey, m.mapY(x, y), eps)
    }

    @Test
    fun identityMapsPointsToThemselves() {
        val m = Affine()
        assertMaps(m, 3f, -7f, 3f, -7f)
    }

    @Test
    fun postRotate90IsClockwiseOnScreen() {
        // y grows downward: +x axis turns to +y.
        val m = Affine().postRotate(90f)
        assertMaps(m, 1f, 0f, 0f, 1f)
        assertMaps(m, 0f, 1f, -1f, 0f)
    }

    @Test
    fun rotateThenScaleThenTranslateComposesInOrder() {
        val m = Affine().postRotate(90f).postScale(2f).postTranslate(10f, 5f)
        // (1,0) -> rot (0,1) -> scale (0,2) -> translate (10,7)
        assertMaps(m, 1f, 0f, 10f, 7f)
        // (2,3) -> rot (-3,2) -> scale (-6,4) -> translate (4,9)
        assertMaps(m, 2f, 3f, 4f, 9f)
    }

    @Test
    fun translateThenRotateDiffersFromRotateThenTranslate() {
        val tr = Affine().postTranslate(1f, 2f).postRotate(90f)
        // (0,0) -> (1,2) -> rot (-2,1)
        assertMaps(tr, 0f, 0f, -2f, 1f)
        val rt = Affine().postRotate(90f).postTranslate(1f, 2f)
        assertMaps(rt, 0f, 0f, 1f, 2f)
    }

    @Test
    fun nonUniformScale() {
        val m = Affine().postScale(2f, -3f).postTranslate(1f, 1f)
        assertMaps(m, 4f, 5f, 9f, -14f)
    }

    @Test
    fun postConcatEqualsApplyingTheSameOps() {
        val o = Affine().postRotate(30f).postTranslate(4f, -2f)
        val a = Affine().postScale(2f).postConcat(o)
        val b = Affine().postScale(2f).postRotate(30f).postTranslate(4f, -2f)
        assertMaps(a, 3f, 7f, b.mapX(3f, 7f), b.mapY(3f, 7f))
    }

    @Test
    fun invertIntoRoundTrips() {
        val m = Affine().postRotate(37f).postScale(1.5f, 0.5f).postTranslate(-12f, 40f)
        val inv = Affine()
        assertTrue(m.invertInto(inv))
        val pts = listOf(0f to 0f, 10f to -3f, -250f to 125f, 4000f to 3000f)
        for ((x, y) in pts) {
            val sx = m.mapX(x, y)
            val sy = m.mapY(x, y)
            assertMaps(inv, sx, sy, x, y, 1e-2f)
            // And the other way round.
            assertMaps(m, inv.mapX(x, y), inv.mapY(x, y), x, y, 1e-2f)
        }
    }

    @Test
    fun invertIntoSingularReturnsFalseAndLeavesOutUntouched() {
        val m = Affine().postScale(0f, 1f)
        val out = Affine().postTranslate(7f, 8f)
        assertFalse(m.invertInto(out))
        assertEquals(7f, out.e, 0f)
        assertEquals(8f, out.f, 0f)
        assertEquals(1f, out.a, 0f)
    }

    @Test
    fun resetAndSet() {
        val m = Affine().postRotate(12f).postTranslate(3f, 4f)
        val copy = Affine().set(m)
        assertMaps(copy, 5f, 6f, m.mapX(5f, 6f), m.mapY(5f, 6f))
        m.reset()
        assertMaps(m, 5f, 6f, 5f, 6f)
    }

    @Test
    fun toValuesIsRowMajor() {
        val m = Affine().postScale(2f, 3f).postTranslate(5f, 7f)
        val v = FloatArray(9)
        m.toValues(v)
        assertEquals(listOf(2f, 0f, 5f, 0f, 3f, 7f, 0f, 0f, 1f), v.toList())
    }
}
