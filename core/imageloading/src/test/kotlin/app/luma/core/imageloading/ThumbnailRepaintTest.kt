package app.luma.core.imageloading

import android.graphics.Bitmap
import app.luma.core.imageloading.compose.ThumbnailBinding
import app.luma.core.imageloading.compose.ThumbnailPainter
import androidx.compose.ui.geometry.Size
import app.luma.core.model.MediaId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A returning page re-binds its cells, and the memory cache may no longer hold the exact size bucket
 * it asks for. The pixels the painter already has must survive that miss: the observed defect was
 * covers painting blank for a few frames on every return to Folders even though the card and its
 * pixels had been on screen a moment earlier.
 *
 * The other half of the contract is reuse: a grid cell re-bound to a different photo must never show
 * the previous item's pixels while the new decode runs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ThumbnailRepaintTest {
    private val photo = ThumbnailKey(MediaId(7), revision = 11, rotationDegrees = 0)
    private val otherPhoto = ThumbnailKey(MediaId(8), revision = 12, rotationDegrees = 0)

    private fun bitmap(size: Int = 64): Bitmap =
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
            it.eraseColor(android.graphics.Color.RED)
        }

    private class Pipeline(
        var cached: Bitmap? = null,
        val result: suspend (ThumbnailRequest) -> ThumbnailResult = { CompletableDeferred<ThumbnailResult>().await() },
    ) : ThumbnailPipeline {
        override fun peek(key: ThumbnailKey, widthPx: Int, heightPx: Int) = cached
        override suspend fun load(request: ThumbnailRequest) = result(request)
        override fun prefetch(requests: List<ThumbnailRequest>) = PrefetchHandle {}
        override fun reprioritize(
            key: ThumbnailKey,
            widthPx: Int,
            heightPx: Int,
            priority: LoadPriority,
        ) = Unit
        override fun setInteracting(active: Boolean) = Unit
        override fun onTrimMemory(level: Int) = Unit
        override fun purgeSecure() = Unit
    }

    @Test
    fun aRebindThatMissesTheCacheKeepsThePixelsAlreadyOnScreen() = runTest {
        val painter = ThumbnailPainter()
        val binding = ThumbnailBinding(backgroundScope, reducedMotion = { false })
        binding.bind(Pipeline(cached = bitmap()), painter, photo, "photo", 64)
        assertTrue(painter.hasImage)

        // The page was covered and came back; this size bucket is gone, the decode is still running.
        binding.bind(Pipeline(cached = null), painter, photo, "photo", 96)
        runCurrent()

        assertTrue("a cache miss on the same photo must not blank the cell", painter.hasImage)
        assertEquals(Size(64f, 64f), painter.intrinsicSize)
    }

    @Test
    fun aCellReusedForAnotherPhotoNeverShowsThePreviousPixels() = runTest {
        val painter = ThumbnailPainter()
        val binding = ThumbnailBinding(backgroundScope, reducedMotion = { false })
        binding.bind(Pipeline(cached = bitmap()), painter, photo, "photo", 64)
        assertTrue(painter.hasImage)

        binding.bind(Pipeline(cached = null), painter, otherPhoto, "other", 64)
        runCurrent()

        assertFalse("a reused cell must never flash the previous item", painter.hasImage)
    }

    @Test
    fun anEmptySlotClearsThePixels() = runTest {
        val painter = ThumbnailPainter()
        val binding = ThumbnailBinding(backgroundScope, reducedMotion = { false })
        binding.bind(Pipeline(cached = bitmap()), painter, photo, "photo", 64)
        assertTrue(painter.hasImage)

        // mediaId 0 = the placeholder slot after the item left the layout.
        painter.show(null)

        assertFalse(painter.hasImage)
    }

    @Test
    fun aSharpBucketReplacesTheKeptPixels() = runTest {
        val painter = ThumbnailPainter()
        val binding = ThumbnailBinding(backgroundScope, reducedMotion = { false })
        binding.bind(Pipeline(cached = bitmap(size = 32)), painter, photo, "photo", 64)
        assertEquals("the soft bucket paints immediately", Size(32f, 32f), painter.intrinsicSize)

        val ready = CompletableDeferred<ThumbnailResult>()
        binding.bind(Pipeline(cached = null) { ready.await() }, painter, photo, "photo", 64)
        assertEquals("the soft pixels survive while the sharp bucket decodes", Size(32f, 32f), painter.intrinsicSize)

        ready.complete(ThumbnailResult.Ready(bitmap(size = 64), fromMemory = true))
        runCurrent()

        assertEquals("the sharp bucket replaces them in place", Size(64f, 64f), painter.intrinsicSize)
    }

}
