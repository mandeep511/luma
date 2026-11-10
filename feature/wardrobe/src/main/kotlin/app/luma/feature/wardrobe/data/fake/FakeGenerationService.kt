package app.luma.feature.wardrobe.data.fake

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.GenerationService
import app.luma.core.model.ApiFormat
import app.luma.core.model.DataLocation
import app.luma.core.model.Disclosure
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenCapabilities
import app.luma.core.model.GenEstimate
import app.luma.core.model.GenEvent
import app.luma.core.model.GenInput
import app.luma.core.model.GenModel
import app.luma.core.model.GenPlan
import app.luma.core.model.GenerationRecord
import app.luma.core.model.GenerationRequest
import app.luma.core.model.GenerationResult
import app.luma.core.model.MaskSupport
import app.luma.core.model.MediaId
import app.luma.core.model.ModelId
import app.luma.core.model.Money
import app.luma.core.model.NetworkClass
import app.luma.core.model.Progress
import app.luma.core.model.ProviderConfig
import app.luma.core.model.ProviderHealth
import app.luma.core.model.ProviderHealthState
import app.luma.core.model.ProviderId
import app.luma.core.model.ProviderLimits
import app.luma.core.model.RenderKey
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [GenerationService] with an on-device row and two online providers. Every knob a screen
 * state depends on is a public var, so tests and screenshots can stage any state of the
 * generation-providers.md section 4.2 matrix. Progress is emitted at 4 Hz like the real router.
 */
