package app.luma.core.data.generation

import app.luma.core.model.ApiFormat
import app.luma.core.model.GenCapabilities
import app.luma.core.model.GenError
import app.luma.core.model.GenFeature
import app.luma.core.model.GenModel
import app.luma.core.model.GenSize
import app.luma.core.model.InputRole
import app.luma.core.model.ModelId
import app.luma.core.model.NetworkClass
import app.luma.core.model.Progress
import app.luma.core.model.ProviderHealth
import app.luma.core.model.ProviderId

/**
 * The network boundary (docs/architecture/generation-providers.md DG1, section 3.3). Implemented
 * only in `:core:generation-remote`, the single module that declares `INTERNET` and depends on an
 * HTTP client. `:core:data` owns policy (chain, spend, cache, queue, retries) and talks to
 * providers exclusively through this port, so no HTTP type ever crosses into `:core:data`.
 *
 * Every image handed to [generate] is sanitized by the implementation right before encoding
 * (re-encoded at [RemoteGenCall.maxEdge], EXIF/XMP/IPTC/text chunks stripped). Callers pass the
 * app-private bytes as they are; the gateway is the last line before the wire.
 */
interface RemoteGenerationGateway {
    /** Discovered models for [endpoint] (`/models`, `/images/models`, Gemini `models`). Free. */
    suspend fun listModels(endpoint: RemoteEndpoint): RemoteResult<List<GenModel>>

    /**
     * "Test connection" (section 4.3): reachability, TLS, key, account. Free; never uploads any
     * image, never generates.
     */
    suspend fun testConnection(endpoint: RemoteEndpoint): ConnectionReport

    /**
     * Capabilities of [model] on [endpoint]. Pure (no I/O): uses [discovered] (from the last
     * [listModels]) and [overrides] (probe results and the user's "accepts several images" toggles
     * for custom servers). Never assumes multi-reference support.
     */
    fun capabilities(
        endpoint: RemoteEndpoint,
        model: ModelId,
        discovered: GenModel?,
        overrides: CapabilityOverrides,
    ): GenCapabilities

    /**
     * One generation attempt. No retries here: retry, fallback and spend decisions belong to
     * `:core:data` ([GenerationRetryPolicy]). Cancelling the caller cancels the HTTP call.
     * [onUpload] is throttled by the implementation to at most ~4 Hz plus a final call.
     */
    suspend fun generate(
        endpoint: RemoteEndpoint,
        model: ModelId,
        call: RemoteGenCall,
        onUpload: (Progress) -> Unit,
    ): RemoteResult<RemoteImage>

    /**
     * Optional paid probe (section 4.3 step 5): a tiny 256 px edit with two synthetic built-in
     * images (never user photos) to learn whether a custom server really uses several references.
     * The caller confirms the cost with the user before calling.
     */
    suspend fun probeMultiReference(
        endpoint: RemoteEndpoint,
        model: ModelId,
    ): RemoteResult<MultiReferenceSupport>
}

/** Everything the gateway needs to reach one provider. Built per request; never persisted. */
class RemoteEndpoint(
    val providerId: ProviderId,
    val format: ApiFormat,
    /**
     * `https://api.openai.com/v1`, `https://openrouter.ai/api/v1`, `http://192.168.1.20:8080/v1`.
     */
    val baseUrl: String,
    val network: NetworkClass,
    /** Null for keyless LAN/localhost servers. */
    val apiKey: Secret?,
    /**
     * The user confirmed "This is a server on my network, not encrypted" (DG2) for this provider.
     */
    val cleartextConfirmed: Boolean,
) {
    override fun toString(): String =
        "RemoteEndpoint(${providerId.value}, $format, network=$network, key=${if (apiKey != null) "set" else "none"})"
}

/**
 * An API key in memory, only while a request is built. [toString] is redacted so the key cannot
 * leak through logs, crash reports or string templates by accident.
 */
class Secret(private val value: String) {
    /** Raw value, for the Authorization header only. */
    fun reveal(): String = value

    override fun toString(): String = "Secret(redacted)"

    override fun equals(other: Any?): Boolean = other is Secret && other.value == value

    override fun hashCode(): Int = value.hashCode()
}

/** One image to upload: app-private bytes (cutout PNG or reference JPEG), not yet sanitized. */
class UploadImage(val bytes: ByteArray, val role: InputRole) {
    override fun toString(): String = "UploadImage($role, ${bytes.size} B)"
}

/** One generation attempt as sent to a provider. */
class RemoteGenCall(
    val feature: GenFeature,
    val prompt: String,
    /** Ordered: Person reference first (when included), then garment cutouts (section 2.8). */
    val images: List<UploadImage>,
    val size: GenSize,
    val count: Int,
    val seed: Long?,
    /** Long edge of every uploaded image after re-encoding (setting `gen.upload_size`). */
    val maxEdge: Int,
)

/** A returned image: provider bytes as returned (Gallery adds no mark and no metadata, DG7). */
class RemoteImage(
    val bytes: ByteArray,
    val mimeType: String,
    val widthPx: Int,
    val heightPx: Int,
    /** Actual cost when the provider reports it (OpenRouter `usage.cost`). */
    val costMicrosUsd: Long?,
    /** The provider documents an embedded watermark (Gemini SynthID); recorded, never stripped. */
    val providerSignals: Boolean?,
)

/** Account state from the provider (OpenRouter `GET /key`). Null fields are unknown/unlimited. */
data class AccountInfo(val remainingMicrosUsd: Long?, val limitMicrosUsd: Long?)

data class ConnectionReport(
    val health: ProviderHealth,
    /** Models when the listing succeeded, else null. */
    val models: List<GenModel>?,
    val account: AccountInfo?,
)

/** What a custom server proved or the user declared (section 2.5, "probe-and-remember"). */
data class CapabilityOverrides(
    /** User toggle "Supports editing with images" (`provider.<id>.edits`). */
    val editsDeclared: Boolean = false,
    /** User toggle "Accepts several images" (`provider.<id>.several`). */
    val severalDeclared: Boolean = false,
    /** Result of [RemoteGenerationGateway.probeMultiReference], when run. */
    val probed: MultiReferenceSupport? = null,
)

enum class MultiReferenceSupport {
    /** Both synthetic references appear in the result. */
    Works,
    /** An image came back but at least one reference was ignored. */
    Ignored,
    /** The server rejected several images. */
    NotSupported,
}

/**
 * Result of one gateway call. [Err.uploadCompleted] is true when the request body was fully sent
 * (the provider may have billed it): a read timeout after upload is never retried silently.
 */
sealed interface RemoteResult<out T> {
    data class Ok<out T>(val value: T) : RemoteResult<T>

    data class Err(val error: GenError, val uploadCompleted: Boolean) : RemoteResult<Nothing>
}
