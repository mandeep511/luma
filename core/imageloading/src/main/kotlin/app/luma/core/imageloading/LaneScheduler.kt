package app.luma.core.imageloading

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Thrown to waiters of queued work that was dropped under pressure (not a cancellation). */
class WorkDroppedException : IllegalStateException("Queued work dropped")

/**
 * Admission control for decode work: three priority lanes, request coalescing and waiter-counted
 * cancellation. Pure Kotlin (no Android), so its contract is unit-tested directly.
 *
 * Rules:
 * - **Lanes.** A [LoadPriority.Visible] task always starts before any queued
 *   [LoadPriority.Prefetch] task, which always starts before [LoadPriority.Bulk].
 * - **Reserved capacity.** Prefetch and bulk together may occupy at most `maxConcurrent - 1` slots
 *   (bulk at most half), so a visible cell never waits for a speculative decode to finish.
 * - **Visible order.** Current cells start in admission order (FIFO), so a cold viewport fills
 *   from its first bound cells instead of working backward. Detaching/reusing a cell cancels its
 *   obsolete request. Speculative lanes remain newest first so changed scroll demand wins.
 * - **Coalescing.** Concurrent requests for the same key share one execution. Its priority is the
 *   highest any waiter asked for (a queued prefetch is promoted when a cell becomes visible).
 * - **Cancellation.** Work is cancelled as soon as its last waiter goes away: removed from the
 *   queue if not started, or its coroutine cancelled (which cancels the platform decode) if
 *   running. Other waiters are never affected.
 * - **Bulk pause.** [bulkPaused] holds bulk work while the user interacts; nothing is lost.
 */
class LaneScheduler<K : Any, P, V>(
    private val scope: CoroutineScope,
    private val maxConcurrent: Int,
    private val work: suspend (key: K, payload: P) -> V,
) {
    init {
        require(maxConcurrent >= 1)
    }

    private inner class Task(
        val key: K,
        val payload: P,
        var priority: LoadPriority,
        var queueOrder: Int,
    ) {
        var waiters = 0
        var job: Job? = null
        var lowLane = false
        var bulkLane = false
        val result = CompletableDeferred<V>()
    }

    private val lock = Any()
    private val tasks = HashMap<K, Task>()
    private val queues = Array(LoadPriority.entries.size) { ArrayDeque<Task>() }
    private var running = 0
    private var runningLow = 0
    private var runningBulk = 0
    private val lowCap = (maxConcurrent - 1).coerceAtLeast(1)
    private val bulkCap = (maxConcurrent / 2).coerceAtLeast(1)

    @Volatile private var paused = false

    var bulkPaused: Boolean
        get() = paused
        set(value) {
            paused = value
            if (!value) dispatch()
        }

    /** Queued (not started) task count per lane, for diagnostics and tests. */
    fun queuedCount(priority: LoadPriority): Int =
        synchronized(lock) { queues[priority.ordinal].size }

    fun runningCount(): Int = synchronized(lock) { running }

    /**
     * Runs (or joins) the work for [key] and returns its result. Cancelling the caller withdraws
     * this waiter only.
     */
    suspend fun submit(
        key: K,
        payload: P,
        priority: LoadPriority,
        queueOrder: Int = Int.MAX_VALUE,
    ): V {
        val task =
            synchronized(lock) {
                val existing = tasks[key]
                val t =
                    if (existing != null) {
                        if (existing.job == null) existing.queueOrder = minOf(existing.queueOrder, queueOrder)
                        if (existing.job == null && priority < existing.priority) {
                            queues[existing.priority.ordinal].remove(existing)
                            existing.priority = priority
                            queues[priority.ordinal].addLast(existing)
                        }
                        existing
                    } else {
                        Task(key, payload, priority, queueOrder).also {
                            tasks[key] = it
                            queues[priority.ordinal].addLast(it)
                        }
                    }
                t.waiters++
                t
            }
        dispatch()
        try {
            return task.result.await()
        } catch (e: CancellationException) {
            release(task)
            throw e
        }
    }

    /** Moves queued work for [key] to another lane. No-op once started or finished. */
    fun reprioritize(key: K, priority: LoadPriority) {
        synchronized(lock) {
            val t = tasks[key] ?: return
            if (t.job != null || t.priority == priority) return
            queues[t.priority.ordinal].remove(t)
            t.priority = priority
            queues[priority.ordinal].addLast(t)
        }
        dispatch()
    }

    /**
     * Drops every queued task at [atOrBelow] or lower priority (memory pressure, a scrub jump that
     * invalidates the prefetch window). Running work finishes. Waiters get [WorkDroppedException].
     */
    fun dropQueued(atOrBelow: LoadPriority) {
        val dropped = ArrayList<Task>()
        synchronized(lock) {
            for (lane in atOrBelow.ordinal until queues.size) {
                for (t in queues[lane]) {
                    if (tasks[t.key] === t) tasks.remove(t.key)
                    dropped += t
                }
                queues[lane].clear()
            }
        }
        for (t in dropped) t.result.completeExceptionally(WorkDroppedException())
    }

    private fun release(task: Task) {
        var cancel: Job? = null
        var wasQueued = false
        synchronized(lock) {
            task.waiters--
            if (task.waiters > 0) return
            // Detach first so a new request for the key starts fresh work instead of joining a
            // cancelled one.
            if (tasks[task.key] === task) tasks.remove(task.key)
            if (task.job == null) wasQueued = queues[task.priority.ordinal].remove(task)
            else cancel = task.job
        }
        if (wasQueued) task.result.cancel()
        cancel?.cancel()
    }

    private fun dispatch() {
        val starting = ArrayList<Job>(2)
        synchronized(lock) {
            while (running < maxConcurrent) {
                val t = pollNext() ?: break
                running++
                if (t.lowLane) runningLow++
                if (t.bulkLane) runningBulk++
                val job =
                    scope.launch(start = CoroutineStart.LAZY) {
                        try {
                            t.result.complete(work(t.key, t.payload))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            t.result.completeExceptionally(e)
                        }
                    }
                job.invokeOnCompletion { onFinished(t) }
                t.job = job
                starting += job
            }
        }
        for (job in starting) job.start()
    }

    private fun onFinished(t: Task) {
        synchronized(lock) {
            running--
            if (t.lowLane) runningLow--
            if (t.bulkLane) runningBulk--
            if (tasks[t.key] === t) tasks.remove(t.key)
        }
        // Cancelled before or during execution: make sure no waiter hangs.
        if (!t.result.isCompleted) t.result.cancel()
        dispatch()
    }

    /** Next task to admit under the lane and capacity rules, or null. Caller holds [lock]. */
    private fun pollNext(): Task? {
        queues[LoadPriority.Visible.ordinal].removeFirstOrNull()?.let {
            return it
        }
        if (runningLow >= lowCap) return null
        pollPrefetch()?.let {
            it.lowLane = true
            return it
        }
        if (paused || runningBulk >= bulkCap) return null
        return queues[LoadPriority.Bulk.ordinal].removeLastOrNull()?.also {
            it.lowLane = true
            it.bulkLane = true
        }
    }

    /** Explicit viewport batches rank nearest first; unranked speculative work stays LIFO. */
    private fun pollPrefetch(): Task? {
        val queue = queues[LoadPriority.Prefetch.ordinal]
        if (queue.isEmpty()) return null
        var best = queue.lastIndex
        for (i in queue.lastIndex - 1 downTo 0) {
            if (queue[i].queueOrder < queue[best].queueOrder) best = i
        }
        return queue.removeAt(best)
    }
}
