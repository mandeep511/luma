package app.luma.core.imageloading

import android.graphics.Bitmap
import app.luma.core.model.MediaId
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class ByteLruCacheTest {
    @Test
    fun evictsLeastRecentlyUsedBeyondTheByteBudget() {
        val cache = ByteLruCache<String, ByteArray>(100) { it.size.toLong() }
        cache.put("a", ByteArray(40))
        cache.put("b", ByteArray(40))
        cache["a"] // a is now most recent
        cache.put("c", ByteArray(40))
        assertNotNull(cache["a"])
        assertNull(cache["b"])
        assertNotNull(cache["c"])
        assertEquals(80, cache.sizeBytes)
    }

    @Test
    fun replacingAKeyAccountsForTheOldValue() {
        val cache = ByteLruCache<String, ByteArray>(100) { it.size.toLong() }
        cache.put("a", ByteArray(60))
        cache.put("a", ByteArray(10))
        assertEquals(10, cache.sizeBytes)
    }

    @Test
    fun trimToFractionShrinksUnderPressure() {
        val cache = ByteLruCache<Int, ByteArray>(100) { it.size.toLong() }
        repeat(10) { cache.put(it, ByteArray(10)) }
        cache.trimToFraction(0.5f)
        assertEquals(50, cache.sizeBytes)
        assertNull(cache[0])
        assertNotNull(cache[9])
    }

    @Test
    fun oversizedValuesAreNotCached() {
        val cache = ByteLruCache<String, ByteArray>(10) { it.size.toLong() }
        cache.put("big", ByteArray(11))
        assertEquals(0, cache.count)
    }

    @Test
    fun concurrentPutsAndGetsLeaveOneConsistentIndex() {
        val cache = ByteLruCache<Int, ByteArray>(10_000) { it.size.toLong() }
        val writer =
            Thread {
                repeat(2_000) { cache.put(it % 40, ByteArray(256)) }
            }
        writer.start()
        repeat(2_000) {
            // A contended read must never block forever or return a wrong-sized value.
            cache[it % 40]?.let { value -> assertEquals(256, value.size) }
        }
        writer.join(5_000)
        assertFalse("the writer must finish", writer.isAlive)
        // The order map and the lock-free index agree once the writer is done.
        assertEquals(cache.count, (0 until 40).count { cache[it] != null })
    }

    @Test
    fun sizeBucketsAreQuantizedAndCapped() {
        assertEquals(352, ThumbnailSizes.bucketFor(339)) // 3 columns on a 1080px phone
        assertEquals(224, ThumbnailSizes.bucketFor(197)) // 5 columns
        assertEquals(32, ThumbnailSizes.bucketFor(1))
        assertEquals(512, ThumbnailSizes.bucketFor(2000))
    }
}

