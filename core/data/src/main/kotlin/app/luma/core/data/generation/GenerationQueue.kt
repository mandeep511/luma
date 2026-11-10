package app.luma.core.data.generation

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenError
import app.luma.core.model.GenEvent
import app.luma.core.model.GenPlan
import app.luma.core.model.GenerationResult
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.map

/**
 * "Queue for when I'm online" (generation-providers.md section 4.2, DG6). Queued previews send on
 * Wi-Fi only by default (setting `gen.queue_network`), via WorkManager with a network constraint.
 * Each item keeps the disclosure and estimate the user confirmed; if the provider, the upload set
 * or the estimated cost rose by more than 25 %, it asks again instead of sending.
 *
 * A separate interface from [app.luma.core.data.api.GenerationService] (which stays unchanged);
 * consumed by `:feature:wardrobe` (chip "Preview queued · waits for Wi-Fi · Change").
 */
interface GenerationQueue {
    fun observeQueue(): Flow<List<QueuedGeneration>>

    /** Finished queued previews, for the quiet in-app "ready" notice. Hot, no replay. */
    val completed: SharedFlow<GenerationResult>

    /** The network the queue currently waits for, for the chip copy. */
    suspend fun waitsFor(): QueueNetwork

    /** Requires the candidate's disclosure to be confirmed already. Returns the queue item id. */
    suspend fun enqueue(plan: GenPlan, candidate: GenCandidate): Outcome<String>

    suspend fun cancel(id: String): Outcome<Unit>

    /**
     * User re-confirmed a `NeedsConfirmation` or `PausedAtCap` item: send it with today's estimate.
     */
    suspend fun reconfirm(id: String, candidate: GenCandidate): Outcome<Unit>

