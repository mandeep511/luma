package app.luma.feature.all

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import app.luma.core.data.TimelineRepository
import app.luma.core.model.TimelineItem
import app.luma.core.model.TimelineLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A sliding window of loaded media over a [TimelineLayout]: the grid knows the full item count and
 * every header position from the layout, while rows exist only for the blocks near the viewport.
 *
 * - Blocks of [BLOCK] consecutive media ordinals, each its own snapshot state: when a block lands,
 *   only the cells that showed its placeholders recompose.
 * - Loads chain by keyset when the previous block is resident (pure index continuation), and seek
 *   by day otherwise (scrub far jumps).
 * - At most [MAX_RESIDENT] blocks stay resident (about 6k rows, well under 1 MB); the block
 *   farthest from the last access is evicted.
 * - [replace] swaps layout and pre-loaded blocks in one snapshot, so a relayout (new sort, new
 *   items, deletions) never shows a frame of placeholders at the anchor.
 *
 * Main-thread only (composition and the owning ViewModel's scope); rows load on Room's IO context.
 */
@Stable
class TimelineWindow(
    private val repository: TimelineRepository,
    private val scope: CoroutineScope,
) {
    private class Slot {
        var items: List<TimelineItem>? by mutableStateOf(null)
        var job: Job? = null
        var stamp = 0L
    }

    var layout: TimelineLayout by mutableStateOf(TimelineLayout.Empty)
        private set

    private var slots: Array<Slot?> = emptyArray()
    private var clock = 0L

    /** Set when a loaded block disagreed with the layout (catalog changed under the snapshot). */
    var stale: Boolean by mutableStateOf(false)
        private set

    /**
     * The item at media [ordinal], or null while its block loads (the request is made here).
     * Observes the block's state, so call it from the cell that displays the item.
     */
    fun item(ordinal: Int): TimelineItem? {
        val b = ordinal / BLOCK
        val slot = slotFor(b) ?: return null
        val items = slot.items
        if (items == null) {
            request(b, slot)
            return null
        }
        slot.stamp = ++clock
        return items.getOrNull(ordinal - b * BLOCK)
    }

    /** Like [item] but never observes state or triggers loads (gestures, keys, prefetch). */
    fun peek(ordinal: Int): TimelineItem? {
        val slot = slots.getOrNull(ordinal / BLOCK) ?: return null
        return Snapshot.withoutReadObservation { slot.items }?.getOrNull(ordinal % BLOCK)
    }

    /**
     * Starts loading the blocks covering ordinals `[from, to]` (prefetch ahead of the viewport).
     */
    fun ensureLoaded(from: Int, to: Int) {
        val last = (layout.mediaCount - 1).coerceAtLeast(-1)
        if (last < 0) return
        val a = from.coerceIn(0, last) / BLOCK
        val z = to.coerceIn(0, last) / BLOCK
        for (b in a..z) {
            val slot = slotFor(b) ?: continue
            if (Snapshot.withoutReadObservation { slot.items } == null) request(b, slot)
        }
    }

    /** Waits for speculative metadata only; visible cells and navigation never wait on this. */
    suspend fun awaitLoaded(from: Int, to: Int) {
        if (to < from || layout.mediaCount == 0) return
        ensureLoaded(from, to)
        val end = layout.mediaCount - 1
        val firstBlock = from.coerceIn(0, end) / BLOCK
        val lastBlock = to.coerceIn(0, end) / BLOCK
        for (block in firstBlock..lastBlock) slots.getOrNull(block)?.job?.join()
    }

    /**
     * Loads the blocks around [ordinal] of [next] and then publishes [next] together with them.
     * Suspends until the anchor's rows are resident.
     */
    suspend fun replace(
        next: TimelineLayout,
        ordinal: Int,
        canPublish: () -> Boolean = { true },
    ): Boolean {
        val fresh = arrayOfNulls<Slot>(blockCount(next))
        if (next.mediaCount > 0) {
            val center = ordinal.coerceIn(0, next.mediaCount - 1) / BLOCK
            var previous: TimelineItem? = null
            for (b in (center - 1).coerceAtLeast(0)..(center + 1).coerceAtMost(fresh.size - 1)) {
                val block = repository.block(next, b * BLOCK, BLOCK, previous)
                fresh[b] = Slot().also { it.items = block.items }
                previous = block.items.lastOrNull()
            }
        }
        // A new gesture may have begun while the block queries were suspended. Never swap
        // insert geometry under it, even if the caller was idle before the first read.
        if (!canPublish()) return false
        Snapshot.withMutableSnapshot {
            slots.forEach { it?.job?.cancel() }
            slots = fresh
            layout = next
            stale = false
        }
        return true
    }

    private fun slotFor(block: Int): Slot? {
        if (block < 0 || block >= slots.size) return null
        return slots[block] ?: Slot().also { slots[block] = it }
    }

    private fun request(block: Int, slot: Slot) {
        if (slot.job != null) return
        val current = layout
        val currentSlots = slots
        val previous =
            currentSlots
                .getOrNull(block - 1)
                ?.let { Snapshot.withoutReadObservation { it.items } }
                ?.lastOrNull()
        slot.stamp = ++clock
        slot.job = scope.launch {
            val loaded = repository.block(current, block * BLOCK, BLOCK, previous)
            if (currentSlots !== slots) return@launch // superseded by a relayout
            slot.items = loaded.items
            slot.job = null
            if (!loaded.consistent) stale = true
            evictIfNeeded(block)
        }
    }

    private fun evictIfNeeded(keep: Int) {
        var resident = 0
        for (s in slots) if (s != null && Snapshot.withoutReadObservation { s.items } != null)
            resident++
        while (resident > MAX_RESIDENT) {
            var victim = -1
            var oldest = Long.MAX_VALUE
            for (i in slots.indices) {
                val s = slots[i] ?: continue
                if (i == keep || Snapshot.withoutReadObservation { s.items } == null) continue
                if (s.stamp < oldest) {
                    oldest = s.stamp
                    victim = i
                }
            }
            if (victim < 0) return
            slots[victim] = null
            resident--
        }
    }

    private fun blockCount(layout: TimelineLayout) = (layout.mediaCount + BLOCK - 1) / BLOCK

    companion object {
        const val BLOCK = 256
        const val MAX_RESIDENT = 24
    }
}