/** Pipeline tiers and contracts with a fake decoder (Robolectric supplies Bitmap). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThumbnailPipelineTest {
    @get:Rule val folder = TemporaryFolder()

    private class FakeDecoder : ThumbnailDecoder {
        val decodes = AtomicInteger()
        val fileDecodes = AtomicInteger()
        val started = java.util.Collections.synchronizedList(mutableListOf<String>())
        var gate: CompletableDeferred<Unit>? = null
        var failWith: ThumbnailResult.Failed.Reason? = null

        override suspend fun decode(uri: String, sizePx: Int): DecodedThumbnail {
            decodes.incrementAndGet()
            started += uri
            gate?.await()
            failWith?.let { throw ThumbnailDecodeException(it) }
            val b = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            return DecodedThumbnail(b, b.copy(Bitmap.Config.ARGB_8888, true))
        }

        override fun decodeFile(file: File, sizePx: Int): DecodedThumbnail? {
            fileDecodes.incrementAndGet()
            return DecodedThumbnail(
                Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888),
                null,
            )
        }

        override fun encode(bitmap: Bitmap, out: java.io.OutputStream) = out.write(ByteArray(64))

        override fun release(scratch: Bitmap) = Unit
    }

    private val budgets =
        CacheBudgets(
            memoryCacheBytes = 8L * 1024 * 1024,
            diskCacheBytes = 1L shl 20,
            maxConcurrentThumbnailDecodes = 3,
        )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun request(id: Long, px: Int = 340, priority: LoadPriority = LoadPriority.Visible) =
        ThumbnailRequest(ThumbnailKey(MediaId(id), 1, 0), "content://media/$id", px, px, priority)

    private fun pipeline(decoder: FakeDecoder, disk: ThumbnailDiskCache? = null) =
        LumaThumbnailPipeline(decoder, disk, budgets, scope, Dispatchers.IO.limitedParallelism(1))

    @Test
    fun speculativeBatchesCannotCreateUnboundedDecodeJobsOrExceedThePixelBudget() = runBlocking {
        val decoder = FakeDecoder()
        val decodeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val p = LumaThumbnailPipeline(decoder, null, budgets, decodeScope, Dispatchers.IO)
            p.prefetch(List(128) { i -> request(i + 1L, px = 128, priority = LoadPriority.Prefetch) })
            withTimeout(5_000) { decodeScope.coroutineContext.job.children.toList().joinAll() }
            assertEquals(32, decoder.decodes.get())
            assertTrue(p.memoryBytes <= budgets.memoryCacheBytes)
            assertNull(p.peek(request(33, px = 128).key, 128, 128))
        } finally {
            decodeScope.cancel()
        }
    }

    @Test
    fun aNativeDecodeThatFinishesAfterCancellationDoesNotWarmAnObsoleteViewport() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val released = AtomicInteger()
        val delegate = FakeDecoder()
        val decoder = object : ThumbnailDecoder by delegate {
            override suspend fun decode(uri: String, sizePx: Int): DecodedThumbnail =
                withContext(NonCancellable) {
                    entered.complete(Unit)
                    finish.await()
                    delegate.decode(uri, sizePx)
                }
            override fun release(scratch: Bitmap) { released.incrementAndGet() }
        }
        val decodeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val p = LumaThumbnailPipeline(decoder, null, budgets, decodeScope, Dispatchers.IO)
            val waiter = async { p.load(request(44)) }
            entered.await()
            waiter.cancelAndJoin()
            finish.complete(Unit)
            withTimeout(5_000) { decodeScope.coroutineContext.job.children.toList().joinAll() }
            assertNull(p.peek(request(44).key, 340, 340))
            assertEquals(0L, p.memoryBytes)
            assertEquals(1, released.get())
        } finally {
            finish.complete(Unit)
            decodeScope.cancel()
        }
    }

    @Test
    fun aDecodedThumbnailIsServedFromMemoryAndPeekable() = runBlocking {
        val decoder = FakeDecoder()
        val p = pipeline(decoder)
        val first = p.load(request(1)) as ThumbnailResult.Ready
        assertEquals(352, first.bitmap.width)
        val second = p.load(request(1)) as ThumbnailResult.Ready
        assertTrue(second.fromMemory)
        assertSame(first.bitmap, p.peek(request(1).key, 340, 340))
        assertEquals(1, decoder.decodes.get())
    }

    @Test
    fun peekOffersASmallerCachedSizeDuringDensityChanges() = runBlocking {
        val decoder = FakeDecoder()
        val p = pipeline(decoder)
        p.load(request(1, px = 200)) // 5-column cell
        val small = p.peek(request(1).key, 340, 340)
        assertNotNull(small) // shown at once when pinching back to 3 columns...
        assertTrue(!ThumbnailSizes.isSharpEnough(small!!, 340)) // ...and upgraded by a load
        val upgraded = p.load(request(1, px = 340)) as ThumbnailResult.Ready
        assertEquals(352, upgraded.bitmap.width)
        assertEquals(2, decoder.decodes.get())
    }

    @Test
    fun concurrentRequestsForOneCellDecodeOnce() = runBlocking {
        val decoder = FakeDecoder().apply { gate = CompletableDeferred() }
        val p = pipeline(decoder)
        val loads = List(5) { async { p.load(request(7)) } }
        kotlinx.coroutines.delay(50)
        decoder.gate!!.complete(Unit)
        loads.awaitAll()
        assertEquals(1, decoder.decodes.get())
    }

    @Test
    fun secureKeysUseMemoryOnlyAndPurgeCompletely() = runBlocking {
        val decoder = FakeDecoder()
        val disk = ThumbnailDiskCache(folder.newFolder("secure"), 1L shl 20)
        val p = pipeline(decoder, disk)
        val req = request(9).let { it.copy(key = it.key.copy(secure = true)) }
        p.load(req)
        // The disk writer is asynchronous; give it a chance to (wrongly) write.
        kotlinx.coroutines.delay(100)
        assertEquals(0L, disk.sizeBytes)
        assertNotNull(p.peek(req.key, 340, 340))
        p.purgeSecure()
        assertNull(p.peek(req.key, 340, 340))
        // A secure key with the same id still cannot read a normal entry.
        val normal = request(9)
        p.load(normal)
        kotlinx.coroutines.delay(100)
        assertTrue(disk.sizeBytes > 0L)
        assertNull(p.peek(req.key, 340, 340))
    }

    @Test
    fun typedFailuresReachTheCell() = runBlocking {
        val decoder = FakeDecoder().apply { failWith = ThumbnailResult.Failed.Reason.AccessRevoked }
        val r = pipeline(decoder).load(request(3))
        assertEquals(ThumbnailResult.Failed(ThumbnailResult.Failed.Reason.AccessRevoked), r)
    }

    @Test
    fun theDiskCacheServesAfterTheMemoryCacheIsCleared() = runBlocking {
        val decoder = FakeDecoder()
        val disk = ThumbnailDiskCache(folder.newFolder("thumbs"), 1L shl 20)
        val p = pipeline(decoder, disk)
        p.load(request(5))
        // Write-behind: wait for the entry to land.
        repeat(100) { if (disk.sizeBytes == 0L) kotlinx.coroutines.delay(10) }
        p.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertNull(p.peek(request(5).key, 340, 340))
        p.load(request(5))
        assertEquals(1, decoder.decodes.get())
        assertEquals(1, decoder.fileDecodes.get())
    }

    @Test
    fun diskCacheStaysWithinItsBudget() {
        val dir = folder.newFolder("budget")
        val disk = ThumbnailDiskCache(dir, maxBytes = 1_000)
        repeat(30) { disk.write("e$it", ByteArray(100)) }
        assertTrue(disk.sizeBytes <= 1_000)
        assertNull(disk.lookup("e0"))
        assertNotNull(disk.lookup("e29"))
        // A fresh instance rebuilds its index from the directory.
        assertTrue(ThumbnailDiskCache(dir, 1_000).sizeBytes in 1..1_000)
    }

    @Test
    fun visibleLoadsStartWhileBulkIsPaused() = runBlocking {
        val decoder = FakeDecoder().apply { gate = CompletableDeferred() }
        val p = pipeline(decoder)
        p.setInteracting(true)
        val bulk = async { p.load(request(1, priority = LoadPriority.Bulk)) }
        kotlinx.coroutines.delay(80)
        assertTrue(
            "bulk must wait while the user interacts: ${decoder.started}",
            decoder.started.isEmpty(),
        )

        val visible = async { p.load(request(2, priority = LoadPriority.Visible)) }
        kotlinx.coroutines.delay(80)
        assertEquals(listOf("content://media/2"), decoder.started)

        decoder.gate!!.complete(Unit)
        assertTrue(visible.await() is ThumbnailResult.Ready)
        assertTrue("the paused bulk lane must not resume on its own", bulk.isActive)
        p.setInteracting(false)
        assertTrue(bulk.await() is ThumbnailResult.Ready)
        assertEquals(2, decoder.decodes.get())
    }

    @Test
    fun cancellingAPrefetchHandleDoesNotCancelAVisibleWaiter() = runBlocking {
        val decoder = FakeDecoder().apply { gate = CompletableDeferred() }
        val p = pipeline(decoder)
        val handle = p.prefetch(listOf(request(4, priority = LoadPriority.Prefetch)))
        kotlinx.coroutines.delay(80)
        val visible = async { p.load(request(4, priority = LoadPriority.Visible)) }
        kotlinx.coroutines.delay(80)

        handle.cancel()
        decoder.gate!!.complete(Unit)
        assertTrue(visible.await() is ThumbnailResult.Ready)
        assertEquals(
            "the visible waiter must keep the shared decode alive",
            1,
            decoder.decodes.get(),
        )
    }
}