    /** Re-applies the network setting (call after the user changes "Send queued previews"). */
    suspend fun reschedule()
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class WorkManagerGenerationQueue(
    private val context: Context,
    private val store: GenerationStateStore,
    private val policySource: GenerationPolicySource,
    private val notifier: GenerationQueueNotifier,
) : GenerationQueue {
    private val results = MutableSharedFlow<GenerationResult>(extraBufferCapacity = 8)
    override val completed: SharedFlow<GenerationResult> = results

    internal fun publish(result: GenerationResult) {
        results.tryEmit(result)
    }

    override fun observeQueue(): Flow<List<QueuedGeneration>> =
        store.state.map { it.queue }.distinctUntilChanged()

    override suspend fun waitsFor(): QueueNetwork = policySource.current().queueNetwork

    override suspend fun enqueue(plan: GenPlan, candidate: GenCandidate): Outcome<String> {
        val state = store.snapshot()
        if (state.provider(candidate.provider) == null) return Outcome.Failure(LumaError.NotFound)
        if (candidate.disclosure.hash !in state.disclosures[candidate.provider].orEmpty()) {
            return Outcome.Failure(LumaError.Io("Confirm what will be sent first"))
        }
        val id = UUID.randomUUID().toString()
        val item =
            QueuedGeneration(
                id = id,
                request = plan.request,
                provider = candidate.provider,
                model = candidate.model,
                confirmedDisclosureHash = candidate.disclosure.hash,
                confirmedEstimateMaxMicros = candidate.estimate.costMax?.micros,
                createdAtMillis = System.currentTimeMillis(),
                state = QueueState.Waiting,
                attempts = 0,
            )
        store.update { s -> s.copy(queue = s.queue + item) }
        val network = policySource.current().queueNetwork
        schedule(network, ExistingWorkPolicy.APPEND_OR_REPLACE)
        notifier.queued(store.snapshot().queue.count { it.state == QueueState.Waiting }, network)
        return Outcome.Success(id)
    }

    override suspend fun cancel(id: String): Outcome<Unit> {
        var found = false
        store.update { s ->
            found = s.queue.any { it.id == id }
            s.copy(queue = s.queue.filterNot { it.id == id })
        }
        if (store.snapshot().queue.none { it.state == QueueState.Waiting }) notifier.clear()
        return if (found) Outcome.Success(Unit) else Outcome.Failure(LumaError.NotFound)
    }

    override suspend fun reconfirm(id: String, candidate: GenCandidate): Outcome<Unit> {
        var found = false
        store.update { s ->
            s.copy(
                queue =
                    s.queue.map {
                        if (it.id != id) it
                        else {
                            found = true
                            it.copy(
                                provider = candidate.provider,
                                model = candidate.model,
                                confirmedDisclosureHash = candidate.disclosure.hash,
                                confirmedEstimateMaxMicros = candidate.estimate.costMax?.micros,
                                state = QueueState.Waiting,
                            )
                        }
                    }
            )
        }
        if (!found) return Outcome.Failure(LumaError.NotFound)
        schedule(policySource.current().queueNetwork, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Outcome.Success(Unit)
    }

    override suspend fun reschedule() {
        if (store.snapshot().queue.any { it.state == QueueState.Waiting }) {
            schedule(policySource.current().queueNetwork, ExistingWorkPolicy.REPLACE)
        }
    }

    private fun schedule(network: QueueNetwork, policy: ExistingWorkPolicy) {
        val constraints =
            Constraints.Builder()
                .setRequiredNetworkType(
                    if (network == QueueNetwork.WifiOnly) NetworkType.UNMETERED
                    else NetworkType.CONNECTED
                )
                .build()
        val request =
            OneTimeWorkRequestBuilder<GenerationQueueWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, policy, request)
    }

    companion object {
        const val WORK_NAME = "luma.gen.queue"
    }
}

/** Drains the queue once the network constraint holds. Bulk priority (C3) on the Net lane. */
@SingleIn(AppScope::class)
@Inject
class GenerationQueueProcessor(
    private val store: GenerationStateStore,
    private val planner: GenerationPlanner,
    private val runner: GenerationRunner,
    private val queue: WorkManagerGenerationQueue,
    private val notifier: GenerationQueueNotifier,
) {
    /** True when items are still waiting (the worker then asks WorkManager to retry). */
    suspend fun drain(): Boolean {
        val handled = HashSet<String>()
        while (true) {
            val item =
                store.snapshot().queue.firstOrNull {
                    it.state == QueueState.Waiting && it.id !in handled
                } ?: break
            handled += item.id
            process(item)
        }
        val waiting = store.snapshot().queue.count { it.state == QueueState.Waiting }
        if (waiting == 0) notifier.clear()
        return waiting > 0
    }

    private suspend fun process(item: QueuedGeneration) {
        setState(item.id, QueueState.Sending)
        val plan = planner.plan(item.request)
        val candidate =
            plan.candidates.firstOrNull { it.provider == item.provider && it.model == item.model }
        val confirmed = item.confirmedEstimateMaxMicros
        val now = candidate?.estimate?.costMax?.micros
        val costRose =
            when {
                now == null -> false
                confirmed == null -> now > 0
                else -> now * 100 > confirmed * 125
            }
        if (
            candidate == null ||
                candidate.disclosure.hash != item.confirmedDisclosureHash ||
                costRose
        ) {
            setState(item.id, QueueState.NeedsConfirmation)
            return
        }
        if (candidate.blockedReason == "You're offline") {
            setState(item.id, QueueState.Waiting)
            return
        }
        val terminal =
            runner
                .run(plan, candidate, NetPriority.Bulk, unattended = true)
                .filter { it is GenEvent.Done || it is GenEvent.Failed }
                .last()
        when (terminal) {
            is GenEvent.Done -> {
                store.update { s -> s.copy(queue = s.queue.filterNot { it.id == item.id }) }
                queue.publish(terminal.result)
                notifier.ready(terminal.result)
            }
            is GenEvent.Failed -> {
                val next =
                    when {
                        terminal.error == GenError.SpendCapReached -> QueueState.PausedAtCap
                        terminal.retryable && item.attempts + 1 < MAX_QUEUE_ATTEMPTS ->
                            QueueState.Waiting
                        else -> QueueState.Failed
                    }
                store.update { s ->
                    s.copy(
                        queue =
                            s.queue.map {
                                if (it.id == item.id)
                                    it.copy(state = next, attempts = it.attempts + 1)
                                else it
                            }
                    )
                }
            }
            else -> Unit
        }
    }

    private suspend fun setState(id: String, state: QueueState) {
        store.update { s ->
            s.copy(queue = s.queue.map { if (it.id == id) it.copy(state = state) else it })
        }
    }

    private companion object {
        const val MAX_QUEUE_ATTEMPTS = 5
    }
}

class GenerationQueueWorker(
    context: Context,
    params: WorkerParameters,
    private val processor: GenerationQueueProcessor,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (processor.drain()) Result.retry() else Result.success()
}

/**
 * Creates [GenerationQueueWorker] with its dependencies. `:app` adds it to WorkManager's
 * configuration (see core/generation-remote/WIRING.md); returns null for other workers so a
 * `DelegatingWorkerFactory` can chain it.
 */
@Inject
class GenerationWorkerFactory(private val processor: GenerationQueueProcessor) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? =
        if (workerClassName == GenerationQueueWorker::class.java.name) {
            GenerationQueueWorker(appContext, workerParameters, processor)
        } else null
}
