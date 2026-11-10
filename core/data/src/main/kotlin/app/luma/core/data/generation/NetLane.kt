package app.luma.core.data.generation

import app.luma.core.model.GenInput
import app.luma.core.model.GenerationRequest
import app.luma.core.model.ProviderId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Scheduling class on the Net lane (ml-runtime.md section 1; generation-providers.md section 2.6).
 */
enum class NetPriority {
    /** C0 Interactive without a short deadline: a user started this one generation. */
    Interactive,
    /** C3 Bulk (`gen.batch`, offline queue): yields to interactive work at admission. */
    Bulk,
}

/**
 * `gen.outfit(<id>)` / `gen.item(<id>)`: a newer generation for the same target replaces the older.
 */
@JvmInline
value class SupersessionKey(val value: String) {
    companion object {
        fun of(request: GenerationRequest): SupersessionKey {
            request.outfitId?.let {
                return SupersessionKey("gen.outfit(${it.value})")
            }
            val firstItem =
                request.inputs.firstNotNullOfOrNull { (it as? GenInput.GarmentCutout)?.item }
            return SupersessionKey(
                if (firstItem != null) "gen.item(${firstItem.value})"
                else "gen.prompt(${request.prompt.hashCode()})"
            )
        }
    }
}

/** Thrown into a job that a newer job with the same [SupersessionKey] replaced. */
class SupersededException : CancellationException("Replaced previous attempt")

/**
 * The cloud branch of the ML runtime's Net lane: no accelerator, no residency, per-provider
 * concurrency (default from `ProviderLimits.maxConcurrency`), supersession by key and priority at
 * admission (interactive before bulk). Gesture safety is unaffected: nothing here touches the main
 * thread; uploads and downloads are not paused by governor modes (section 2.6).
 *
 * TODO(ml): fold into the :core:ml Conductor's Net lane once it exposes one; the cutout re-encode
 *   should then run as a governed Preprocess quantum on CPU-little.
 */
@SingleIn(AppScope::class)
@Inject
class NetLane {
    private val running = ConcurrentHashMap<SupersessionKey, Job>()
    private val permits = ConcurrentHashMap<ProviderId, Semaphore>()
    private val interactiveWaiting = MutableStateFlow(0)

    /**
     * Runs [block] on the lane. Cancels any job running under [key] first (the older one fails with
     * [SupersededException]). Suspends while the provider's permits are taken; bulk work also waits
     * while interactive work is queued.
     */
    suspend fun <T> run(
        key: SupersessionKey,
        provider: ProviderId,
        maxConcurrency: Int,
        priority: NetPriority,
        block: suspend () -> T,
    ): T {
        val me = currentCoroutineContext().job
        running.put(key, me)?.takeIf { it !== me }?.cancel(SupersededException())
        try {
            val sem = permits.getOrPut(provider) { Semaphore(maxConcurrency.coerceIn(1, 4)) }
            if (priority == NetPriority.Interactive) {
                var admitted = false
                interactiveWaiting.update { it + 1 }
                try {
                    return sem.withPermit {
                        admitted = true
                        interactiveWaiting.update { it - 1 }
                        block()
                    }
                } finally {
                    // Cancelled while waiting for a permit.
                    if (!admitted) interactiveWaiting.update { it - 1 }
                }
            } else {
                interactiveWaiting.first { it == 0 }
                return sem.withPermit { block() }
            }
        } finally {
            running.remove(key, me)
        }
    }
}