class FakeGenerationService(
    private val references: FakeReferencePhotoStore? = null,
    private val now: () -> Long = { WardrobeSamples.GOA_DAY },
    /** Called when a render linked to an outfit finishes (the real service writes the link). */
    private val onResult: (GenerationResult, GenerationRequest) -> Unit = { _, _ -> },
) : GenerationService {
    val openRouter = ProviderId("openrouter")
    val openAi = ProviderId("openai")
    val onDevice = ProviderId("device")

    var onDeviceAvailable = false
    var offline = false
    /**
     * Images OpenRouter's model accepts; set to 1 to exercise "This model can't use a reference".
     */
    var openRouterMaxRefs = 14
    var pricePerImage = Money(40_000)
    var askAbove = Money(250_000)
    /** Step delay; 0 in unit tests. */
    var stepMillis = 250L
    /** Replaces the default event script when set. */
    var script: ((GenPlan, GenCandidate) -> Flow<GenEvent>)? = null

    private val confirmed = HashSet<String>()
    private val ids = AtomicLong(0)
    private val results = MutableStateFlow<Map<RenderKey, GenerationResult>>(emptyMap())
    val generated = ArrayList<GenerationRequest>()

    private val providers =
        MutableStateFlow(
            listOf(
                config(
                    onDevice,
                    ApiFormat.OnDevice,
                    "On this phone",
                    "localhost",
                    NetworkClass.Localhost,
                    0,
                ),
                config(
                    openRouter,
                    ApiFormat.OpenRouter,
                    "OpenRouter",
                    "https://openrouter.ai/api/v1",
                    NetworkClass.PublicHttps,
                    1,
                ),
                config(
                    openAi,
                    ApiFormat.OpenAiCompatible,
                    "OpenAI",
                    "https://api.openai.com/v1",
                    NetworkClass.PublicHttps,
                    2,
                ),
            )
        )

    private fun config(
        id: ProviderId,
        format: ApiFormat,
        name: String,
        base: String,
        network: NetworkClass,
        order: Int,
    ) =
        ProviderConfig(
            id,
            format,
            name,
            base,
            defaultModel = null,
            enabled = true,
            network = network,
            limits = ProviderLimits(monthlyCap = Money(5_000_000), perJobCap = null),
            keyRef = null,
            order = order,
        )

    fun results(): Flow<Map<RenderKey, GenerationResult>> = results.asStateFlow()

    fun observeResult(key: RenderKey): Flow<GenerationResult?> = results.map { it[key] }

    /** Seeds a finished render (screenshots of screen 20). */
    fun seed(result: GenerationResult) = results.update { it + (result.renderKey to result) }

    override fun observeProviders(): Flow<List<ProviderConfig>> = providers.asStateFlow()

    override suspend fun saveProvider(config: ProviderConfig): Outcome<Unit> {
        providers.update { list -> list.filter { it.id != config.id } + config }
        return Outcome.Success(Unit)
    }

    override suspend fun removeProvider(id: ProviderId): Outcome<Unit> {
        providers.update { list -> list.filter { it.id != id } }
        return Outcome.Success(Unit)
    }

    override suspend fun setApiKey(id: ProviderId, key: CharArray): Outcome<Unit> {
        key.fill('\u0000')
        return Outcome.Success(Unit)
    }

    private fun modelFor(id: ProviderId): GenModel =
        when (id) {
            onDevice ->
                GenModel(ModelId("on-device"), "On-device", caps(2, DataLocation.OnDevice), null)
            openRouter ->
                GenModel(
                    ModelId("gemini-3.1-flash-image"),
                    "Gemini 3.1 Flash Image",
                    caps(openRouterMaxRefs, DataLocation.ThirdPartyCloud, watermarks = true),
                    pricePerImage,
                )
            else ->
                GenModel(
                    ModelId("gpt-image-1"),
                    "GPT Image 1",
                    caps(4, DataLocation.ThirdPartyCloud),
                    pricePerImage,
                )
        }

    private fun caps(refs: Int, where: DataLocation, watermarks: Boolean = false) =
        GenCapabilities(
            textToImage = true,
            imageEdit = true,
            maxReferenceImages = refs,
            maskSupport = MaskSupport.PromptGuided,
            maxOutputPixels = 1536 * 1536,
            streamingPreviews = false,
            dataLocation = where,
            providerWatermarks = watermarks,
        )

    override suspend fun models(id: ProviderId, refresh: Boolean): Outcome<List<GenModel>> =
        Outcome.Success(listOf(modelFor(id)))

    override suspend fun testConnection(id: ProviderId): ProviderHealth = health(id)

    private fun health(id: ProviderId): ProviderHealth =
        ProviderHealth(
            state =
                when {
                    id == onDevice -> ProviderHealthState.Ok
                    offline -> ProviderHealthState.Offline
                    else -> ProviderHealthState.Ok
                },
            latencyMillis = null,
            detail = null,
            checkedAtMillis = now(),
        )

    override fun observeHealth(): Flow<Map<ProviderId, ProviderHealth>> = providers.map { list ->
        list.associate { it.id to health(it.id) }
    }

    override suspend fun plan(request: GenerationRequest): GenPlan {
        val cutouts = request.inputs.count { it is GenInput.GarmentCutout }
        val images = request.inputs.size
        val candidates =
            providers.value
                .filter { it.enabled }
                .sortedBy { it.order }
                .map { p ->
                    val model = modelFor(p.id)
                    val remote = p.format != ApiFormat.OnDevice
                    val blocked =
                        when {
                            !remote && !onDeviceAvailable -> "Unavailable on this device"
                            remote && offline -> "You're offline"
                            images > model.capabilities.maxReferenceImages ->
                                if (request.includesReference) "This model can't use a reference"
                                else "Pick a model that accepts several images"
                            else -> null
                        }
                    val cost = if (remote) model.pricePerImage else null
                    val host = p.baseUrl.substringAfter("://").substringBefore('/')
                    val key = "${p.id.value}:${request.includesReference}"
                    GenCandidate(
                        provider = p.id,
                        providerName = p.displayName,
                        model = model.id,
                        estimate =
                            GenEstimate(
                                costMin = cost,
                                costMax = cost,
                                secondsMin = if (remote) 15 else 150,
                                secondsMax = if (remote) 25 else 200,
                                bytesUploaded = if (remote) images * 180_000L else 0L,
                            ),
                        disclosure =
                            Disclosure(
                                providerName = p.displayName,
                                host = host,
                                cutoutCount = cutouts,
                                includesReference = request.includesReference,
                                hash = key,
                                needsConfirmation = remote && key !in confirmed,
                            ),
                        health = health(p.id),
                        blockedReason = blocked,
                        needsCostConfirmation =
                            cost != null && cost.micros * request.count > askAbove.micros,
                    )
                }
        return GenPlan(request, candidates)
    }

    override suspend fun confirmDisclosure(candidate: GenCandidate): Outcome<Unit> {
        confirmed += candidate.disclosure.hash
        return Outcome.Success(Unit)
    }

    override fun generate(plan: GenPlan, candidate: GenCandidate): Flow<GenEvent> = flow {
        generated += plan.request
        val custom = script
        if (custom != null) {
            emitAll(custom(plan, candidate))
            return@flow
        }
        if (candidate.disclosure.needsConfirmation && candidate.disclosure.hash !in confirmed) {
            emit(
                GenEvent.Failed(
                    app.luma.core.model.GenError.Unsupported("disclosure"),
                    retryable = false,
                )
            )
            return@flow
        }
        val ref = plan.request.inputs.filterIsInstance<GenInput.Reference>().firstOrNull()
        if (ref != null) references?.openForGeneration(ref.reference, ref.revision)
        emit(GenEvent.Queued(null))
        val total = candidate.estimate.bytesUploaded.coerceAtLeast(1)
        for (i in 1..4) {
            delay(stepMillis / 2)
            emit(GenEvent.Uploading(Progress(total * i / 4, total)))
        }
        for (i in 1..8) {
            delay(stepMillis)
            emit(GenEvent.Working(i / 10f, if (i > 4) "Still working" else null))
        }
        val n = ids.incrementAndGet()
        val key = RenderKey("render/$n")
        val result =
            GenerationResult(
                renderKey = key,
                imageKey = "render/$n.png",
                widthPx = 1024,
                heightPx = 1024,
                record =
                    GenerationRecord(
                        renderKey = key,
                        providerName = candidate.providerName,
                        model = candidate.model.value,
                        feature = plan.request.feature,
                        createdAtMillis = now(),
                        sourceItems =
                            plan.request.inputs.filterIsInstance<GenInput.GarmentCutout>().map {
                                it.item
                            },
                        referenceRevision = ref?.revision,
                        costMicrosUsd = candidate.estimate.costMax?.micros,
                        providerSignalsFound = candidate.provider == openRouter,
                    ),
            )
        results.update { it + (key to result) }
        onResult(result, plan.request)
        emit(GenEvent.Done(result))
    }

    override suspend fun saveToLibrary(render: RenderKey): Outcome<MediaId> =
        if (results.value.containsKey(render))
            Outcome.Success(MediaId(9_000 + ids.incrementAndGet()))
        else Outcome.Failure(LumaError.NotFound)

    override suspend fun deleteRender(render: RenderKey): Outcome<Unit> {
        results.update { it - render }
        return Outcome.Success(Unit)
    }
}
