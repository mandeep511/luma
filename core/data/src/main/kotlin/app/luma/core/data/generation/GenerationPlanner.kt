package app.luma.core.data.generation

import app.luma.core.model.ApiFormat
import app.luma.core.model.DataLocation
import app.luma.core.model.Disclosure
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenCapabilities
import app.luma.core.model.GenEstimate
import app.luma.core.model.GenInput
import app.luma.core.model.GenPlan
import app.luma.core.model.GenerationRequest
import app.luma.core.model.MaskSupport
import app.luma.core.model.ModelId
import app.luma.core.model.Money
import app.luma.core.model.NetworkClass
import app.luma.core.model.ProviderConfig
import app.luma.core.model.ProviderHealth
import app.luma.core.model.ProviderHealthState
import dev.zacsweers.metro.Inject

/**
 * `plan()` resolution (generation-providers.md section 2.3): chain order, capability filter (kept
 * with a `blockedReason`, never hidden), health marks, disclosure and spend flags. No network:
 * models come from the 24 h cache; nothing runs.
 */
@Inject
class GenerationPlanner(
    private val store: GenerationStateStore,
    private val gateway: RemoteGenerationGateway,
    private val policySource: GenerationPolicySource,
    private val ledger: SpendLedger,
    private val health: ProviderHealthTracker,
    private val network: NetworkStatus,
) {
    suspend fun plan(request: GenerationRequest): GenPlan {
        val state = store.snapshot()
        val policy = policySource.current()
        val online = network.isOnline()
        val providers = state.providers.filter { it.enabled }.sortedBy { it.order }
        // preferRemote off: on-device first when eligible; on: remotes first (section 2.3 rule 1).
        val ordered =
            if (policy.preferRemote)
                providers.sortedBy { if (it.format == ApiFormat.OnDevice) 1 else 0 }
            else providers.sortedBy { if (it.format == ApiFormat.OnDevice) 0 else 1 }
        val candidates = ordered.map { candidateFor(it, request, state, policy, online) }
        return GenPlan(request, candidates)
    }

    suspend fun candidateFor(
        config: ProviderConfig,
        request: GenerationRequest,
        state: GenerationState,
        policy: GenerationPolicy,
        online: Boolean,
    ): GenCandidate {
        val model = config.defaultModel ?: state.models[config.id]?.models?.firstOrNull()?.id
        val disclosure = disclosureFor(config, request, state)
        val baseHealth = health.health.value[config.id]
        val shownHealth =
            if (!online && config.network == NetworkClass.PublicHttps) {
                ProviderHealth(
                    ProviderHealthState.Offline,
                    baseHealth?.latencyMillis,
                    null,
                    System.currentTimeMillis(),
                )
            } else baseHealth
        if (config.format == ApiFormat.OnDevice || model == null) {
            return GenCandidate(
                provider = config.id,
                providerName = config.displayName,
                model = model ?: ModelId(""),
                estimate = GenEstimate(null, null, null, null, 0),
                disclosure = disclosure,
                health = shownHealth,
                blockedReason =
                    if (config.format == ApiFormat.OnDevice) "Unavailable on this device"
                    else "Choose a model for this provider",
                needsCostConfirmation = false,
            )
        }
        val caps = capabilitiesFor(config, model, state)
        val switches = policySource.provider(config.id)
        val composed = InputComposer.compose(request, caps.maxReferenceImages)
        val blocked =
            when {
                config.network == NetworkClass.LanHttp && !switches.cleartextConfirmed ->
                    "Confirm this server on your network first"
                request.inputs.isEmpty() && !caps.textToImage ->
                    "This model can't make images from text"
                request.inputs.isNotEmpty() && !caps.imageEdit -> "Pick a model that edits images"
                composed == null && request.includesReference -> "This model can't use a reference"
                composed == null -> "Pick a model that accepts several images"
                !online && config.network == NetworkClass.PublicHttps -> "You're offline"
                else -> null
            }
        val estimate =
            estimate(config, model, request, composed?.inputs ?: request.inputs, state, policy)
        val free = ProviderEndpoints.isFree(config)
        val spend =
            ledger.decide(
                config.id,
                config.limits.monthlyCap?.micros,
                estimate.costMax?.micros,
                policy,
                free,
            )
        val perJobOver =
            config.limits.perJobCap?.let { cap -> (estimate.costMax?.micros ?: 0L) > cap.micros } ==
                true
        return GenCandidate(
            provider = config.id,
            providerName = config.displayName,
            model = model,
            estimate = estimate,
            disclosure = disclosure,
            health = shownHealth,
            blockedReason = blocked,
            needsCostConfirmation = spend != SpendDecision.Ok || perJobOver,
        )
    }

    /** Capabilities from the model cache, probe results and the user's custom-server toggles. */
    suspend fun capabilitiesFor(
        config: ProviderConfig,
        model: ModelId,
        state: GenerationState,
    ): GenCapabilities {
        if (config.format == ApiFormat.OnDevice) return NONE
        val endpoint =
            RemoteEndpoint(config.id, config.format, config.baseUrl, config.network, null, false)
        val discovered = state.models[config.id]?.models?.firstOrNull { it.id == model }
        val switches = policySource.provider(config.id)
        val overrides =
            CapabilityOverrides(
                editsDeclared = switches.editsDeclared,
                severalDeclared = switches.severalDeclared,
                probed = state.probes[GenerationState.probeKey(config.id, model)],
            )
        return gateway.capabilities(endpoint, model, discovered, overrides)
    }

    /**
     * One-time disclosure per provider, host and input class (DG4): the hash changes with the
     * destination or when the reference is included for the first time, not with the item count.
     */
    fun disclosureFor(
        config: ProviderConfig,
        request: GenerationRequest,
        state: GenerationState,
    ): Disclosure {
        val host = ProviderEndpoints.hostOf(config)
        val hash =
            RenderKeys.sha256Hex(
                "disclosure|v1|${config.id.value}|${config.format.name}|$host|cutouts" +
                    if (request.includesReference) "|reference" else ""
            )
        return Disclosure(
            providerName = config.displayName,
            host = host,
            cutoutCount = request.inputs.count { it is GenInput.GarmentCutout },
            includesReference = request.includesReference,
            hash = hash,
            needsConfirmation = hash !in state.disclosures[config.id].orEmpty(),
        )
    }

    private fun estimate(
        config: ProviderConfig,
        model: ModelId,
        request: GenerationRequest,
        inputs: List<GenInput>,
        state: GenerationState,
        policy: GenerationPolicy,
    ): GenEstimate {
        val price = state.models[config.id]?.models?.firstOrNull { it.id == model }?.pricePerImage
        val cost =
            when {
                ProviderEndpoints.isFree(config) -> Money(0)
                price != null -> Money(price.micros * request.count.coerceAtLeast(1))
                else -> null
            }
        val latency = health.health.value[config.id]?.latencyMillis
        val secondsMin = latency?.let { (it * 6 / 10_000).toInt().coerceAtLeast(1) } ?: 10
        val secondsMax =
            latency?.let { (it * 16 / 10_000).toInt().coerceAtLeast(secondsMin + 1) } ?: 60
        return GenEstimate(
            costMin = cost,
            costMax = cost,
            secondsMin = secondsMin,
            secondsMax = secondsMax,
            bytesUploaded = inputs.sumOf { estimateUploadBytes(it, policy.uploadMaxEdge) },
        )
    }

    companion object {
        val NONE =
            GenCapabilities(
                textToImage = false,
                imageEdit = false,
                maxReferenceImages = 0,
                maskSupport = MaskSupport.None,
                maxOutputPixels = 0,
                streamingPreviews = false,
                dataLocation = DataLocation.OnDevice,
                providerWatermarks = false,
            )

        /** About: PNG cutouts ~2 B/px, JPEG reference ~0.3 B/px after re-encode at [maxEdge]. */
        fun estimateUploadBytes(input: GenInput, maxEdge: Int): Long =
            when (input) {
                is GenInput.GarmentCutout -> {
                    val w = input.cutout.widthPx.coerceAtLeast(1)
                    val h = input.cutout.heightPx.coerceAtLeast(1)
                    val scale = minOf(1.0, maxEdge.toDouble() / maxOf(w, h))
                    (w * scale * h * scale * 2.0).toLong()
                }
                is GenInput.Reference -> (maxEdge.toLong() * maxEdge * 3 / 4 * 3 / 10)
            }
    }
}
