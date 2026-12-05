package app.luma.core.imageloading

import android.graphics.Bitmap
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.luma.core.imageloading.compose.ThumbnailBinding
import app.luma.core.imageloading.compose.THUMBNAIL_INITIAL_ALPHA
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.model.MediaId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ThumbnailDevelopTest {
    private val key = ThumbnailKey(MediaId(1), 1, 0)
    private fun bitmap(color: Int = android.graphics.Color.RED, size: Int = 64): Bitmap =
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }

    private class Pipeline(
        var cached: Bitmap? = null,
        val result: suspend (ThumbnailRequest) -> ThumbnailResult,
    ) : ThumbnailPipeline {
        var loads = 0
        override fun peek(key: ThumbnailKey, widthPx: Int, heightPx: Int) = cached
        override suspend fun load(request: ThumbnailRequest): ThumbnailResult {
            loads++
            return result(request)
        }
        override fun prefetch(requests: List<ThumbnailRequest>) = PrefetchHandle {}
        override fun reprioritize(key: ThumbnailKey, widthPx: Int, heightPx: Int, priority: LoadPriority) = Unit
        override fun setInteracting(active: Boolean) = Unit
        override fun onTrimMemory(level: Int) = Unit
        override fun purgeSecure() = Unit
    }

    private fun drawnAlpha(painter: ThumbnailPainter): Float {
        val target = ImageBitmap(8, 8)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(target), Size(8f, 8f)) {
            with(painter) { draw(Size(8f, 8f)) }
        }
        return target.toPixelMap()[4, 4].alpha
    }

    @Test
    fun memoryHitPaintsFullyBeforeAnyCoroutineOrFrame() = runTest {
        val pipeline = Pipeline(cached = bitmap()) { error("a sharp memory hit must not load") }
        val painter = ThumbnailPainter()
        ThumbnailBinding(backgroundScope, reducedMotion = { false }).bind(pipeline, painter, key, "photo", 64)
        assertTrue(painter.hasImage)
        assertEquals(1f, drawnAlpha(painter), 0.01f)
        assertEquals(0, pipeline.loads)
    }

    @Test
    fun freshPixelsDevelopOnlyTheirDrawAndFinishWithin120ms() = runTest {
        val frames = Channel<Long>(Channel.UNLIMITED)
        val painter = ThumbnailPainter()
        val pipeline = Pipeline { ThumbnailResult.Ready(bitmap(), fromMemory = false) }
        val binding = ThumbnailBinding(backgroundScope, { frames.receive() }, { false })
        binding.bind(pipeline, painter, key, "photo", 64)
        runCurrent()
        assertTrue(painter.hasImage)
        assertEquals("decoded pixels must be visible before any frame wait", THUMBNAIL_INITIAL_ALPHA, drawnAlpha(painter), 0.01f)
        Snapshot.sendApplyNotifications()
        var parentInvalidations = 0
        val observer = SnapshotStateObserver { it() }
        observer.start()
        observer.observeReads(Unit, { parentInvalidations++ }) { painter.hasImage }
        Snapshot.sendApplyNotifications()
        frames.send(0L)
        frames.send(30_000_000L)
        runCurrent()
        Snapshot.sendApplyNotifications()
        val partial = drawnAlpha(painter)
        assertTrue("fresh pixels should develop rather than pop", partial > 0f && partial < 1f)
        frames.send(120_000_000L)
        runCurrent()
        Snapshot.sendApplyNotifications()
        assertEquals(1f, drawnAlpha(painter), 0.01f)
        assertEquals("develop must not invalidate a hasImage-reading parent", 0, parentInvalidations)
        observer.stop()
    }

    @Test
    fun upgradingASoftCachedImageNeverFadesItOut() = runTest {
        val ready = CompletableDeferred<ThumbnailResult>()
        val painter = ThumbnailPainter()
        val pipeline = Pipeline(cached = bitmap(size = 32)) { ready.await() }
        val binding = ThumbnailBinding(backgroundScope, reducedMotion = { false })
        binding.bind(pipeline, painter, key, "photo", 64)
        assertEquals(1f, drawnAlpha(painter), 0.01f)
        runCurrent()
        ready.complete(ThumbnailResult.Ready(bitmap(), fromMemory = false))
        runCurrent()
        assertEquals(1f, drawnAlpha(painter), 0.01f)
    }

    @Test
    fun reducedMotionCutsFreshPixelsWithoutRequestingAFrame() = runTest {
        val painter = ThumbnailPainter()
        val pipeline = Pipeline { ThumbnailResult.Ready(bitmap(), fromMemory = false) }
        val binding = ThumbnailBinding(backgroundScope, { error("reduced motion must not animate") }, { true })
        binding.bind(pipeline, painter, key, "photo", 64)
        runCurrent()
        assertEquals(1f, drawnAlpha(painter), 0.01f)
    }

    @Test
    fun anObsoleteDecodeCannotPublishIntoAReusedCell() = runTest {
        val old = CompletableDeferred<ThumbnailResult>()
        val painter = ThumbnailPainter()
        val pipeline = Pipeline { request ->
            if (request.key.mediaId.value == 1L) withContext(NonCancellable) { old.await() }
            else ThumbnailResult.Ready(bitmap(), fromMemory = true)
        }
        val binding = ThumbnailBinding(backgroundScope, reducedMotion = { false })
        binding.bind(pipeline, painter, key, "old", 64)
        runCurrent()
        binding.bind(pipeline, painter, key.copy(mediaId = MediaId(2)), "current", 64)
        runCurrent()
        assertTrue(painter.hasImage)
        assertEquals(Size(64f, 64f), painter.intrinsicSize)
        old.complete(ThumbnailResult.Ready(bitmap(size = 32), fromMemory = false))
        runCurrent()
        assertEquals("the old decode must not replace the current photo", Size(64f, 64f), painter.intrinsicSize)
        binding.cancel()
    }

    @Test
    fun rebindAndDetachClearThePendingDevelopOwner() = runTest {
        val frames = Channel<Long>(Channel.UNLIMITED)
        val painter = ThumbnailPainter()
        val pipeline = Pipeline { ThumbnailResult.Ready(bitmap(), fromMemory = false) }
        val binding = ThumbnailBinding(backgroundScope, { frames.receive() }, { false })
        binding.bind(pipeline, painter, key, "photo", 64)
        runCurrent()
        assertEquals(THUMBNAIL_INITIAL_ALPHA, painter.developAlpha, 0f)
        binding.cancel()
        frames.send(0L)
        frames.send(120_000_000L)
        runCurrent()
        assertEquals("detached work must not publish another draw", THUMBNAIL_INITIAL_ALPHA, painter.developAlpha, 0f)
        pipeline.cached = bitmap()
        binding.bind(pipeline, painter, key.copy(mediaId = MediaId(2)), "next", 64)
        assertEquals(1f, drawnAlpha(painter), 0.01f)
    }
}
