package app.luma.feature.editor.crop

import app.luma.feature.editor.recipe.CropBox
import app.luma.feature.editor.recipe.CropMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandleDragTest {
    private val bw = 4000f
    private val bh = 3000f

    /**
     * A 2000x1500 crop centred in a 4000x3000 photo, fitted into an 800x800 viewport at (500,500).
     */
    private val box = CropBox(2000f, 1500f, 2000f, 1500f)

    // k = 0.4; the frame is l,t,r,b = 100,200,900,800; the photo spans -300..1300 x -100..1100.
    private val view = CropView().fit(box, 0f, 500f, 500f, 800f, 800f)
    private val frame = FloatArray(4).also { view.frameRect(box, 0f, it) }

    /** Larger than the photo on screen, so the photo is the binding limit. */
    private val bigViewport = floatArrayOf(-1000f, -1000f, 3000f, 3000f)

    private fun drag(
        edges: Int,
        dx: Float,
        dy: Float,
        ratio: Float? = null,
        minFramePx: Float = 48f,
        deg: Float = 0f,
        startBox: CropBox = box,
        v: CropView = view,
        f: FloatArray = frame,
        viewport: FloatArray = bigViewport,
    ): CropBox {
        val h = HandleDrag()
        h.start(edges, f, v, deg, bw, bh, ratio, viewport, minFramePx)
        assertEquals(edges, h.activeEdges)
        return h.drag(dx, dy, CropBox())
    }

    private fun left(b: CropBox) = b.cx - b.w / 2f

    private fun right(b: CropBox) = b.cx + b.w / 2f

    private fun top(b: CropBox) = b.cy - b.h / 2f

    private fun bottom(b: CropBox) = b.cy + b.h / 2f

    @Test
    fun setupIsAsExpected() {
        assertEquals(0.4f, view.k, 1e-6f)
        assertEquals(100f, frame[0], 1e-3f)
        assertEquals(200f, frame[1], 1e-3f)
        assertEquals(900f, frame[2], 1e-3f)
        assertEquals(800f, frame[3], 1e-3f)
        // No drag reproduces the start crop.
        val b = drag(Edge.Right or Edge.Bottom, 0f, 0f)
        assertEquals(box.cx, b.cx, 1e-2f)
        assertEquals(box.w, b.w, 1e-2f)
    }

    // ---- hitTest -------------------------------------------------------------------------------

    @Test
    fun hitTestCorners() {
        val s = 24f
        assertEquals(Edge.Left or Edge.Top, HandleDrag.hitTest(100f, 200f, frame, s))
        assertEquals(Edge.Right or Edge.Top, HandleDrag.hitTest(910f, 190f, frame, s))
        assertEquals(Edge.Right or Edge.Bottom, HandleDrag.hitTest(890f, 815f, frame, s))
        assertEquals(Edge.Left or Edge.Bottom, HandleDrag.hitTest(80f, 790f, frame, s))
    }

    @Test
    fun hitTestEdges() {
        val s = 24f
        assertEquals(Edge.Top, HandleDrag.hitTest(500f, 205f, frame, s))
        assertEquals(Edge.Bottom, HandleDrag.hitTest(500f, 820f, frame, s))
        assertEquals(Edge.Left, HandleDrag.hitTest(90f, 500f, frame, s))
        assertEquals(Edge.Right, HandleDrag.hitTest(880f, 500f, frame, s))
    }

    @Test
    fun hitTestInteriorAndOutside() {
        val s = 24f
        assertEquals(0, HandleDrag.hitTest(500f, 500f, frame, s))
        assertEquals(0, HandleDrag.hitTest(130f, 230f, frame, s))
        assertEquals(0, HandleDrag.hitTest(50f, 500f, frame, s))
        assertEquals(0, HandleDrag.hitTest(500f, 170f, frame, s))
        assertEquals(0, HandleDrag.hitTest(930f, 830f, frame, s))
    }

    @Test
    fun hitTestKeepsAnInteriorOnSmallFrames() {
        // 30 px frame with a 24 px slop: the bands shrink to a third, so the centre still pans.
        val small = floatArrayOf(100f, 100f, 130f, 130f)
        assertEquals(0, HandleDrag.hitTest(115f, 115f, small, 24f))
        assertEquals(Edge.Left or Edge.Top, HandleDrag.hitTest(100f, 100f, small, 24f))
    }

    // ---- free drags ----------------------------------------------------------------------------

    @Test
    fun freeCornerDragOutwardIsLimitedToThePhoto() {
        val b = drag(Edge.Right or Edge.Bottom, 1000f, 1000f)
        assertTrue("$b", CropMath.fits(b, 0f, bw, bh))
        assertEquals(4000f, right(b), 5f)
        assertEquals(3000f, bottom(b), 5f)
        // The opposite corner stays anchored.
        assertEquals(1000f, left(b), 0.1f)
        assertEquals(750f, top(b), 0.1f)

        val tl = drag(Edge.Left or Edge.Top, -1000f, -1000f)
        assertTrue("$tl", CropMath.fits(tl, 0f, bw, bh))
        assertEquals(0f, left(tl), 5f)
        assertEquals(0f, top(tl), 5f)
        assertEquals(3000f, right(tl), 0.1f)
        assertEquals(2250f, bottom(tl), 0.1f)
    }

    @Test
    fun freeCornerSlidesAlongABoundary() {
        // Horizontally blocked by the photo, vertically free.
        val b = drag(Edge.Right or Edge.Bottom, 1000f, 50f)
        assertTrue(CropMath.fits(b, 0f, bw, bh))
        assertEquals(4000f, right(b), 5f)
        assertEquals((800f + 50f + 100f) / 0.4f, bottom(b), 0.1f)
    }

    @Test
    fun freeCornerDragIsLimitedByTheViewport() {
        val vp = floatArrayOf(0f, 0f, 1000f, 1000f)
        val b = drag(Edge.Right or Edge.Bottom, 500f, 500f, viewport = vp)
        // Viewport right 1000 and bottom 1000 on screen -> base (1000+300)/0.4, (1000+100)/0.4.
        assertEquals(3250f, right(b), 0.1f)
        assertEquals(2750f, bottom(b), 0.1f)
    }

    @Test
    fun freeDragWhenStraightenedStaysInsideThePhoto() {
        val deg = 10f
        val v = CropView().fit(box, deg, 500f, 500f, 800f, 800f)
        val f = FloatArray(4).also { v.frameRect(box, deg, it) }
        for ((dx, dy) in listOf(1000f to 1000f, 1000f to 0f, -800f to 300f)) {
            val b = drag(Edge.Right or Edge.Bottom, dx, dy, deg = deg, v = v, f = f)
            assertTrue("($dx,$dy) $b", CropMath.fits(b, deg, bw, bh))
            assertTrue(b.w >= box.w - 1f || dx < 0f)
        }
    }

    // ---- locked drags --------------------------------------------------------------------------

    @Test
    fun lockedCornerDragKeepsTheRatio() {
        val r = 4f / 3f
        for ((dx, dy) in listOf(100f to 30f, -200f to 10f, 1000f to 1000f, 50f to -400f)) {
            val b = drag(Edge.Right or Edge.Bottom, dx, dy, ratio = r)
            assertEquals("($dx,$dy) $b", r, b.ratio, 1e-3f)
            assertTrue("($dx,$dy) $b", CropMath.fits(b, 0f, bw, bh))
            assertEquals(1000f, left(b), 0.1f)
            assertEquals(750f, top(b), 0.1f)
        }
        // A small drag lands on the projection onto the diagonal.
        val b = drag(Edge.Right or Edge.Bottom, 100f, 30f, ratio = r)
        val s = (900f * 800f + 630f * 600f) / (800f * 800f + 600f * 600f)
        assertEquals(800f * s / 0.4f, b.w, 0.1f)
    }

    @Test
    fun lockedCornerDragWhenStraightenedKeepsTheRatio() {
        val deg = 10f
        val r = 4f / 3f
        val v = CropView().fit(box, deg, 500f, 500f, 800f, 800f)
        val f = FloatArray(4).also { v.frameRect(box, deg, it) }
        for ((dx, dy) in listOf(1000f to 1000f, -1000f to -1000f, 100f to 0f)) {
            for (e in listOf(Edge.Right or Edge.Bottom, Edge.Left or Edge.Top)) {
                val b = drag(e, dx, dy, ratio = r, deg = deg, v = v, f = f)
                assertEquals("e=$e ($dx,$dy) $b", r, b.ratio, 1e-3f)
                assertTrue("e=$e ($dx,$dy) $b", CropMath.fits(b, deg, bw, bh))
            }
        }
    }

    @Test
    fun minSizeIsEnforced() {
        // Free: the frame never gets below minFramePx on screen.
        val free = drag(Edge.Left or Edge.Top, 2000f, 2000f, minFramePx = 48f)
        assertEquals(48f, free.w * view.k, 1e-2f)
        assertEquals(48f, free.h * view.k, 1e-2f)
        // Locked: the short side is the minimum.
        val locked =
            drag(Edge.Right or Edge.Bottom, -2000f, -2000f, ratio = 4f / 3f, minFramePx = 48f)
        assertEquals(48f, locked.h * view.k, 1e-2f)
        assertEquals(4f / 3f, locked.ratio, 1e-3f)
        val portrait =
            drag(Edge.Right or Edge.Bottom, -2000f, -2000f, ratio = 3f / 4f, minFramePx = 48f)
        assertEquals(48f, portrait.w * view.k, 1e-2f)
        // A tiny screen minimum still respects MinCropPx in source pixels.
        val tiny = drag(Edge.Right or Edge.Bottom, -2000f, -2000f, minFramePx = 1f)
        assertEquals(CropMath.MinCropPx, tiny.w, 1e-2f)
        assertEquals(CropMath.MinCropPx, tiny.h, 1e-2f)
        val tinyEdge = drag(Edge.Right, -2000f, 0f, ratio = 2f, minFramePx = 1f)
        assertEquals(CropMath.MinCropPx, tinyEdge.h, 1e-2f)
    }

    @Test
    fun lockedEdgeDragGrowsSymmetrically() {
        val r = 4f / 3f
        // Right edge: the left edge stays, height grows evenly about the centre.
        val b = drag(Edge.Right, 100f, 0f, ratio = r)
        assertEquals(900f / 0.4f, b.w, 0.1f)
        assertEquals(675f / 0.4f, b.h, 0.1f)
        assertEquals(1000f, left(b), 0.1f)
        assertEquals(box.cy, b.cy, 0.1f)
        assertEquals(1500f - top(b), bottom(b) - 1500f, 0.1f)

        // Bottom edge: the top stays, width grows evenly about the centre.
        val v = drag(Edge.Bottom, 0f, 60f, ratio = r)
        assertEquals(660f / 0.4f, v.h, 0.1f)
        assertEquals(880f / 0.4f, v.w, 0.1f)
        assertEquals(750f, top(v), 0.1f)
        assertEquals(box.cx, v.cx, 0.1f)

        // Left edge, large drag: limited by the photo but still centred vertically.
        val l = drag(Edge.Left, -2000f, 0f, ratio = r)
        assertEquals(r, l.ratio, 1e-3f)
        assertEquals(box.cy, l.cy, 0.1f)
        assertEquals(3000f, right(l), 0.1f)
        assertTrue(CropMath.fits(l, 0f, bw, bh))
    }

    @Test
    fun boxFromFrameInvertsFrameRect() {
        for (deg in listOf(0f, 10f, -33f)) {
            val b = CropBox(1234f, 987f, 1500f, 900f)
            val v = CropView().fit(b, deg, 400f, 300f, 700f, 500f)
            val f = FloatArray(4)
            v.frameRect(b, deg, f)
            // Fitted and centred in the viewport.
            assertEquals(400f, (f[0] + f[2]) / 2f, 1e-2f)
            assertEquals(300f, (f[1] + f[3]) / 2f, 1e-2f)
            val back = v.boxFromFrame(f[0], f[1], f[2], f[3], deg, CropBox())
            assertEquals(b.cx, back.cx, 1e-2f)
            assertEquals(b.cy, back.cy, 1e-2f)
            assertEquals(b.w, back.w, 1e-2f)
            assertEquals(b.h, back.h, 1e-2f)
        }
    }
}
