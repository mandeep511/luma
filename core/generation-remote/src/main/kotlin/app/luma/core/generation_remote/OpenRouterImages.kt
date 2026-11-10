package app.luma.core.generation_remote

import app.luma.core.data.generation.AccountInfo
import app.luma.core.data.generation.CapabilityOverrides
import app.luma.core.data.generation.RemoteEndpoint
import app.luma.core.data.generation.RemoteGenCall
import app.luma.core.data.generation.RemoteImage
import app.luma.core.data.generation.RemoteResult
import app.luma.core.model.GenCapabilities
import app.luma.core.model.GenError
import app.luma.core.model.GenModel
import app.luma.core.model.MaskSupport
import app.luma.core.model.ModelId
import app.luma.core.model.Money
import app.luma.core.model.Progress
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenRouter Images API (section 1.1): `POST {base}/images` (JSON, references as base64 data URLs
 * in `input_references`), `GET {base}/images/models` (`supported_parameters` is authoritative for
 * multi-reference), `GET {base}/key` (balance). Failed generations are documented as not billed.
 *
 * Only parameters a model lists in `supported_parameters` are sent.
 *
 * TODO(verify at build time): exact `input_references` element shape (string vs object) and the
 *   per-model reference limit field; per-provider caps via `/images/models/{slug}/endpoints`.
 */
internal class OpenRouterImages(private val http: RemoteHttp) : ImageApiAdapter {
    /** `supported_parameters` per model id from the last listing (process memory only). */
    private val supported = ConcurrentHashMap<String, Set<String>>()

    override suspend fun listModels(endpoint: RemoteEndpoint): RemoteResult<List<GenModel>> {
        val url = Wire.url(endpoint, "images/models") ?: return invalid()
        val request = headers(Request.Builder().url(url).get(), endpoint).build()
        return when (val r = http.exchange(endpoint, request, LABEL)) {
            is RemoteResult.Err -> r
            is RemoteResult.Ok -> {
                val root =
                    Wire.parse(r.value.text())
                        ?: return RemoteResult.Err(
                            GenError.BadResponse("Unreadable model list"),
                            false,
                        )
                val models =
                    root["data"].arr().orEmpty().mapNotNull { e ->
                        val m = e.obj() ?: return@mapNotNull null
                        val id = m["id"].str() ?: return@mapNotNull null
                        val params =
                            m["supported_parameters"]
                                .arr()
                                .orEmpty()
                                .mapNotNull { it.str() }
                                .toSet()
                        supported[id] = params
                        val maxRefs = maxReferences(m, params)
                        GenModel(
                            id = ModelId(id),
                            displayName = m["name"].str() ?: id,
                            capabilities = capabilitiesFor(endpoint, params, maxRefs),
                            pricePerImage = priceOf(m)?.let { Money(it) },
                        )
                    }
                RemoteResult.Ok(models)
            }
        }
    }

    override suspend fun account(endpoint: RemoteEndpoint): RemoteResult<AccountInfo?> {
        val url = Wire.url(endpoint, "key") ?: return invalid()
        val request = headers(Request.Builder().url(url).get(), endpoint).build()
        return when (val r = http.exchange(endpoint, request, LABEL)) {
            is RemoteResult.Err -> r
            is RemoteResult.Ok -> {
                val data =
                    Wire.parse(r.value.text())?.get("data").obj() ?: return RemoteResult.Ok(null)
                RemoteResult.Ok(
                    AccountInfo(
                        remainingMicrosUsd = Wire.usdToMicros(data["limit_remaining"].num()),
                        limitMicrosUsd = Wire.usdToMicros(data["limit"].num()),
                    )
                )
            }
        }
    }

    override fun capabilities(
        endpoint: RemoteEndpoint,
        model: ModelId,
        discovered: GenModel?,
        overrides: CapabilityOverrides,
    ): GenCapabilities {
        discovered?.let {
            return it.capabilities
        }
        val params = supported[model.value] ?: return capabilitiesFor(endpoint, emptySet(), 0)
        return capabilitiesFor(
            endpoint,
            params,
            if (INPUT_REFERENCES in params) DEFAULT_MAX_REFERENCES else 0,
        )
    }

