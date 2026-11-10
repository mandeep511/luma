package app.luma.core.generation_remote

import app.luma.core.data.generation.CapabilityOverrides
import app.luma.core.data.generation.MultiReferenceSupport
import app.luma.core.data.generation.RemoteEndpoint
import app.luma.core.data.generation.RemoteGenCall
import app.luma.core.data.generation.RemoteImage
import app.luma.core.data.generation.RemoteResult
import app.luma.core.data.generation.UrlParts
import app.luma.core.model.GenCapabilities
import app.luma.core.model.GenError
import app.luma.core.model.GenModel
import app.luma.core.model.MaskSupport
import app.luma.core.model.ModelId
import app.luma.core.model.Progress
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenAI Images API shape (section 1.1): `POST {base}/images/generations` (JSON, text->image) and
 * `POST {base}/images/edits` (multipart/form-data with repeated `image[]` parts, multi-reference).
 * Works for OpenAI itself and any server that speaks this shape (LocalAI, vLLM-Omni, shims).
 *
 * Dialect handling: `response_format` is never sent (GPT Image rejects it); `b64_json` is
 * preferred, `url` results are downloaded under the same host rules; `Authorization` is optional on
 * LAN. Custom servers never get assumed multi-reference support: user toggles or the probe decide.
 */
internal class OpenAiCompatibleImages(private val http: RemoteHttp) : ImageApiAdapter {

