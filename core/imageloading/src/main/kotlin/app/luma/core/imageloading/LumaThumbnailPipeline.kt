package app.luma.core.imageloading

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import app.luma.core.common.traceSection
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The thumbnail pipeline: memory LRU -> disk cache -> provider decode, behind [LaneScheduler].
 *
 * Why not Coil (already in the catalog) as the backend: the grid needs strict lane admission with
 * reserved visible capacity, LIFO within a lane, waiter-counted coalescing and an allocation-free
 * synchronous [peek] keyed by our own [ThumbnailKey]. Coil's dispatch is a shared FIFO-ish
 * coroutine dispatcher without priorities, its memory-cache keys are strings plus an extras map
 * (allocated per lookup) and its request/target model adds per-cell objects on the hot path. The
 * work Coil would do here is only "call loadThumbnail, crop, cache", which this class does in a few
 * hundred lines with every cost visible. Coil remains a candidate for the viewer's full-size,
 * animated and region decodes, behind the same interface.
 */
class LumaThumbnailPipeline(
    private val decoder: ThumbnailDecoder,
    private val disk: ThumbnailDiskCache?,
    budgets: CacheBudgets,
    private val scope: CoroutineScope,
    /** Single-threaded writer for disk-cache entries (write-behind, off the decode slots). */
    private val writer: CoroutineDispatcher,
) : ThumbnailPipeline {
    private val memory =
        ByteLruCache<ThumbnailKey, Bitmap>(budgets.memoryCacheBytes) {
            it.allocationByteCount.toLong()
        }

    private data class Work(val key: ThumbnailKey, val sizePx: Int)

    private val scheduler =
        LaneScheduler<Work, String, ThumbnailResult>(
            scope,
            budgets.maxConcurrentThumbnailDecodes,
        ) { work, uri ->
            produce(work, uri)
        }

    private val pendingWrites = AtomicInteger()

    init {
        // Index the disk cache off every hot path; lookups don't wait for it.
        if (disk != null) scope.launch(writer) { disk.warmUp() }
    }

    /** Memory-cache occupancy, for diagnostics. */
    val memoryBytes: Long
        get() = memory.sizeBytes

    override fun peek(key: ThumbnailKey, widthPx: Int, heightPx: Int): Bitmap? {
        val cached = memory[key] ?: return null
        val wanted = ThumbnailSizes.bucketFor(maxOf(widthPx, heightPx))
        // Anything at least half the wanted size beats a placeholder (density changes, viewer
        // return); the caller upgrades with load() when it is not sharp enough. The short side is
        // the meaningful measure: the grid crops a square out of the frame.
        return if (ThumbnailSizes.shortSide(cached) * 2 >= wanted) cached else null
    }

    override suspend fun load(request: ThumbnailRequest): ThumbnailResult {
        val px = maxOf(request.widthPx, request.heightPx)
        memory[request.key]?.let {
            if (ThumbnailSizes.isSharpEnough(it, px)) return ThumbnailResult.Ready(it, true)
        }
        val work = Work(request.key, ThumbnailSizes.bucketFor(px))
        return try {
            scheduler.submit(work, request.uri, request.priority)
        } catch (_: WorkDroppedException) {
            // Dropped while queued at a low priority; whoever still waits needs it now.
            scheduler.submit(work, request.uri, LoadPriority.Visible)
        }
    }

    override fun prefetch(requests: List<ThumbnailRequest>): PrefetchHandle {
        if (requests.isEmpty()) return PrefetchHandle {}
        val jobs = requests.map { r ->
            scope.launch {
                val px = maxOf(r.widthPx, r.heightPx)
                val cached = memory[r.key]
                if (cached != null && ThumbnailSizes.isSharpEnough(cached, px)) return@launch
                try {
                    scheduler.submit(Work(r.key, ThumbnailSizes.bucketFor(px)), r.uri, r.priority)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Dropped or failed warmups are irrelevant; a visible load retries.
                }
            }
        }
        return PrefetchHandle { jobs.forEach { it.cancel() } }
    }

    override fun reprioritize(
        key: ThumbnailKey,
        widthPx: Int,
        heightPx: Int,
        priority: LoadPriority,
    ) {
        scheduler.reprioritize(
            Work(key, ThumbnailSizes.bucketFor(maxOf(widthPx, heightPx))),
            priority,
        )
    }

    override fun setInteracting(active: Boolean) {
        scheduler.bulkPaused = active
    }

    override fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
                scheduler.dropQueued(LoadPriority.Prefetch)
                memory.clear()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                scheduler.dropQueued(LoadPriority.Prefetch)
                memory.trimToFraction(0.5f)
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                scheduler.dropQueued(LoadPriority.Prefetch)
                memory.trimToFraction(0.75f)
            }
            else -> scheduler.dropQueued(LoadPriority.Bulk)
        }
    }

    private suspend fun produce(work: Work, uri: String): ThumbnailResult {
        // Another request may have produced a sharp enough copy while this one queued.
        memory[work.key]?.let {
            if (ThumbnailSizes.shortSide(it) >= work.sizePx) return ThumbnailResult.Ready(it, true)
        }
        val name = ThumbnailDiskCache.nameFor(work.key, work.sizePx)
        disk?.lookup(name)?.let { file ->
            val hit = decoder.decodeFile(file, work.sizePx)
            if (hit != null) {
                hit.scratch?.let(decoder::release)
                remember(work.key, hit.display)
                return ThumbnailResult.Ready(hit.display, false)
            }
            disk.invalidate(name)
        }
        val decoded =
            try {
                decoder.decode(uri, work.sizePx)
            } catch (e: ThumbnailDecodeException) {
                return ThumbnailResult.Failed(e.reason)
            }
        remember(work.key, decoded.display)
        val scratch = decoded.scratch
        if (scratch != null) {
            // Write-behind, bounded: during a long fling pending writes would each pin a scratch
            // bitmap, so beyond a few in flight the entry is simply not persisted this time.
            if (disk != null && pendingWrites.incrementAndGet() <= MAX_PENDING_WRITES) {
                scope.launch(writer) {
                    try {
                        disk.write(name) { out -> decoder.encode(scratch, out) }
                    } finally {
                        pendingWrites.decrementAndGet()
                        decoder.release(scratch)
                    }
                }
            } else {
                if (disk != null) pendingWrites.decrementAndGet()
                decoder.release(scratch)
            }
        }
        return ThumbnailResult.Ready(decoded.display, false)
    }

    /** Keeps the larger of the cached and the new bitmap for [key]. */
    private fun remember(key: ThumbnailKey, bitmap: Bitmap) =
        traceSection("Thumb.cachePut") {
            val existing = memory[key]
            if (
                existing == null ||
                    ThumbnailSizes.shortSide(existing) <= ThumbnailSizes.shortSide(bitmap)
            )
                memory.put(key, bitmap)
        }

    private companion object {
        const val MAX_PENDING_WRITES = 6
    }
}
