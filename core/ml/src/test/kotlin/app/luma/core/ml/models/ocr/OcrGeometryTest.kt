package app.luma.core.ml.models.ocr

import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrGeometryTest {
    @Test
    fun widthChoiceUsesTheSmallestHeadThatCoversTheLine() {
        assertEquals(320, OcrGeometry.chooseRecWidth(120, listOf(320)).width)
        assertFalse(OcrGeometry.chooseRecWidth(120, listOf(320)).compressed)
        assertEquals(640, OcrGeometry.chooseRecWidth(500, listOf(320, 640, 960)).width)
        assertEquals(960, OcrGeometry.chooseRecWidth(900, listOf(320, 640, 960)).width)
    }

    @Test
    fun linesWiderThanEveryHeadAreCompressedNotDropped() {
        val choice = OcrGeometry.chooseRecWidth(1400, listOf(320))
        assertEquals(320, choice.width)
        assertTrue(choice.compressed)
    }

    @Test
    fun naturalWidthFollowsTheFixedRecognitionHeight() {
        // A 200 x 50 crop at height 48 keeps the aspect ratio.
        assertEquals(192, OcrGeometry.naturalRecWidth(200, 50, 48))
        assertEquals(1, OcrGeometry.naturalRecWidth(1, 500, 48))
    }

    @Test
    fun cropSizeAndTallRotationMatchThePaddleRule() {
        val wide = MinRect(100f, 100f, 40f, 10f, 0f).corners()
        val wideCrop = OcrGeometry.cropSize(OcrGeometry.orderQuad(wide))!!
        assertEquals(40, wideCrop.width)
        assertEquals(10, wideCrop.height)
        assertFalse(wideCrop.rotateCcw)

        val tall = MinRect(50f, 60f, 10f, 40f, 0f).corners()
        val tallCrop = OcrGeometry.cropSize(OcrGeometry.orderQuad(tall))!!
        assertTrue(tallCrop.rotateCcw)
    }

    @Test
    fun rotatedRectangleKeepsItsLongestEdgeAsCropWidth() {
        val corners = MinRect(100f, 100f, 60f, 12f, (PI / 6).toFloat()).corners()
        val ordered = OcrGeometry.orderQuad(corners)
        val size = OcrGeometry.cropSize(ordered)!!
        assertEquals(60f, size.width.toFloat(), 1.5f)
        assertEquals(12f, size.height.toFloat(), 1.5f)
        assertFalse(size.rotateCcw)
    }

    @Test
    fun warpOfTheIdentityQuadCopiesPixels() {
        val size = 8
        val pixels = IntArray(size * size) { i ->
            val x = i % size
            val y = i / size
            (0xff shl 24) or (x * 30 shl 16) or (y * 30 shl 8) or 7
        }
        val quad = floatArrayOf(0f, 0f, 8f, 0f, 8f, 8f, 0f, 8f)
        val warped = OcrPreprocess.warpQuad(pixels, size, size, quad, size, size)
        for (i in pixels.indices) {
            assertEquals("pixel $i", (pixels[i] and 0x00ffffff), (warped.argb[i] and 0x00ffffff))
        }
    }

    @Test
    fun counterClockwiseRotationIsWhatNumpyRot90Does() {
        // A 2x1 image [a, b] becomes 1x2 with [b; a].
        val a = 0xffff0000.toInt()
        val b = 0xff0000ff.toInt()
        val rotated = OcrPreprocess.rotateCcw(OcrPreprocess.Pixels(2, 1, intArrayOf(a, b)))
        assertEquals(1, rotated.width)
        assertEquals(2, rotated.height)
        assertEquals(b, rotated.argb[0])
        assertEquals(a, rotated.argb[1])
    }

    @Test
    fun detectionAndRecognitionNormalizationFollowTheModelCard() {
        val side = 4
        // Uniform mid-grey RGB image letterboxed into a square input.
        val grey = 128
        val pixels = IntArray(8 * 8) { (0xff shl 24) or (grey shl 16) or (grey shl 8) or grey }
        val out = FloatArray(3 * side * side)
        OcrPreprocess.detInput(pixels, 8, 8, side, out)
        val plane = side * side
        assertEquals((grey / 255f - 0.406f) / 0.225f, out[0], 1e-5f)
        assertEquals((grey / 255f - 0.456f) / 0.224f, out[plane], 1e-5f)
        assertEquals((grey / 255f - 0.485f) / 0.229f, out[2 * plane], 1e-5f)
    }

    @Test
    fun recognitionInputPadsTheRightSideWithNormalizedZeros() {
        val outW = 16
        val outH = 2
        val white = IntArray(4 * 1) { 0xffffffff.toInt() }
        val out = FloatArray(3 * outW * outH) { 7f }
        // Natural width for 4 x 1 at height 2 is 8.
        val content = 8
        OcrPreprocess.recInput(white, 4, 1, content, outW, outH, out)
        val plane = outW * outH
        assertEquals(1f, out[0], 1e-5f)
        assertEquals(1f, out[plane + content - 1], 1e-5f)
        assertEquals("padding is normalized zero", 0f, out[content], 0f)
        assertEquals(0f, out[plane + content], 0f)
    }

    @Test
    fun letterboxMappingInvertsThePadForNonSquareImages() {
        val side = 640
        // A 320x640 portrait image: scale 1, 160 px of black pad on each side.
        val pixels = IntArray(320 * 640) { 0xff808080.toInt() }
        val out = FloatArray(3 * side * side)
        val mapping = OcrPreprocess.detInput(pixels, 320, 640, side, out)
        assertEquals(1f, mapping.scale, 1e-6f)
        assertEquals(160f, mapping.padX, 1e-6f)
        assertEquals(0f, mapping.padY, 1e-6f)
        assertEquals(0f, mapping.normX(160f), 1e-6f)
        assertEquals(1f, mapping.normX(480f), 1e-6f)
        assertEquals(0.5f, mapping.normX(320f), 1e-6f)
        assertEquals(0.5f, mapping.normY(320f), 1e-6f)
    }

    @Test
    fun pointInQuadHandlesRotatedBoxes() {
        val quad = floatArrayOf(5f, 0f, 10f, 5f, 5f, 10f, 0f, 5f)
        assertTrue(OcrGeometry.polygonContains(quad, 5f, 5f))
        assertFalse(OcrGeometry.polygonContains(quad, 9f, 1f))
    }
}
