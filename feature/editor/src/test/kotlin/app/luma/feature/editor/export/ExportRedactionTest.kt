package app.luma.feature.editor.export

import android.graphics.Bitmap
import android.graphics.Color
import app.luma.feature.editor.markup.PixelSampler
import app.luma.feature.editor.markup.RegionSampler
import app.luma.feature.editor.recipe.Affine
import app.luma.feature.editor.recipe.EditRecipe
import app.luma.feature.editor.recipe.Geometry
import app.luma.feature.editor.recipe.IntSize2
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RedactStyle
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowNativeBitmap
import org.robolectric.util.ReflectionHelpers.ClassParameter.from

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ExportRedactionTest {
    @Test
    fun rotatedPixelRedactionOverlappingSourceCornerFailsWhenSamplingIsUnavailable() {
        for (style in listOf(RedactStyle.Pixelate, RedactStyle.Blur)) {
            assertThrows(IOException::class.java) {
                runTest {
                    val recipe =
                        EditRecipe.Identity.copy(
                            markup =
                                listOf(MarkupNode.Redact(style, -0.05f, -2f / 30f, 0.2f, 0.2f, 45f))
                        )
                    ExportRenderer.render(unavailableSource(), recipe, IntSize2(40, 30), false) {}
                        .bitmap
                        .recycle()
                }
            }
        }
    }

    @Test
    fun pixelRedactionsTouchingSourceEdgesDoNotPreventExport() = runTest {
        val centers = listOf(-0.1f to 0.5f, 1.1f to 0.5f, 0.5f to -4f / 30f, 0.5f to 34f / 30f)
        for (style in listOf(RedactStyle.Pixelate, RedactStyle.Blur)) {
            for ((cx, cy) in centers) {
                val recipe =
                    EditRecipe.Identity.copy(
                        markup = listOf(MarkupNode.Redact(style, cx, cy, 0.2f, 0.2f))
                    )
                ExportRenderer.render(unavailableSource(), recipe, IntSize2(40, 30), false) {}
                    .bitmap
                    .recycle()
            }
        }
    }

    @Test
    fun pixelRedactionsRotateWithSourceContentWithoutChangingOriginal() = runTest {
        val original = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
        original.eraseColor(Color.WHITE)
        for (y in 14 until 46) {
            for (x in 24 until 56) original.setPixel(
                x,
                y,
                if ((x + y) % 2 == 0) Color.RED else Color.BLUE,
            )
        }
        val before = IntArray(160 * 120)
        original.getPixels(before, 0, 160, 0, 0, 160, 120)
        val source =
            object : TileSource {
                override val orientedWidth = 160
                override val orientedHeight = 120

                override fun region(l: Float, t: Float, r: Float, b: Float, density: Float) =
                    SourceRegion(original, Affine(), owned = false)

                override fun close() = Unit
            }
        try {
            for (style in listOf(RedactStyle.Pixelate, RedactStyle.Blur)) {
                val recipe =
                    EditRecipe(
                        geometry = Geometry(quarterTurns = 1),
                        markup = listOf(MarkupNode.Redact(style, 0.25f, 0.25f, 0.2f, 0.2f)),
                    )
                val rendered = ExportRenderer.render(source, recipe, IntSize2(120, 160), false) {}
                try {
                    // Clockwise quarter turn maps source (40, 30) into output (89, 40).
                    val redacted = rendered.bitmap.getPixel(89, 40)
                    assertEquals(255, Color.alpha(redacted))
                    assertEquals(0, Color.green(redacted))
                    assertTrue(
                        "$style must replace the checkerboard's fine detail",
                        Color.red(redacted) in 120..136 && Color.blue(redacted) in 120..136,
                    )
                    assertEquals(Color.WHITE, rendered.bitmap.getPixel(29, 120))
                } finally {
                    rendered.bitmap.recycle()
                }
            }
            assertFalse(original.isRecycled)
            val after = IntArray(before.size)
            original.getPixels(after, 0, 160, 0, 0, 160, 120)
            assertArrayEquals(before, after)
        } finally {
            original.recycle()
        }
    }

    @Test
    fun rotatedPixelRedactionOutsideSourceCornerDoesNotPreventExport() = runTest {
        val source = unavailableSource()
        // An 8px square centred at (-4, -4), rotated 45 degrees. Its bounding box reaches
        // (+1.66, +1.66), but its nearest edge is still entirely outside the source corner.
        for (style in listOf(RedactStyle.Pixelate, RedactStyle.Blur)) {
            val recipe =
                EditRecipe.Identity.copy(
                    markup = listOf(MarkupNode.Redact(style, -0.1f, -4f / 30f, 0.2f, 0.2f, 45f))
                )
            ExportRenderer.render(source, recipe, IntSize2(40, 30), false) {}.bitmap.recycle()
        }
    }

    @Test
    fun missingBlurRedactionSourceFailsInsteadOfExportingUnredactedPixels() {
        assertThrows(IOException::class.java) {
            runTest {
                val recipe =
                    EditRecipe.Identity.copy(
                        markup = listOf(MarkupNode.Redact(RedactStyle.Blur, 0.5f, 0.5f, 0.2f, 0.2f))
                    )
                ExportRenderer.render(unavailableSource(), recipe, IntSize2(40, 30), false) {}
                    .bitmap
                    .recycle()
            }
        }
    }

    @Test
    fun partiallyOffSourcePixelRedactionStillFailsWhenSamplingIsUnavailable() {
        for (style in listOf(RedactStyle.Pixelate, RedactStyle.Blur)) {
            assertThrows(IOException::class.java) {
                runTest {
                    val recipe =
                        EditRecipe.Identity.copy(
                            markup = listOf(MarkupNode.Redact(style, 0f, 0.5f, 0.2f, 0.2f))
                        )
                    ExportRenderer.render(unavailableSource(), recipe, IntSize2(40, 30), false) {}
                        .bitmap
                        .recycle()
                }
            }
        }
    }

    @Test
    @Config(shadows = [ExportBitmapTracker::class])
    fun laterPatchFailureReleasesEarlierPatchAndOutputBuffers() {
        verifyCleanup(IOException("Later redaction decode failed"))
    }

    @Test
    @Config(shadows = [ExportBitmapTracker::class])
    fun laterPatchCancellationReleasesEarlierPatchAndOutputBuffers() {
        verifyCleanup(CancellationException("Export cancelled"))
    }

    @Test
    @Config(shadows = [ExportBitmapTracker::class])
    fun missingLaterPatchReleasesEarlierPatchAndOutputBuffers() {
        verifyCleanup(null)
    }

    @Test
    @Config(shadows = [ExportBitmapTracker::class])
    fun cancellationDuringPatchBuildStopsBeforeNextPatchAndReleasesBitmaps() = runTest {
        ExportBitmapTracker.created.clear()
        var requests = 0
        val export = async {
            val exportJob = currentCoroutineContext().job
            val source =
                object : TileSource {
                    override val orientedWidth = 40
                    override val orientedHeight = 30

                    override fun region(
                        l: Float,
                        t: Float,
                        r: Float,
                        b: Float,
                        density: Float,
                    ): SourceRegion? = null

                    override fun regions() = RegionSampler { _, _, _, _, _ ->
                        requests++
                        PixelSampler { _, _ ->
                            exportJob.cancel()
                            Color.WHITE
                        }
                    }

                    override fun close() = Unit
                }
            ExportRenderer.render(source, twoRedactions(), IntSize2(40, 30), false) {}
                .bitmap
                .recycle()
        }
        assertTrue(runCatching { export.await() }.exceptionOrNull() is CancellationException)
        assertEquals("Cancellation must be checked between patches", 1, requests)
        assertEquals(3, ExportBitmapTracker.created.size)
        assertTrue(ExportBitmapTracker.created.all { it.isRecycled })
    }

    private fun twoRedactions() =
        EditRecipe.Identity.copy(
            markup =
                listOf(
                    MarkupNode.Redact(RedactStyle.Pixelate, 0.25f, 0.5f, 0.2f, 0.2f),
                    MarkupNode.Redact(RedactStyle.Blur, 0.75f, 0.5f, 0.2f, 0.2f),
                )
        )

    private fun verifyCleanup(failure: Exception?) {
        ExportBitmapTracker.created.clear()
        var requests = 0
        val source =
            object : TileSource {
                override val orientedWidth = 40
                override val orientedHeight = 30

                override fun region(
                    l: Float,
                    t: Float,
                    r: Float,
                    b: Float,
                    density: Float,
                ): SourceRegion? = null

                override fun regions() = RegionSampler { _, _, _, _, _ ->
                    if (++requests == 2) {
                        if (failure != null) throw failure
                        return@RegionSampler null
                    }
                    PixelSampler { _, _ -> Color.WHITE }
                }

                override fun close() = Unit
            }
        val thrown =
            assertThrows(Exception::class.java) {
                runTest {
                    ExportRenderer.render(source, twoRedactions(), IntSize2(40, 30), false) {}
                        .bitmap
                        .recycle()
                }
            }
        assertEquals(failure?.javaClass ?: IOException::class.java, thrown.javaClass)
        if (failure != null) assertEquals(failure.message, thrown.message)
        assertEquals(2, requests)
        assertEquals(
            "Output, strip and the completed first patch must be observed",
            3,
            ExportBitmapTracker.created.size,
        )
        assertTrue(
            "Every renderer-owned bitmap must be recycled after failure",
            ExportBitmapTracker.created.all { it.isRecycled },
        )
    }

    private fun unavailableSource(): TileSource =
        object : TileSource {
            override val orientedWidth = 40
            override val orientedHeight = 30

            override fun region(
                l: Float,
                t: Float,
                r: Float,
                b: Float,
                density: Float,
            ): SourceRegion? = null

            override fun regions() = RegionSampler { _, _, _, _, _ -> null }

            override fun close() = Unit
        }

    @Test
    fun solidRedactionStaysOnSourceContentAfterQuarterTurnWithoutChangingOriginal() = runTest {
        val original = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888)
        original.eraseColor(Color.WHITE)
        val source =
            object : TileSource {
                override val orientedWidth = 40
                override val orientedHeight = 30

                override fun region(l: Float, t: Float, r: Float, b: Float, density: Float) =
                    SourceRegion(original, Affine(), owned = false)

                override fun close() = Unit
            }
        try {
            val recipe =
                EditRecipe(
                    geometry = Geometry(quarterTurns = 1),
                    markup = listOf(MarkupNode.Redact(RedactStyle.Solid, 0.25f, 0.25f, 0.2f, 0.2f)),
                )
            val rendered = ExportRenderer.render(source, recipe, IntSize2(30, 40), false) {}
            try {
                assertEquals(Color.BLACK, rendered.bitmap.getPixel(22, 10))
                assertEquals(Color.WHITE, rendered.bitmap.getPixel(7, 30))
                assertEquals(Color.WHITE, original.getPixel(10, 7))
            } finally {
                rendered.bitmap.recycle()
            }
        } finally {
            original.recycle()
        }
    }

    @Test
    fun pixelRedactionWhollyOutsideSourceDoesNotPreventExport() = runTest {
        val source =
            object : TileSource {
                override val orientedWidth = 40
                override val orientedHeight = 30

                override fun region(
                    l: Float,
                    t: Float,
                    r: Float,
                    b: Float,
                    density: Float,
                ): SourceRegion? = null

                override fun regions() = RegionSampler { _, _, _, _, _ -> null }

                override fun close() = Unit
            }
        val recipe =
            EditRecipe.Identity.copy(
                markup = listOf(MarkupNode.Redact(RedactStyle.Pixelate, 2f, 2f, 0.2f, 0.2f))
            )
        val rendered = ExportRenderer.render(source, recipe, IntSize2(40, 30), false) {}
        rendered.bitmap.recycle()
    }

    @Test
    fun missingPixelRedactionSourceFailsInsteadOfExportingUnredactedPixels() {
        assertThrows(IOException::class.java) {
            runTest {
                val source =
                    object : TileSource {
                        override val orientedWidth = 40
                        override val orientedHeight = 30

                        override fun region(
                            l: Float,
                            t: Float,
                            r: Float,
                            b: Float,
                            density: Float,
                        ): SourceRegion? = null

                        override fun regions() = RegionSampler { _, _, _, _, _ -> null }

                        override fun close() = Unit
                    }
                val recipe =
                    EditRecipe.Identity.copy(
                        markup =
                            listOf(MarkupNode.Redact(RedactStyle.Pixelate, 0.5f, 0.5f, 0.2f, 0.2f))
                    )
                // Old behavior produces an export and silently omits the requested redaction.
                val rendered = ExportRenderer.render(source, recipe, IntSize2(40, 30), false) {}
                rendered.bitmap.recycle()
            }
        }
    }
}