    override suspend fun listModels(endpoint: RemoteEndpoint): RemoteResult<List<GenModel>> {
        val url = Wire.url(endpoint, "models") ?: return invalidAddress()
        val request = Wire.bearer(Request.Builder().url(url).get(), endpoint).build()
        return when (val r = http.exchange(endpoint, request, LABEL)) {
            is RemoteResult.Err -> r
            is RemoteResult.Ok -> {
                val root =
                    Wire.parse(r.value.text())
                        ?: return RemoteResult.Err(
                            GenError.BadResponse("Unreadable model list"),
                            false,
                        )
                val official = isOfficial(endpoint)
                val models =
                    root["data"].arr().orEmpty().mapNotNull { m ->
                        val id = m.obj()?.get("id").str() ?: return@mapNotNull null
                        if (official && !isOpenAiImageModel(id)) return@mapNotNull null
                        val model = ModelId(id)
                        GenModel(
                            model,
                            id,
                            capabilities(endpoint, model, null, CapabilityOverrides()),
                            null,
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
        val location = Wire.dataLocation(endpoint)
        if (isOfficial(endpoint)) {
            val id = model.value.lowercase()
            return when {
                id.startsWith("gpt-image") ->
                    GenCapabilities(
                        textToImage = true,
                        imageEdit = true,
                        // Docs show several `image[]` parts without a hard maximum. TODO(verify at
                        // build time).
                        maxReferenceImages = OPENAI_MAX_REFERENCES,
                        maskSupport = MaskSupport.PromptGuided,
                        maxOutputPixels = 8_294_400,
                        streamingPreviews = false,
                        dataLocation = location,
                        providerWatermarks = false,
                    )
                id == "dall-e-2" ->
                    GenCapabilities(
                        true,
                        true,
                        1,
                        MaskSupport.PromptGuided,
                        1024 * 1024,
                        false,
                        location,
                        false,
                    )
                else ->
                    GenCapabilities(
                        true,
                        false,
                        0,
                        MaskSupport.None,
                        1024 * 1792,
                        false,
                        location,
                        false,
                    )
            }
        }
        // Custom server: probe-and-remember plus the user's toggles (section 2.5).
        val probed = overrides.probed
        val edits =
            overrides.editsDeclared ||
                probed == MultiReferenceSupport.Works ||
                probed == MultiReferenceSupport.Ignored
        val maxRefs =
            when {
                !edits -> 0
                probed == MultiReferenceSupport.Works -> CUSTOM_MULTI_REFERENCES
                probed == MultiReferenceSupport.Ignored ||
                    probed == MultiReferenceSupport.NotSupported -> 1
                overrides.severalDeclared -> CUSTOM_MULTI_REFERENCES
                else -> 1
            }
        return GenCapabilities(
            textToImage = true,
            imageEdit = edits,
            maxReferenceImages = maxRefs,
            maskSupport = if (edits) MaskSupport.PromptGuided else MaskSupport.None,
            maxOutputPixels = 2048 * 2048,
            streamingPreviews = false,
            dataLocation = location,
            providerWatermarks = false,
        )
    }

    override suspend fun generate(
        endpoint: RemoteEndpoint,
        model: ModelId,
        call: RemoteGenCall,
        images: List<SanitizedImage>,
        onUpload: (Progress) -> Unit,
    ): RemoteResult<RemoteImage> {
        val size = Wire.sizeString(call.size.widthPx, call.size.heightPx)
        val body =
            if (images.isEmpty()) {
                val jsonBody = buildJsonObject {
                    put("model", model.value)
                    put("prompt", call.prompt)
                    put("n", call.count.coerceIn(1, 4))
                    put("size", size)
                }
                jsonBody.toString().toRequestBody(JSON)
            } else {
                val multipart =
                    MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart("model", model.value)
                        .addFormDataPart("prompt", call.prompt)
                        .addFormDataPart("n", call.count.coerceIn(1, 4).toString())
                        .addFormDataPart("size", size)
                images.forEachIndexed { i, img ->
                    // Neutral file names: never the user's file names (section 3.4).
                    multipart.addFormDataPart(
                        "image[]",
                        "image_${i + 1}.${if (img.mimeType == "image/png") "png" else "jpg"}",
                        img.bytes.toRequestBody(img.mimeType.toMediaType()),
                    )
                }
                multipart.build()
            }
        val path = if (images.isEmpty()) "images/generations" else "images/edits"
        val url = Wire.url(endpoint, path) ?: return invalidAddress()
        val counting = CountingRequestBody(body, onUpload)
        val request = Wire.bearer(Request.Builder().url(url).post(counting), endpoint).build()
        return when (val r = http.exchange(endpoint, request, LABEL, counting, READ_SECONDS)) {
            is RemoteResult.Err -> r
            is RemoteResult.Ok -> parseImage(endpoint, r.value)
        }
    }

    private suspend fun parseImage(
        endpoint: RemoteEndpoint,
        reply: HttpReply,
    ): RemoteResult<RemoteImage> {
        val root =
            Wire.parse(reply.text())
                ?: return RemoteResult.Err(GenError.BadResponse("Unreadable answer"), true)
        val first =
            root["data"].arr()?.firstOrNull().obj()
                ?: return RemoteResult.Err(
                    GenError.BadResponse("The provider returned no image"),
                    true,
                )
        first["b64_json"].str()?.let { b64 ->
            val bytes =
                RemoteHttp.decodeImage(b64)
                    ?: return RemoteResult.Err(
                        GenError.BadResponse("The provider returned no usable image"),
                        true,
                    )
            return Wire.image(bytes, null, documentedWatermark = false)
        }
        val link =
            first["url"].str()
                ?: return RemoteResult.Err(
                    GenError.BadResponse("The provider returned no image"),
                    true,
                )
        if (link.startsWith("data:")) {
            val bytes =
                RemoteHttp.decodeImage(link)
                    ?: return RemoteResult.Err(
                        GenError.BadResponse("The provider returned no usable image"),
                        true,
                    )
            return Wire.image(bytes, null, documentedWatermark = false)
        }
        return when (val d = http.download(http.clientFor(endpoint), endpoint, link)) {
            is HttpOutcome.Failure -> RemoteResult.Err(d.error, true)
            is HttpOutcome.Reply ->
                if (d.reply.isSuccessful)
                    Wire.image(d.reply.body, null, documentedWatermark = false)
                else RemoteResult.Err(GenError.BadResponse("Couldn't fetch the result"), true)
        }
    }

    private fun invalidAddress(): RemoteResult.Err =
        RemoteResult.Err(GenError.Unsupported("This address isn't valid"), false)

    companion object {
        private const val LABEL = "OpenAI-compatible server"
        private val JSON = "application/json".toMediaType()
        private const val READ_SECONDS = 180L
        const val OPENAI_MAX_REFERENCES = 10
        /** Assumed only after the probe or the user's "Accepts several images" toggle. */
        const val CUSTOM_MULTI_REFERENCES = 4

        fun isOfficial(endpoint: RemoteEndpoint): Boolean =
            UrlParts.parse(endpoint.baseUrl)?.host == "api.openai.com"

        fun isOpenAiImageModel(id: String): Boolean {
            val l = id.lowercase()
            return l.startsWith("gpt-image") || l.startsWith("dall-e") || "image" in l
        }
    }
}
