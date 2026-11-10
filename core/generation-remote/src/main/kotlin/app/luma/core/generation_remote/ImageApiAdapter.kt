package app.luma.core.generation_remote

import app.luma.core.data.generation.AccountInfo
import app.luma.core.data.generation.CapabilityOverrides
import app.luma.core.data.generation.HostClassifier
import app.luma.core.data.generation.ImageHeaders
import app.luma.core.data.generation.RemoteEndpoint
import app.luma.core.data.generation.RemoteGenCall
import app.luma.core.data.generation.RemoteImage
import app.luma.core.data.generation.RemoteResult
import app.luma.core.data.generation.UrlParts
import app.luma.core.model.DataLocation
import app.luma.core.model.GenCapabilities
import app.luma.core.model.GenError
import app.luma.core.model.GenModel
import app.luma.core.model.ModelId
import app.luma.core.model.Progress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/** One wire format. Adapters hold no state that matters across process death. */
internal interface ImageApiAdapter {
    suspend fun listModels(endpoint: RemoteEndpoint): RemoteResult<List<GenModel>>

    /** Account balance where the API offers it (OpenRouter `/key`); else Ok(null). */
    suspend fun account(endpoint: RemoteEndpoint): RemoteResult<AccountInfo?> =
        RemoteResult.Ok(null)

    fun capabilities(
        endpoint: RemoteEndpoint,
        model: ModelId,
        discovered: GenModel?,
        overrides: CapabilityOverrides,
    ): GenCapabilities

    suspend fun generate(
        endpoint: RemoteEndpoint,
        model: ModelId,
        call: RemoteGenCall,
        images: List<SanitizedImage>,
        onUpload: (Progress) -> Unit,
    ): RemoteResult<RemoteImage>
}

/**
 * Executes [request] and returns the 2xx reply, or the classified error. Non-2xx statuses go
 * through [RemoteHttp.mapHttpError]; the error carries whether the upload had completed.
 */
internal suspend fun RemoteHttp.exchange(
    endpoint: RemoteEndpoint,
    request: Request,
    label: String,
    upload: CountingRequestBody? = null,
    readSeconds: Long = RemoteHttp.DEFAULT_READ_SECONDS,
): RemoteResult<HttpReply> =
    when (val out = execute(clientFor(endpoint, readSeconds), request, upload)) {
        is HttpOutcome.Failure -> RemoteResult.Err(out.error, out.uploadCompleted)
        is HttpOutcome.Reply ->
            if (out.reply.isSuccessful) RemoteResult.Ok(out.reply)
            else
                RemoteResult.Err(
                    RemoteHttp.mapHttpError(endpoint.format, label, out.reply),
                    out.uploadCompleted,
                )
    }

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject

internal fun JsonElement?.arr(): JsonArray? = this as? JsonArray

internal fun JsonElement?.str(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

/** Number or numeric string (OpenRouter prices are strings). */
internal fun JsonElement?.num(): Double? {
    val p = this as? JsonPrimitive ?: return null
    return p.doubleOrNull ?: p.contentOrNull?.toDoubleOrNull()
}

internal fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.longOrNull

/** Shared helpers for adapters. */
internal object Wire {
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun url(endpoint: RemoteEndpoint, path: String): HttpUrl? =
        (endpoint.baseUrl.trimEnd('/') + "/" + path.trimStart('/')).toHttpUrlOrNull()

    fun dataLocation(endpoint: RemoteEndpoint): DataLocation {
        val host = UrlParts.parse(endpoint.baseUrl)?.host ?: return DataLocation.ThirdPartyCloud
        return when (HostClassifier.classify(host)) {
            HostClassifier.HostClass.Localhost -> DataLocation.OnDevice
            HostClassifier.HostClass.Lan -> DataLocation.LocalNetwork
            HostClassifier.HostClass.Public -> DataLocation.ThirdPartyCloud
        }
    }

    fun bearer(builder: Request.Builder, endpoint: RemoteEndpoint): Request.Builder {
        endpoint.apiKey?.let { builder.header("Authorization", "Bearer " + it.reveal()) }
        return builder
    }

    fun parse(text: String): JsonObject? = runCatching {
        json.parseToJsonElement(text) as? JsonObject
    }
        .getOrNull()

    fun usdToMicros(usd: Double?): Long? =
        usd?.takeIf { it >= 0 && it.isFinite() }?.let { (it * 1_000_000).toLong() }

    /** Builds the returned image after validating magic bytes and size (untrusted input). */
    fun image(
        bytes: ByteArray,
        costMicros: Long?,
        documentedWatermark: Boolean,
    ): RemoteResult<RemoteImage> {
        if (!RemoteHttp.isSaneImage(bytes)) {
            return RemoteResult.Err(
                GenError.BadResponse("The provider returned no usable image"),
                true,
            )
        }
        val info = ImageHeaders.read(bytes)!!
        return RemoteResult.Ok(
            RemoteImage(
                bytes = bytes,
                mimeType = info.mimeType,
                widthPx = info.widthPx,
                heightPx = info.heightPx,
                costMicrosUsd = costMicros,
                providerSignals = documentedWatermark || RemoteHttp.containsC2pa(bytes),
            )
        )
    }

    /** Pixel sizes snapped to multiples of 16 (GPT Image rule; harmless elsewhere). */
    fun sizeString(widthPx: Int, heightPx: Int): String {
        fun snap(v: Int) = ((v.coerceIn(256, 4096) + 8) / 16) * 16
        return "${snap(widthPx)}x${snap(heightPx)}"
    }

    /** Nearest supported aspect ratio label (Gemini `imageConfig.aspectRatio`, OpenRouter). */
    fun aspectRatio(widthPx: Int, heightPx: Int): String {
        val target = widthPx.toDouble() / heightPx.coerceAtLeast(1)
        return RATIOS.minBy { (_, r) -> kotlin.math.abs(kotlin.math.ln(r / target)) }.first
    }

    private val RATIOS =
        listOf(
            "1:1" to 1.0,
            "2:3" to 2.0 / 3,
            "3:2" to 1.5,
            "3:4" to 0.75,
            "4:3" to 4.0 / 3,
            "4:5" to 0.8,
            "5:4" to 1.25,
            "9:16" to 9.0 / 16,
            "16:9" to 16.0 / 9,
            "21:9" to 21.0 / 9,
        )
}