    private fun capabilitiesFor(endpoint: RemoteEndpoint, params: Set<String>, maxRefs: Int) =
        GenCapabilities(
            textToImage = true,
            imageEdit = INPUT_REFERENCES in params,
            maxReferenceImages = if (INPUT_REFERENCES in params) maxRefs else 0,
            maskSupport =
                if (INPUT_REFERENCES in params) MaskSupport.PromptGuided else MaskSupport.None,
            maxOutputPixels = 4096 * 4096,
            streamingPreviews = false,
            dataLocation = Wire.dataLocation(endpoint),
            providerWatermarks = false,
        )

    override suspend fun generate(
        endpoint: RemoteEndpoint,
        model: ModelId,
        call: RemoteGenCall,
        images: List<SanitizedImage>,
        onUpload: (Progress) -> Unit,
    ): RemoteResult<RemoteImage> {
        val params = supported[model.value].orEmpty()
        val body = buildJsonObject {
            put("model", model.value)
            put("prompt", call.prompt)
            put("n", call.count.coerceIn(1, 4))
            if (images.isNotEmpty()) {
                putJsonArray(INPUT_REFERENCES) {
                    for (img in images) {
                        add(
                            JsonPrimitive(
                                "data:${img.mimeType};base64," +
                                    Base64.getEncoder().encodeToString(img.bytes)
                            )
                        )
                    }
                }
            }
            if ("aspect_ratio" in params)
                put("aspect_ratio", Wire.aspectRatio(call.size.widthPx, call.size.heightPx))
            if ("size" in params)
                put("size", Wire.sizeString(call.size.widthPx, call.size.heightPx))
            if ("seed" in params && call.seed != null) put("seed", call.seed)
        }
        val url = Wire.url(endpoint, "images") ?: return invalid()
        val counting = CountingRequestBody(body.toString().toRequestBody(JSON), onUpload)
        val request = headers(Request.Builder().url(url).post(counting), endpoint).build()
        return when (val r = http.exchange(endpoint, request, LABEL, counting, READ_SECONDS)) {
            is RemoteResult.Err -> r
            is RemoteResult.Ok -> parse(r.value)
        }
    }

    private fun parse(reply: HttpReply): RemoteResult<RemoteImage> {
        val root =
            Wire.parse(reply.text())
                ?: return RemoteResult.Err(GenError.BadResponse("Unreadable answer"), true)
        val first =
            root["data"].arr()?.firstOrNull().obj()
                ?: return RemoteResult.Err(
                    GenError.BadResponse("The provider returned no image"),
                    true,
                )
        val b64 =
            first["b64_json"].str()
                ?: return RemoteResult.Err(
                    GenError.BadResponse("The provider returned no image"),
                    true,
                )
        val bytes =
            RemoteHttp.decodeImage(b64)
                ?: return RemoteResult.Err(
                    GenError.BadResponse("The provider returned no usable image"),
                    true,
                )
        val cost = Wire.usdToMicros(root["usage"].obj()?.get("cost").num())
        return Wire.image(bytes, cost, documentedWatermark = false)
    }

    private fun headers(builder: Request.Builder, endpoint: RemoteEndpoint): Request.Builder =
        Wire.bearer(builder, endpoint).header("X-Title", "Gallery")

    private fun maxReferences(m: JsonObject, params: Set<String>): Int {
        if (INPUT_REFERENCES !in params) return 0
        val declared =
            m["max_input_references"].long()
                ?: m["input_references_max"].long()
                ?: m["architecture"].obj()?.get("max_input_images").long()
        return declared?.toInt()?.coerceIn(1, 16) ?: DEFAULT_MAX_REFERENCES
    }

    /** Price per output image in micro-USD from `pricing` (string or number fields). */
    private fun priceOf(m: JsonObject): Long? {
        val pricing = m["pricing"].obj() ?: return null
        val usd =
            pricing["image_output"].num() ?: pricing["image"].num() ?: pricing["per_image"].num()
        return Wire.usdToMicros(usd)
    }

    private fun invalid(): RemoteResult.Err =
        RemoteResult.Err(GenError.Unsupported("This address isn't valid"), false)

    companion object {
        private const val LABEL = "OpenRouter"
        private const val INPUT_REFERENCES = "input_references"
        /** When a model supports references but declares no count. TODO(verify at build time). */
        const val DEFAULT_MAX_REFERENCES = 4
        private const val READ_SECONDS = 180L
        private val JSON = "application/json".toMediaType()
    }
}
