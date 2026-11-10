package app.luma.feature.editor.export

import androidx.exifinterface.media.ExifInterface
import app.luma.core.model.ExportFormat
import app.luma.feature.editor.recipe.Affine
import app.luma.feature.editor.recipe.CropMath
import app.luma.feature.editor.recipe.Geometry
import app.luma.feature.editor.recipe.IntSize2
import app.luma.feature.editor.recipe.NormRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportMathTest {
    @Test
    fun longEdgeCapKeepsTheShape() {
        assertEquals(IntSize2(2048, 1536), ExportMath.capLongEdge(IntSize2(4000, 3000), 2048))
        assertEquals(IntSize2(400, 300), ExportMath.capLongEdge(IntSize2(400, 300), 2048))
        assertEquals(IntSize2(400, 300), ExportMath.capLongEdge(IntSize2(400, 300), null))
    }

    @Test
    fun memoryCapFitsTheBudget() {
        val budget = 128L * 1024 * 1024
        val s = ExportMath.capForMemory(IntSize2(16000, 12000), budget, hdr = false)
        assertTrue(s.pixels * 4 + ExportMath.OVERHEAD_BYTES <= budget)
        assertEquals(16000f / 12000f, s.width.toFloat() / s.height, 0.01f)
        assertEquals(
            IntSize2(1000, 800),
            ExportMath.capForMemory(IntSize2(1000, 800), budget, hdr = true),
        )
    }

    @Test
    fun formatsResolveToPlatformEncoders() {
        assertEquals(
            ResolvedFormat.Jpeg,
            ExportMath.resolveFormat(ExportFormat.Original, "image/heic"),
        )
        assertEquals(
            ResolvedFormat.Png,
            ExportMath.resolveFormat(ExportFormat.Original, "image/png"),
        )
        assertEquals(
            ResolvedFormat.Webp,
            ExportMath.resolveFormat(ExportFormat.Original, "image/webp"),
        )
        assertEquals(ResolvedFormat.Jpeg, ExportMath.resolveFormat(ExportFormat.Heif, "image/jpeg"))
        assertEquals("IMG_1-edited.png", ExportMath.displayName("IMG_1.jpg", ResolvedFormat.Png))
    }

    @Test
    fun exportScaleMapsTheCropOntoTheOutput() {
        val g = Geometry(quarterTurns = 1, straighten = 4f, crop = NormRect(0.5f, 0.5f, 0.5f, 0.4f))
        val out = ExportMath.capLongEdge(ExportMath.requested(g, 4000, 3000), 1000)
        val s = ExportMath.scale(g, 4000, 3000, out)
        val m = CropMath.orientedToOutput(g, 4000, 3000, s, Affine())
        // The crop centre in base space lands in the output centre.
        val toBase = CropMath.orientedToBase(1, false, 4000, 3000, Affine())
        val inv = Affine().also { toBase.invertInto(it) }
        val cx = 0.5f * 3000
        val cy = 0.5f * 4000
        val ox = inv.mapX(cx, cy)
        val oy = inv.mapY(cx, cy)
        assertEquals(out.width / 2f, m.mapX(ox, oy), 1f)
        assertEquals(out.height / 2f, m.mapY(ox, oy), 1f)
    }

    @Test
    fun everyExifOrientationMapsTheRawImageOntoTheOrientedRectangle() {
        for (code in 1..8) {
            val m = Orientation.rawToOriented(code, 40, 30, Affine())
            val ow = if (Orientation.swapsAxes(code)) 30f else 40f
            val oh = if (Orientation.swapsAxes(code)) 40f else 30f
            for ((x, y) in listOf(0f to 0f, 40f to 0f, 0f to 30f, 40f to 30f)) {
                val ox = m.mapX(x, y)
                val oy = m.mapY(x, y)
                assertTrue("code $code", (ox == 0f || ox == ow) && (oy == 0f || oy == oh))
            }
        }
        // Rotate 90: the raw top-left corner goes to the top-right.
        val r90 = Orientation.rawToOriented(ExifInterface.ORIENTATION_ROTATE_90, 40, 30, Affine())
        assertEquals(30f, r90.mapX(0f, 0f), 0f)
        assertEquals(0f, r90.mapY(0f, 0f), 0f)
    }

    @Test
    fun regionSampleSizeNeverDropsBelowTheDensity() {
        assertEquals(1, RegionDecoderTileSource.sampleSizeFor(1f))
        assertEquals(1, RegionDecoderTileSource.sampleSizeFor(0.6f))
        assertEquals(2, RegionDecoderTileSource.sampleSizeFor(0.5f))
        assertEquals(4, RegionDecoderTileSource.sampleSizeFor(0.2f))
    }
}