/** Observe real native bitmaps without adding lifecycle hooks to the production renderer. */
@Implements(Bitmap::class, minSdk = 26, isInAndroidSdk = false, callNativeMethodsByDefault = true)
class ExportBitmapTracker : ShadowNativeBitmap() {
    companion object {
        val created = mutableListOf<Bitmap>()

        @JvmStatic
        @Implementation
        fun createBitmap(width: Int, height: Int, config: Bitmap.Config): Bitmap =
            Shadow.directlyOn<Bitmap, Bitmap>(
                    Bitmap::class.java,
                    "createBitmap",
                    from(Int::class.javaPrimitiveType, width),
                    from(Int::class.javaPrimitiveType, height),
                    from(Bitmap.Config::class.java, config),
                )
                .also { created.add(it) }

        @JvmStatic
        @Implementation
        fun createBitmap(colors: IntArray, width: Int, height: Int, config: Bitmap.Config): Bitmap =
            Shadow.directlyOn<Bitmap, Bitmap>(
                    Bitmap::class.java,
                    "createBitmap",
                    from(IntArray::class.java, colors),
                    from(Int::class.javaPrimitiveType, width),
                    from(Int::class.javaPrimitiveType, height),
                    from(Bitmap.Config::class.java, config),
                )
                .also { created.add(it) }
    }
}
