package app.luma.core.generation_remote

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
import app.luma.core.model.Progress
import java.util.Base64
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Gemini API native (section 1.1, DG5): `POST {base}/models/{model}:generateContent` with up to 14
 * inline image parts plus the text prompt; `GET {base}/models` for discovery. Key in the
 * `x-goog-api-key` header (never in the URL). Output carries SynthID: recorded, never stripped.
 *
 * Reference limits (section 2.5 static table): Flash image models 14 in total (10 objects + 5
 * characters, capped at 14); Pro image models 9 (6 objects + 3 style). TODO(verify at build time).
 */
internal class GeminiNativeImages(private val http: RemoteHttp) : ImageApiAdapter {

    override suspend fun listModels(endpoint: RemoteEndpoint): RemoteResult<List<GenModel>> {
        val url =
            Wire.url(endpoint, "models")
                ?.newBuilder()
                ?.addQueryParameter("pageSize", "1000")
                ?.build() ?: return invalid()
        val request = auth(Request.Builder().url(url).get(), endpoint).build()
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
                    root["models"].arr().orEmpty().mapNotNull { e ->
                        val m = e.obj() ?: return@mapNotNull null
                        val id = m["name"].str()?.removePrefix("models/") ?: return@mapNotNull null
                        val methods =
                            m["supportedGenerationMethods"].arr().orEmpty().mapNotNull { it.str() }
                        if ("generateContent" !in methods || !isImageModel(id))
                            return@mapNotNull null
                        val model = ModelId(id)
                        GenModel(
                            id = model,
                            displayName = m["displayName"].str() ?: id,
                            capabilities =
                                capabilities(endpoint, model, null, CapabilityOverrides()),
                            pricePerImage = null,
                        )
                    }
                RemoteResult.Ok(models)
            }
        }
    }

    override fun capabilities(
        endpoint: RemoteEndpoint,
        model: ModelId,
        discovered: GenModel?,
        overrides: CapabilityOverrides,
    ): GenCapabilities {
        val image = isImageModel(model.value)
        return GenCapabilities(
            textToImage = image,
            imageEdit = image,
            maxReferenceImages =
                if (!image) 0 else if ("pro" in model.value.lowercase()) PRO_MAX else FLASH_MAX,
            maskSupport = MaskSupport.None,
            maxOutputPixels = 4096 * 4096,
            streamingPreviews = false,
            dataLocation = Wire.dataLocation(endpoint),
            providerWatermarks = true,
        )
    }

    override suspend fun generate(
        endpoint: RemoteEndpoint,
        model: ModelId,
        call: RemoteGenCall,
        images: List<SanitizedImage>,
        onUpload: (Progress) -> Unit,
    ): RemoteResult<RemoteImage> {
        if (images.size > MAX_PARTS) {
            return RemoteResult.Err(
                GenError.Unsupported("Gemini takes at most $MAX_PARTS images"),
                false,
            )
        }
        val body = buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        for (img in images) {
                            addJsonObject {
                                putJsonObject("inlineData") {
                                    put("mimeType", img.mimeType)
                                    put("data", Base64.getEncoder().encodeToString(img.bytes))
                                }
                            }
                        }
                        addJsonObject { put("text", call.prompt) }
                    }
                }
            }
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") {
                    add(JsonPrimitive("TEXT"))
                    add(JsonPrimitive("IMAGE"))
                }
                putJsonObject("imageConfig") {
                    put("aspectRatio", Wire.aspectRatio(call.size.widthPx, call.size.heightPx))
                }
                val seed = call.seed
                if (seed != null) put("seed", seed)
            }
        }
        val url = Wire.url(endpoint, "models/${model.value}:generateContent") ?: return invalid()
        val counting = CountingRequestBody(body.toString().toRequestBody(JSON), onUpload)
        val request = auth(Request.Builder().url(url).post(counting), endpoint).build()
        return when (val r = http.exchange(endpoint, request, LABEL, counting, READ_SECONDS)) {
            is RemoteResult.Err -> r
            is RemoteResult.Ok -> parse(r.value)
        }
    }

    private fun parse(reply: HttpReply): RemoteResult<RemoteImage> {
        val root =
            Wire.parse(reply.text())
                ?: return RemoteResult.Err(GenError.BadResponse("Unreadable answer"), true)
        root["promptFeedback"].obj()?.get("blockReason").str()?.let {
            return RemoteResult.Err(GenError.ContentRefused(LABEL), true)
        }
        val candidate =
            root["candidates"].arr()?.firstOrNull().obj()
                ?: return RemoteResult.Err(
                    GenError.BadResponse("The provider returned no image"),
                    true,
                )
        val parts = candidate["content"].obj()?.get("parts").arr().orEmpty()
        for (p in parts) {
            val inline =
                p.obj()?.let { it["inlineData"].obj() ?: it["inline_data"].obj() } ?: continue
            val data = inline["data"].str() ?: continue
            val bytes = RemoteHttp.decodeImage(data) ?: continue
            return Wire.image(bytes, null, documentedWatermark = true)
        }
        val finish = candidate["finishReason"].str()
        return if (finish != null && finish in REFUSAL_FINISH) {
            RemoteResult.Err(GenError.ContentRefused(LABEL), true)
        } else {
            RemoteResult.Err(GenError.BadResponse("The provider returned no image"), true)
        }
    }

    private fun auth(builder: Request.Builder, endpoint: RemoteEndpoint): Request.Builder {
        endpoint.apiKey?.let { builder.header("x-goog-api-key", it.reveal()) }
        return builder
    }

    private fun invalid(): RemoteResult.Err =
        RemoteResult.Err(GenError.Unsupported("This address isn't valid"), false)

    companion object {
        private const val LABEL = "Gemini"
        const val MAX_PARTS = 14
        const val FLASH_MAX = 14
        const val PRO_MAX = 9
        private const val READ_SECONDS = 180L
        private val JSON = "application/json".toMediaType()
        private val REFUSAL_FINISH =
            setOf(
                "SAFETY",
                "PROHIBITED_CONTENT",
                "IMAGE_SAFETY",
                "BLOCKLIST",
                "SPII",
                "IMAGE_PROHIBITED_CONTENT",
            )

        fun isImageModel(id: String): Boolean =
            "image" in id.lowercase() || "nano-banana" in id.lowercase()
    }
}
