package app.luma.core.data.generation

import app.luma.core.model.ApiFormat
import app.luma.core.model.CutoutRef
import app.luma.core.model.DataLocation
import app.luma.core.model.GenCapabilities
import app.luma.core.model.GenFeature
import app.luma.core.model.GenInput
import app.luma.core.model.GenModel
import app.luma.core.model.GenSize
import app.luma.core.model.GenerationRequest
import app.luma.core.model.MaskSupport
import app.luma.core.model.MediaId
import app.luma.core.model.ModelId
import app.luma.core.model.Money
import app.luma.core.model.NetworkClass
import app.luma.core.model.NormBox
import app.luma.core.model.OutfitId
import app.luma.core.model.ProviderConfig
import app.luma.core.model.ProviderId
import app.luma.core.model.ProviderLimits
import app.luma.core.model.ReferencePhotoId
import app.luma.core.model.SecretRef
import app.luma.core.model.WardrobeItemId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** JSON mapping of [GenerationState]. Domain types stay free of serialization annotations. */
internal object GenerationStateCodec {
    private val json = Json {
        ignoreUnknownKeys = true
    }

    fun decode(text: String?): GenerationState {
        if (text.isNullOrEmpty()) return GenerationState()
        val doc = runCatching { json.decodeFromString(StateDoc.serializer(), text) }.getOrNull()
        return doc?.toDomain() ?: GenerationState()
    }

    fun encode(state: GenerationState): String =
        json.encodeToString(StateDoc.serializer(), state.toDoc())

    fun encodeRequest(request: GenerationRequest): String =
        json.encodeToString(RequestDto.serializer(), request.toDto())

    fun decodeRequest(text: String): GenerationRequest? = runCatching {
        json.decodeFromString(RequestDto.serializer(), text).toDomain()
    }
        .getOrNull()

    // --- documents ---

    @Serializable
    data class StateDoc(
        val providers: List<ProviderDto> = emptyList(),
        val disclosures: Map<String, List<String>> = emptyMap(),
        val models: Map<String, ModelsDto> = emptyMap(),
        val probes: Map<String, String> = emptyMap(),
        val spend: Map<String, Map<String, Long>> = emptyMap(),
        val queue: List<QueuedDto> = emptyList(),
    )

    @Serializable
    data class ProviderDto(
        val id: String,
        val format: String,
        val displayName: String,
        val baseUrl: String,
        val defaultModel: String? = null,
        val enabled: Boolean = true,
        val network: String,
        val monthlyCapMicros: Long? = null,
        val perJobCapMicros: Long? = null,
        val maxConcurrency: Int = 1,
        val keyRef: String? = null,
        val order: Int = 0,
    )

    @Serializable data class ModelsDto(val fetchedAt: Long, val models: List<ModelDto>)

    @Serializable
    data class ModelDto(
        val id: String,
        val name: String,
        val textToImage: Boolean,
        val imageEdit: Boolean,
        val maxRefs: Int,
        val mask: String,
        val maxPixels: Int,
        val streaming: Boolean,
        val location: String,
        val watermarks: Boolean,
        val priceMicros: Long? = null,
    )

    @Serializable
    data class InputDto(
        val kind: String,
        val itemId: Long = 0,
        val cutoutKey: String = "",
        val cutoutRevision: Long = 0,
        val cutoutW: Int = 0,
        val cutoutH: Int = 0,
        val sourceMediaId: Long = 0,
        val box: List<Float> = emptyList(),
        val referenceId: Long = 0,
        val revision: Long = 0,
    )

    @Serializable
    data class RequestDto(
        val feature: String,
        val prompt: String,
        val inputs: List<InputDto>,
        val w: Int,
        val h: Int,
        val count: Int = 1,
        val seed: Long? = null,
        val outfitId: Long? = null,
    )

    @Serializable
    data class QueuedDto(
        val id: String,
        val request: RequestDto,
        val provider: String,
        val model: String,
        val disclosureHash: String,
        val estimateMaxMicros: Long? = null,
        val createdAt: Long,
        val state: String,
        val attempts: Int = 0,
    )

    // --- mapping ---

    private fun StateDoc.toDomain(): GenerationState =
        GenerationState(
            providers = providers.mapNotNull { it.toDomain() }.sortedBy { it.order },
            disclosures = disclosures.entries.associate { ProviderId(it.key) to it.value.toSet() },
            models =
                models.entries.associate { (k, v) ->
                    ProviderId(k) to
                        CachedModels(v.fetchedAt, v.models.mapNotNull { it.toDomain() })
                },
            probes =
                probes.entries
                    .mapNotNull { (k, v) -> enumOrNull<MultiReferenceSupport>(v)?.let { k to it } }
                    .toMap(),
            spend =
                spend.entries.associate { (month, m) ->
                    month to m.entries.associate { ProviderId(it.key) to it.value }
                },
            queue = queue.mapNotNull { it.toDomain() },
        )

    private fun GenerationState.toDoc(): StateDoc =
        StateDoc(
            providers = providers.map { it.toDto() },
            disclosures = disclosures.entries.associate { it.key.value to it.value.sorted() },
            models =
                models.entries.associate { (k, v) ->
                    k.value to ModelsDto(v.fetchedAtMillis, v.models.map { it.toDto() })
                },
            probes = probes.mapValues { it.value.name },
            spend =
                spend.entries.associate { (month, m) ->
                    month to m.entries.associate { it.key.value to it.value }
                },
            queue = queue.map { it.toDto() },
        )

