package app.luma.feature.editor.markup

import app.luma.feature.editor.recipe.Affine
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RedactStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactionMathTest {
    private val srcW = 4000
    private val srcH = 3000

    /** A sampler whose colour depends on x only: left half black, right half white. */
    private val halves = PixelSampler { x, _ ->
        if (x < srcW / 2f) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    @Test
    fun thinRectanglesGetBlocksAtLeastTheMinimumSize() {
        // A one-line strip of text: 0.5% of the long edge tall.
        val node = MarkupNode.Redact(RedactStyle.Pixelate, 0.5f, 0.5f, 0.3f, 0.005f)
        val grid = RedactionMath.pixelateGrid(node, srcW, srcH)
        assertEquals(1, grid.height)
        assertTrue(
            RedactionMath.blockPx(node, srcW, srcH) >= srcW * RedactionMath.PIXEL_BLOCK_OF_LONG_EDGE
        )
    }

    @Test
    fun pixelateAveragesEachBlock() {
        val node = MarkupNode.Redact(RedactStyle.Pixelate, 0.5f, 0.5f, 0.2f, 0.2f)
        val grid = RedactionMath.pixelateGrid(node, srcW, srcH)
        val colors = RedactionMath.pixelate(node, srcW, srcH, halves)
        assertEquals(grid.width * grid.height, colors.size)
        assertEquals(0xFF000000.toInt(), colors[0])
        assertEquals(0xFFFFFFFF.toInt(), colors[grid.width - 1])
    }

    @Test
    fun blurIsResolutionIndependent() {
        val node = MarkupNode.Redact(RedactStyle.Blur, 0.5f, 0.5f, 0.2f, 0.1f)
        val a = RedactionMath.blurPatchSize(node, srcW, srcH)
        val b = RedactionMath.blurPatchSize(node.copy(), srcW * 2, srcH * 2)
        assertEquals(a, b)
        val patch = RedactionMath.blur(node, srcW, srcH, halves)
        // Edges stay dark and light; the middle is a gradient.
        val mid = patch[(a.height / 2) * a.width + a.width / 2] and 0xFF
        assertTrue(mid in 40..215)
    }

    @Test
    fun rotatedBoundsContainTheCorners() {
        val node = MarkupNode.Redact(RedactStyle.Solid, 0.5f, 0.5f, 0.2f, 0.1f, rotation = 30f)
        val b = RedactionMath.bounds(node, srcW, srcH, FloatArray(4))
        val m = RedactionMath.localToOriented(node, srcW, srcH, Affine())
        for ((u, v) in listOf(0f to 0f, 800f to 0f, 0f to 400f, 800f to 400f)) {
            val x = m.mapX(u, v)
            val y = m.mapY(u, v)
            assertTrue(
                x >= b[0] - 0.01f && x <= b[2] + 0.01f && y >= b[1] - 0.01f && y <= b[3] + 0.01f
            )
        }
    }

    @Test
    fun intArraySamplerInterpolates() {
        val px = intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt())
        val s = IntArraySampler(px, 2, 1, Affine())
        assertEquals(0xFF000000.toInt(), s.sample(0.5f, 0.5f))
        assertEquals(0xFF808080.toInt(), s.sample(1f, 0.5f))
    }
}
