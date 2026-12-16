package app.luma.feature.editor.adjust

import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.Adjustments
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdjustMathTest {
    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun r(p: Int) = (p shr 16) and 0xFF

    private fun g(p: Int) = (p shr 8) and 0xFF

    private fun b(p: Int) = p and 0xFF

    private fun params(vararg pairs: Pair<AdjustParam, Float>): FloatArray {
        val out = FloatArray(Adjustments.Count)
        for ((p, v) in pairs) out[p.ordinal] = v
        return out
    }

    /** Deterministic pseudo-random image covering the 8-bit range. */
    private fun noise(w: Int, h: Int): IntArray {
        var seed = 12345
        return IntArray(w * h) {
            seed = seed * 1103515245 + 12345
            val v = seed ushr 8
            (0xFF shl 24) or (v and 0xFFFFFF)
        }
    }

    private fun single(px: Int, p: FloatArray): Int =
        AdjustMath.adjustPixels(intArrayOf(px), 1, 1, p)[0]

    @Test
    fun opposingCurvePointsPreserveOrderAndEndpoints() {
        for (sign in listOf(-1f, 1f)) {
            val p =
                params(
                    AdjustParam.CurveLow to sign,
                    AdjustParam.CurveMid to -sign,
                    AdjustParam.CurveHigh to sign,
                )
            val ramp = IntArray(256) { argb(it, it, it) }
            val out = AdjustMath.adjustPixels(ramp, 256, 1, p)
            assertEquals(ramp.first(), out.first())
            assertEquals(ramp.last(), out.last())
            for (i in 1..255) assertTrue(r(out[i]) >= r(out[i - 1]))
            assertTrue((r(out[64]) - 64) * sign > 18f)
            assertTrue((r(out[128]) - 128) * sign < -18f)
        }
    }

    @Test
    fun mixerWrapsRedInBothDirectionsAndLeavesOtherBandsAndGreyAlone() {
        val red = argb(255, 0, 0)
        val shift = params(AdjustParam.RedHue to -1f)
        assertTrue(b(single(red, shift)) in 127..128)
        assertTrue(g(single(red, params(AdjustParam.RedHue to 1f))) in 127..128)
        assertEquals(argb(0, 255, 0), single(argb(0, 255, 0), shift))
        val lighten = params(AdjustParam.RedLightness to 1f)
        assertEquals(argb(100, 100, 100), single(argb(100, 100, 100), lighten))
        assertTrue(g(single(red, lighten)) in 127..128)
        val grey = single(red, params(AdjustParam.RedSaturation to -1f))
        assertEquals(r(grey), g(grey))
        assertEquals(g(grey), b(grey))
    }

    @Test
    fun neutralReturnsInputWithinOneLsb() {
        val w = 32
        val h = 24
        val src = noise(w, h)
        val out = AdjustMath.adjustPixels(src, w, h, params())
        for (i in src.indices) {
            assertTrue(abs(r(src[i]) - r(out[i])) <= 1)
            assertTrue(abs(g(src[i]) - g(out[i])) <= 1)
            assertTrue(abs(b(src[i]) - b(out[i])) <= 1)
            assertEquals(src[i] ushr 24, out[i] ushr 24)
        }
        // Every 8-bit level round-trips through decode/encode.
        for (v in 0..255) {
            val o = single(argb(v, v, v), params())
            assertTrue("level $v -> ${r(o)}", abs(r(o) - v) <= 1)
        }
    }

    @Test
    fun neutralIsIdempotent() {
        val w = 16
        val h = 16
        val once = AdjustMath.adjustPixels(noise(w, h), w, h, params())
        val twice = AdjustMath.adjustPixels(once, w, h, params())
        assertTrue(once.contentEquals(twice))
    }

    @Test
    fun exposureIsMonotonic() {
        for (level in intArrayOf(20, 90, 128, 200)) {
            var prev = -1
            var e = -1f
            while (e <= 1f) {
                val o = single(argb(level, level, level), params(AdjustParam.Exposure to e))
                assertTrue("level $level at $e: ${g(o)} < $prev", g(o) >= prev)
                prev = g(o)
                e += 0.05f
            }
        }
        val mid = argb(100, 100, 100)
        assertTrue(g(single(mid, params(AdjustParam.Exposure to 0.5f))) > 100)
        assertTrue(g(single(mid, params(AdjustParam.Exposure to -0.5f))) < 100)
    }

    @Test
    fun saturationMinusOneGivesGrey() {
        val p = params(AdjustParam.Saturation to -1f)
        for (px in intArrayOf(argb(220, 40, 30), argb(10, 200, 90), argb(60, 70, 250))) {
            val o = single(px, p)
            assertTrue(abs(r(o) - g(o)) <= 1 && abs(g(o) - b(o)) <= 1)
        }
    }

    @Test
    fun warmthRaisesRedRelativeToBlue() {
        val grey = argb(128, 128, 128)
        val warm = single(grey, params(AdjustParam.Warmth to 0.6f))
        assertTrue(r(warm) > b(warm))
        val cool = single(grey, params(AdjustParam.Warmth to -0.6f))
        assertTrue(r(cool) < b(cool))
    }

    @Test
    fun contrastKeepsMidGreyFixed() {
        val mid = argb(128, 128, 128)
        for (c in floatArrayOf(-1f, -0.5f, 0.5f, 1f)) {
            val o = single(mid, params(AdjustParam.Contrast to c))
            assertTrue("contrast $c -> ${g(o)}", abs(g(o) - 128) <= 1)
        }
        // And actually changes contrast away from mid.
        val dark = single(argb(60, 60, 60), params(AdjustParam.Contrast to 1f))
        assertTrue(g(dark) < 60)
    }

    @Test
    fun vignetteLeavesCentrePixel() {
        val w = 33
        val h = 33
        val src = IntArray(w * h) { argb(150, 120, 90) }
        for (v in floatArrayOf(-1f, 1f)) {
            val out = AdjustMath.adjustPixels(src, w, h, params(AdjustParam.Vignette to v))
            val centre = (h / 2) * w + w / 2
            assertEquals(src[centre], out[centre])
            // Corners do change.
            assertTrue(out[0] != src[0])
        }
    }

    @Test
    fun vignetteFollowsTheFrameMapping() {
        // Frame centred on (9, 5) in a 2x scaled output: centre pixel (4, 2) stays.
        val w = 9
        val h = 5
        val src = IntArray(w * h) { argb(150, 150, 150) }
        val map = AdjustFrameMapping(m00 = 2f, m11 = 2f).setFrame(0f, 0f, 2f * w, 2f * h)
        val out = AdjustMath.adjustPixels(src, w, h, params(AdjustParam.Vignette to 1f), map)
        assertEquals(src[2 * w + 4], out[2 * w + 4])
    }

    @Test
    fun blacksMovesTheToeAndLeavesTheTopEnd() {
        // A true black is the one level Shadows cannot touch (their mask pins it); Blacks owns it.
        val black = single(argb(0, 0, 0), params(AdjustParam.Blacks to 1f))
        assertTrue("lifted black ${r(black)}", r(black) > 15)
        assertEquals(0, r(single(argb(0, 0, 0), params(AdjustParam.Shadows to 1f))))

        val crushed = single(argb(30, 30, 30), params(AdjustParam.Blacks to -1f))
        assertTrue("crushed ${r(crushed)}", r(crushed) < 30)

        val bright = single(argb(240, 240, 240), params(AdjustParam.Blacks to 1f))
        assertTrue(abs(r(bright) - 240) <= 2)
    }

    @Test
    fun whitesMovesTheTopEndAndLeavesTheToe() {
        val bright = single(argb(235, 235, 235), params(AdjustParam.Whites to 1f))
        assertTrue("raised ${r(bright)}", r(bright) > 235)
        // Shadows are already spent by 235, so this is a new control, not a second name for them.
        assertTrue(abs(r(single(argb(235, 235, 235), params(AdjustParam.Shadows to 1f))) - 235) <= 1)

        val pulled = single(argb(235, 235, 235), params(AdjustParam.Whites to -1f))
        assertTrue("pulled ${r(pulled)}", r(pulled) < 235)

        val dark = single(argb(20, 20, 20), params(AdjustParam.Whites to 1f))
        assertTrue(abs(r(dark) - 20) <= 2)
    }

    @Test
    fun whitesAndBlacksStillRoundTripNeutral() {
        val source = noise(16, 16)
        for (level in source.indices) {
            val px = source[level]
            val out =
                single(
                    px,
                    params(AdjustParam.Whites to 0f, AdjustParam.Blacks to 0f),
                )
            assertTrue(abs(r(px) - r(out)) <= 1)
            assertTrue(abs(g(px) - g(out)) <= 1)
            assertTrue(abs(b(px) - b(out)) <= 1)
        }
    }
}
