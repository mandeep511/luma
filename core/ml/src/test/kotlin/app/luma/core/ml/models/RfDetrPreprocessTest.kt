package app.luma.core.ml.models

import app.luma.core.ml.pipeline.Tensors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** ImageNet normalization and NCHW layout, checked on synthetic ARGB pixels (no Bitmap needed). */
class RfDetrPreprocessTest {
    private fun red() = 0xFFFF0000.toInt()
    private fun blue() = 0xFF0000FF.toInt()

    @Test
    fun fillsNchwWithImageNetMeanAndStdPerChannel() {
        val size = 2
        val pixels = IntArray(size * size) { red() }
        val out = FloatArray(RfDetrPreprocess.elements(size))

        RfDetrPreprocess.fillFromPixels(pixels, out, size)

        assertEquals(3 * size * size, out.size)
        val plane = size * size
        val redValue = (1f - Tensors.IMAGENET_MEAN[0]) / Tensors.IMAGENET_STD[0]
        val greenValue = (0f - Tensors.IMAGENET_MEAN[1]) / Tensors.IMAGENET_STD[1]
        val blueValue = (0f - Tensors.IMAGENET_MEAN[2]) / Tensors.IMAGENET_STD[2]
        for (i in 0 until plane) {
            assertEquals(redValue, out[i], 1e-5f)
            assertEquals(greenValue, out[plane + i], 1e-5f)
            assertEquals(blueValue, out[2 * plane + i], 1e-5f)
        }
        // Channel planes are laid out NCHW: R for every pixel, then G, then B.
        assertEquals(redValue, out[0], 1e-5f)
        assertEquals(redValue, out[plane - 1], 1e-5f)
    }

    @Test
    fun channelOrderIsRgbNotBgr() {
        val out = FloatArray(3)
        RfDetrPreprocess.fillFromPixels(intArrayOf(blue()), out, size = 1)
        // Blue pixel: R plane gets pure black, B plane gets pure white before normalization.
        assertEquals((0f - Tensors.IMAGENET_MEAN[0]) / Tensors.IMAGENET_STD[0], out[0], 1e-5f)
        assertEquals((0f - Tensors.IMAGENET_MEAN[1]) / Tensors.IMAGENET_STD[1], out[1], 1e-5f)
        assertEquals((1f - Tensors.IMAGENET_MEAN[2]) / Tensors.IMAGENET_STD[2], out[2], 1e-5f)
    }

    @Test
    fun defaultInputIs384AndThreePlanes() {
        assertEquals(384, RfDetrPreprocess.SIZE)
        assertEquals(3 * 384 * 384, RfDetrPreprocess.elements())
        // The pinned graph input is 442,368 floats (1.77 MB), and the helper refuses anything else.
        assertEquals(442_368, RfDetrPreprocess.elements())
        try {
            RfDetrPreprocess.fillFromPixels(IntArray(384 * 384), FloatArray(3), 384)
            fail("a 3-float buffer cannot hold a 384x384 NCHW tensor")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("needs"))
        }
        try {
            RfDetrPreprocess.fillFromPixels(IntArray(4), FloatArray(3 * 384 * 384), 384)
            fail("a 4-pixel array cannot fill a 384x384 frame")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("pixels"))
        }
    }

    @Test
    fun normalizationStaysFiniteForTheExtremes() {
        val size = 1
        val out = FloatArray(3)
        RfDetrPreprocess.fillFromPixels(intArrayOf(0xFF000000.toInt()), out, size)
        for (v in out) assertTrue(v.isFinite())
        RfDetrPreprocess.fillFromPixels(intArrayOf(0xFFFFFFFF.toInt()), out, size)
        for (v in out) assertTrue(v.isFinite())
    }
}