    private fun ProviderDto.toDomain(): ProviderConfig? {
        val f = enumOrNull<ApiFormat>(format) ?: return null
        val n = enumOrNull<NetworkClass>(network) ?: return null
        return ProviderConfig(
            id = ProviderId(id),
            format = f,
            displayName = displayName,
            baseUrl = baseUrl,
            defaultModel = defaultModel?.let(::ModelId),
            enabled = enabled,
            network = n,
            limits =
                ProviderLimits(
                    monthlyCap = monthlyCapMicros?.let { Money(it) },
                    perJobCap = perJobCapMicros?.let { Money(it) },
                    maxConcurrency = maxConcurrency.coerceIn(1, 4),
                ),
            keyRef = keyRef?.let(::SecretRef),
            order = order,
        )
    }

    private fun ProviderConfig.toDto(): ProviderDto =
        ProviderDto(
            id = id.value,
            format = format.name,
            displayName = displayName,
            baseUrl = baseUrl,
            defaultModel = defaultModel?.value,
            enabled = enabled,
            network = network.name,
            monthlyCapMicros = limits.monthlyCap?.micros,
            perJobCapMicros = limits.perJobCap?.micros,
            maxConcurrency = limits.maxConcurrency,
            keyRef = keyRef?.value,
            order = order,
        )

    private fun ModelDto.toDomain(): GenModel? {
        val m = enumOrNull<MaskSupport>(mask) ?: return null
        val loc = enumOrNull<DataLocation>(location) ?: return null
        return GenModel(
            id = ModelId(id),
            displayName = name,
            capabilities =
                GenCapabilities(
                    textToImage = textToImage,
                    imageEdit = imageEdit,
                    maxReferenceImages = maxRefs,
                    maskSupport = m,
                    maxOutputPixels = maxPixels,
                    streamingPreviews = streaming,
                    dataLocation = loc,
                    providerWatermarks = watermarks,
                ),
            pricePerImage = priceMicros?.let { Money(it) },
        )
    }

    private fun GenModel.toDto(): ModelDto =
        ModelDto(
            id = id.value,
            name = displayName,
            textToImage = capabilities.textToImage,
            imageEdit = capabilities.imageEdit,
            maxRefs = capabilities.maxReferenceImages,
            mask = capabilities.maskSupport.name,
            maxPixels = capabilities.maxOutputPixels,
            streaming = capabilities.streamingPreviews,
            location = capabilities.dataLocation.name,
            watermarks = capabilities.providerWatermarks,
            priceMicros = pricePerImage?.micros,
        )

    private fun GenerationRequest.toDto(): RequestDto =
        RequestDto(
            feature = feature.name,
            prompt = prompt,
            inputs =
                inputs.map { input ->
                    when (input) {
                        is GenInput.GarmentCutout ->
                            InputDto(
                                kind = "g",
                                itemId = input.item.value,
                                cutoutKey = input.cutout.key,
                                cutoutRevision = input.cutout.revision,
                                cutoutW = input.cutout.widthPx,
                                cutoutH = input.cutout.heightPx,
                                sourceMediaId = input.cutout.sourceMediaId.value,
                                box =
                                    with(input.cutout.sourceBox) {
                                        listOf(left, top, right, bottom)
                                    },
                            )
                        is GenInput.Reference ->
                            InputDto(
                                kind = "r",
                                referenceId = input.reference.value,
                                revision = input.revision,
                            )
                    }
                },
            w = size.widthPx,
            h = size.heightPx,
            count = count,
            seed = seed,
            outfitId = outfitId?.value,
        )

    private fun RequestDto.toDomain(): GenerationRequest? {
        val f = enumOrNull<GenFeature>(feature) ?: return null
        return GenerationRequest(
            feature = f,
            prompt = prompt,
            inputs =
                inputs.mapNotNull { d ->
                    when (d.kind) {
                        "g" ->
                            GenInput.GarmentCutout(
                                item = WardrobeItemId(d.itemId),
                                cutout =
                                    CutoutRef(
                                        key = d.cutoutKey,
                                        revision = d.cutoutRevision,
                                        widthPx = d.cutoutW,
                                        heightPx = d.cutoutH,
                                        sourceMediaId = MediaId(d.sourceMediaId),
                                        sourceBox =
                                            if (d.box.size == 4)
                                                NormBox(d.box[0], d.box[1], d.box[2], d.box[3])
                                            else NormBox.Full,
                                    ),
                            )
                        "r" -> GenInput.Reference(ReferencePhotoId(d.referenceId), d.revision)
                        else -> null
                    }
                },
            size = GenSize(w, h),
            count = count,
            seed = seed,
            outfitId = outfitId?.let(::OutfitId),
        )
    }

    private fun QueuedGeneration.toDto(): QueuedDto =
        QueuedDto(
            id = id,
            request = request.toDto(),
            provider = provider.value,
            model = model.value,
            disclosureHash = confirmedDisclosureHash,
            estimateMaxMicros = confirmedEstimateMaxMicros,
            createdAt = createdAtMillis,
            state = state.name,
            attempts = attempts,
        )

    private fun QueuedDto.toDomain(): QueuedGeneration? {
        val req = request.toDomain() ?: return null
        return QueuedGeneration(
            id = id,
            request = req,
            provider = ProviderId(provider),
            model = ModelId(model),
            confirmedDisclosureHash = disclosureHash,
            confirmedEstimateMaxMicros = estimateMaxMicros,
            createdAtMillis = createdAt,
            state = enumOrNull<QueueState>(state) ?: QueueState.Waiting,
            attempts = attempts,
        )
    }

    private inline fun <reified E : Enum<E>> enumOrNull(name: String): E? =
        enumValues<E>().firstOrNull { it.name == name }
}
