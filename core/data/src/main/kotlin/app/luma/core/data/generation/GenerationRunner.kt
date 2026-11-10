package app.luma.core.data.generation

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.Outcome
import app.luma.core.common.traceSection
import app.luma.core.model.ApiFormat
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenError
import app.luma.core.model.GenEvent
import app.luma.core.model.GenInput
import app.luma.core.model.GenPlan
import app.luma.core.model.GenerationRecord
import app.luma.core.model.GenerationRequest
import app.luma.core.model.GenerationResult
import app.luma.core.model.NetworkClass
import app.luma.core.model.ProviderConfig
import app.luma.core.model.ProviderId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs one candidate of a plan with the policy of generation-providers.md: disclosure gate, spend
 * gate, cache hit, offline check, Net-lane admission (supersession `gen.outfit(id)`), bounded
 * retries with backoff, and fallback that is only suggested unless "Switch automatically" is on
 * (DG3). Emits exactly one terminal event (`Done` or `Failed`).
 */
@SingleIn(AppScope::class)
@Inject
class GenerationRunner(
    private val store: GenerationStateStore,
    private val gateway: RemoteGenerationGateway,
    private val endpoints: ProviderEndpoints,
    private val policySource: GenerationPolicySource,
    private val ledger: SpendLedger,
    private val cache: RenderCache,
    private val inputs: GenerationInputLoader,
    private val lane: NetLane,
    private val health: ProviderHealthTracker,
    private val network: NetworkStatus,
    private val planner: GenerationPlanner,
    @Dispatcher(LumaDispatcher.Default) private val compute: CoroutineDispatcher,
) {
    private sealed interface Terminal {
        data class Done(val result: GenerationResult) : Terminal

        data class Fail(val error: GenError, val retryable: Boolean) : Terminal
    }

    /**
     * [unattended]: offline queue / batch. Then spend caps pause instead of asking, and nothing
     * switches provider (a queued item only sends what its confirmed disclosure covers).
     */
    fun run(
        plan: GenPlan,
        first: GenCandidate,
        priority: NetPriority,
        unattended: Boolean,
    ): Flow<GenEvent> = channelFlow {
        val policy = policySource.current()
        var candidate = first
        val tried = HashSet<ProviderId>()
        while (true) {
            tried += candidate.provider
            when (val t = attempt(this, plan.request, candidate, priority, unattended, policy)) {
                is Terminal.Done -> {
                    send(GenEvent.Done(t.result))
                    return@channelFlow
                }
                is Terminal.Fail -> {
                    val next =
                        if (unattended || !GenerationRetryPolicy.allowsFallback(t.error)) null
                        else
                            plan.candidates.firstOrNull {
                                it.blockedReason == null && it.provider !in tried
                            }
                    if (
                        next != null &&
                            policy.switchAutomatically &&
                            canSwitchSilently(candidate, next, plan.request)
                    ) {
                        send(GenEvent.Working(null, "Switched to ${next.providerName}"))
                        candidate = next
                        continue
                    }
                    if (next != null) send(GenEvent.FallbackSuggested(t.error, next))
                    send(GenEvent.Failed(t.error, t.retryable))
                    return@channelFlow
                }
            }
        }
    }
        // Hashing, JSON and policy run off the main thread; collectors may be on Main.
        .flowOn(compute)

    /**
     * Automatic switching never crosses from on-device to remote, never needs a new disclosure and
     * never needs a cost confirmation (those always ask).
     */
    private suspend fun canSwitchSilently(
        from: GenCandidate,
        to: GenCandidate,
        request: GenerationRequest,
    ): Boolean {
        val state = store.snapshot()
        val fromConfig = state.provider(from.provider) ?: return false
        val toConfig = state.provider(to.provider) ?: return false
        if (fromConfig.format == ApiFormat.OnDevice && toConfig.format != ApiFormat.OnDevice)
            return false
        if (to.needsCostConfirmation) return false
        return !planner.disclosureFor(toConfig, request, state).needsConfirmation
    }

    private suspend fun attempt(
        scope: ProducerScope<GenEvent>,
        request: GenerationRequest,
        candidate: GenCandidate,
        priority: NetPriority,
        unattended: Boolean,
        policy: GenerationPolicy,
    ): Terminal {
        val state = store.snapshot()
        val config =
            state.provider(candidate.provider)
                ?: return Terminal.Fail(GenError.Unsupported("This provider was removed"), false)
        if (!config.enabled)
            return Terminal.Fail(GenError.Unsupported("This provider is turned off"), false)
        candidate.blockedReason?.let {
            return Terminal.Fail(GenError.Unsupported(it), false)
        }
        if (config.format == ApiFormat.OnDevice) {
            // TODO(ml): LocalOnDevice adapter (Ml.run(MlTask.Generate(local)), exclusive lease,
            // D6).
            return Terminal.Fail(GenError.Unsupported("Unavailable on this device"), false)
        }
        if (!policy.enabled)
            return Terminal.Fail(GenError.Unsupported("AI previews are turned off"), false)

        // One-time disclosure (DG4): generate() must not upload anything not confirmed.
        if (planner.disclosureFor(config, request, state).needsConfirmation) {
            return Terminal.Fail(GenError.Unsupported("Confirm what will be sent first"), false)
        }
        val endpoint = endpoints.endpoint(config)
        if (config.network == NetworkClass.LanHttp && !endpoint.cleartextConfirmed) {
            return Terminal.Fail(
                GenError.Unsupported("Confirm this server on your network first"),
                false,
            )
        }

        // Spend (DG8). Interactive: the UI confirmed `needsCostConfirmation` before calling.
        val free = ProviderEndpoints.isFree(config)
        val estimateMax = candidate.estimate.costMax?.micros
        if (unattended) {
            val decision =
                ledger.decide(
                    config.id,
                    config.limits.monthlyCap?.micros,
                    estimateMax,
                    policy,
                    free,
                )
            if (decision == SpendDecision.CapReached)
                return Terminal.Fail(GenError.SpendCapReached, false)
        }

        // Composition ladder (section 2.8) and cache.
        val caps = planner.capabilitiesFor(config, candidate.model, state)
        val composed =
            InputComposer.compose(request, caps.maxReferenceImages)
                ?: return Terminal.Fail(
                    GenError.Unsupported(
                        if (request.includesReference) "This model can't use a reference"
                        else "Pick a model that accepts several images"
                    ),
                    false,
                )
        val effective = request.copy(inputs = composed.inputs)
        val host = ProviderEndpoints.hostOf(config)
        val key =
            traceSection("Gen.renderKey") {
                RenderKeys.of(effective, config.format, host, candidate.model, policy.uploadMaxEdge)
            }
        cache.get(key)?.let {
            return Terminal.Done(it)
        }

        if (config.network == NetworkClass.PublicHttps && !network.isOnline()) {
            return Terminal.Fail(GenError.Offline, true)
        }
        if (composed.compositionNote != null)
            scope.send(GenEvent.Working(null, composed.compositionNote))

        val images =
            when (val loaded = inputs.load(composed.inputs)) {
                is Outcome.Success -> loaded.value
                is Outcome.Failure ->
                    return Terminal.Fail(
                        GenError.BadResponse("A selected image is no longer available"),
                        false,
                    )
            }

        scope.send(GenEvent.Queued(null))
        var result: Terminal? = null
        val uploaded = AtomicBoolean(false)
        val work = scope.launch {
            result =
                lane.run(
                    SupersessionKey.of(request),
                    config.id,
                    config.limits.maxConcurrency,
                    priority,
                ) {
                    withTimeoutOrNull(GenerationRetryPolicy.JOB_DEADLINE_MILLIS) {
                        attemptLoop(
                            scope,
                            config,
                            endpoint,
                            candidate,
                            effective,
                            images,
                            key,
                            free,
                            estimateMax,
                            policy,
                            uploaded,
                        )
                    }
                        ?: Terminal.Fail(
                            GenError.Timeout(afterUpload = uploaded.get()),
                            !uploaded.get(),
                        )
                }
        }
        work.join()
        // Superseded by a newer generation for the same outfit/item ("Replaced previous attempt").
        return result ?: Terminal.Fail(GenError.Cancelled, false)
    }

    private suspend fun attemptLoop(
        scope: ProducerScope<GenEvent>,
        config: ProviderConfig,
        endpoint: RemoteEndpoint,
        candidate: GenCandidate,
        request: GenerationRequest,
        images: List<UploadImage>,
        key: app.luma.core.model.RenderKey,
        free: Boolean,
        estimateMax: Long?,
        policy: GenerationPolicy,
        uploaded: AtomicBoolean,
    ): Terminal {
        val stillWorking = scope.launch {
            delay(GenerationRetryPolicy.STILL_WORKING_AFTER_MILLIS)
            scope.send(GenEvent.Working(null, "Still working. This can take a minute."))
        }
        try {
            var attempt = 1
            while (true) {
                val call =
                    RemoteGenCall(
                        feature = request.feature,
                        prompt = request.prompt,
                        images = images,
                        size = request.size,
                        count = request.count,
                        seed = request.seed,
                        maxEdge = policy.uploadMaxEdge,
                    )
                val startedAt = System.currentTimeMillis()
                val r =
                    gateway.generate(endpoint, candidate.model, call) { p ->
                        scope.trySend(GenEvent.Uploading(p))
                        val total = p.total
                        if (
                            total != null && p.done >= total && uploaded.compareAndSet(false, true)
                        ) {
                            scope.trySend(GenEvent.Working(null, null))
                        }
                    }
                when (r) {
                    is RemoteResult.Ok -> {
                        health.success(config.id, System.currentTimeMillis() - startedAt)
                        val cost = r.value.costMicrosUsd ?: if (free) null else estimateMax
                        if (cost != null) ledger.record(config.id, cost)
                        val record =
                            GenerationRecord(
                                renderKey = key,
                                providerName = config.displayName,
                                model = candidate.model.value,
                                feature = request.feature,
                                createdAtMillis = System.currentTimeMillis(),
                                sourceItems =
                                    request.inputs.mapNotNull {
                                        (it as? GenInput.GarmentCutout)?.item
                                    },
                                referenceRevision =
                                    request.inputs.firstNotNullOfOrNull {
                                        (it as? GenInput.Reference)?.revision
                                    },
                                costMicrosUsd = cost,
                                providerSignalsFound = r.value.providerSignals,
                            )
                        return try {
                            Terminal.Done(cache.put(key, r.value, record))
                        } catch (e: IOException) {
                            Terminal.Fail(GenError.BadResponse("Couldn't store the preview"), true)
                        }
                    }
                    is RemoteResult.Err -> {
                        health.failure(config.id, r.error)
                        val afterUpload = r.uploadCompleted || uploaded.get()
                        if (
                            GenerationRetryPolicy.shouldRetry(
                                r.error,
                                afterUpload,
                                config.format,
                                attempt,
                            )
                        ) {
                            val wait = GenerationRetryPolicy.backoffMillis(r.error, attempt)
                            if (r.error is GenError.RateLimited) {
                                scope.send(
                                    GenEvent.Working(
                                        null,
                                        "Busy. Retrying in ${(wait + 999) / 1000} s.",
                                    )
                                )
                            }
                            delay(wait)
                            attempt++
                            uploaded.set(false)
                            continue
                        }
                        return Terminal.Fail(r.error, GenerationRetryPolicy.isRetryable(r.error))
                    }
                }
            }
        } finally {
            stillWorking.cancel()
        }
    }
}
