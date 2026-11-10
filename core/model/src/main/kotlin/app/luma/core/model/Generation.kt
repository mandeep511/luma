package app.luma.core.model

// Generation domain (docs/architecture/generation-providers.md §2). Pure value types; adapters
// and the router live behind `app.luma.core.data.api.GenerationService`.

@JvmInline public value class ProviderId(public val value: String)

@JvmInline public value class ModelId(public val value: String)

/** Opaque pointer into the secure key store. Never the key itself. */
@JvmInline public value class SecretRef(public val value: String)

/** Cache key of a generated render (`generated_render.cache_key`). */
@JvmInline public value class RenderKey(public val value: String)

/** Wire format of a provider. */
public enum class ApiFormat {
    /** OpenAI-compatible Images API (`/v1/images/generations`, `/v1/images/edits`). */
    OpenAiCompatible,
    /** OpenRouter chat-completions with image output. */
    OpenRouter,
    /** Gemini native `generateContent` with image parts. */
    Gemini,
    /** On-device generation (>= 12 GB devices, calibrated). */
    OnDevice,
}

public enum class NetworkClass {
    PublicHttps,
    LanHttp,
    Localhost,
}

public enum class GenFeature {
    OutfitPreview,
    /** Optional "on you" using the reference photo. */
    OutfitOnYou,
    GhostMannequin,
    FlatLay,
    StudioGarment,
}

public data class ProviderLimits(
    val monthlyCap: Money?,
    val perJobCap: Money?,
    val maxConcurrency: Int = 1,
)

public data class ProviderConfig(
    val id: ProviderId,
    val format: ApiFormat,
    val displayName: String,
    /** Base URL as a string (`https://api.openai.com/v1`); read-only for presets. */
    val baseUrl: String,
    val defaultModel: ModelId?,
    val enabled: Boolean,
    val network: NetworkClass,
    val limits: ProviderLimits,
    /** Null when no key is stored (or none is needed, e.g. localhost). */
    val keyRef: SecretRef?,
    /** Order in the global chain, ascending. */
    val order: Int,
)

public enum class MaskSupport {
    None,
    PromptGuided,
    Exact,
}

public enum class DataLocation {
    OnDevice,
    LocalNetwork,
    ThirdPartyCloud,
}

public data class GenCapabilities(
    val textToImage: Boolean,
    val imageEdit: Boolean,
    /** 0 = none, 1 = single, N = several references. */
    val maxReferenceImages: Int,
    val maskSupport: MaskSupport,
    val maxOutputPixels: Int,
    val streamingPreviews: Boolean,
    val dataLocation: DataLocation,
    /** The provider embeds its own watermark (e.g. SynthID); surfaced in the label. */
    val providerWatermarks: Boolean,
)

public data class GenModel(
    val id: ModelId,
    val displayName: String,
    val capabilities: GenCapabilities,
    /** Price per image when known. */
    val pricePerImage: Money?,
)

public enum class ProviderHealthState {
    Ok,
    AuthFailed,
    NoCredit,
    Offline,
    Degraded,
    Unverified,
}

public data class ProviderHealth(
    val state: ProviderHealthState,
    val latencyMillis: Long?,
    val detail: String?,
    val checkedAtMillis: Long,
)

public enum class InputRole {
    Garment,
    Person,
    Pose,
    Style,
    Base,
}

/** What gets uploaded. Original library photos are never an input. */
public sealed interface GenInput {
    public val role: InputRole

    /** A garment cutout (re-encoded, metadata stripped). */
    public data class GarmentCutout(val item: WardrobeItemId, val cutout: CutoutRef) : GenInput {
        override val role: InputRole
            get() = InputRole.Garment
    }

    /** The user's reference photo; only when the user included it in this request. */
    public data class Reference(val reference: ReferencePhotoId, val revision: Long) : GenInput {
        override val role: InputRole
            get() = InputRole.Person
    }
}

public data class GenSize(val widthPx: Int, val heightPx: Int)

public data class GenerationRequest(
    val feature: GenFeature,
    /** Built from templates; never captions of the user's photos. */
    val prompt: String,
    /** Ordered inputs. */
    val inputs: List<GenInput>,
    val size: GenSize,
    val count: Int = 1,
    val seed: Long? = null,
    /** The outfit this request previews, for linking the result. */
    val outfitId: OutfitId? = null,
) {
    public val includesReference: Boolean
        get() = inputs.any { it is GenInput.Reference }
}

public data class GenEstimate(
    val costMin: Money?,
    val costMax: Money?,
    val secondsMin: Int?,
    val secondsMax: Int?,
    val bytesUploaded: Long,
)

/** Exact outbound payload summary for the one-time disclosure and the per-request indicator. */
public data class Disclosure(
    val providerName: String,
    val host: String,
    val cutoutCount: Int,
    val includesReference: Boolean,
    /** Changes when the input classes change; a new hash re-opens the one-time disclosure. */
    val hash: String,
    /** True when this provider/input class combination still needs the one-time disclosure. */
    val needsConfirmation: Boolean,
)

/** One option in a plan: capability-filtered and health-aware. */
public data class GenCandidate(
    val provider: ProviderId,
    val providerName: String,
    val model: ModelId,
    val estimate: GenEstimate,
    val disclosure: Disclosure,
    val health: ProviderHealth?,
    /**
     * Non-null when this candidate cannot satisfy the request ("needs a model that accepts several
     * images").
     */
    val blockedReason: String?,
    /** True when spend would exceed the "ask above" threshold or monthly cap. */
    val needsCostConfirmation: Boolean,
)

/** Ordered candidates for a request; the first unblocked one is the default choice. */
public data class GenPlan(val request: GenerationRequest, val candidates: List<GenCandidate>)

public data class GenerationResult(
    val renderKey: RenderKey,
    /** App-private file key of the image; saved to the library only on explicit Save. */
    val imageKey: String,
    val widthPx: Int,
    val heightPx: Int,
    val record: GenerationRecord,
)

/** Closed error set so UI copy and retry logic are exhaustive. */
public sealed interface GenError {
    public data object Offline : GenError

    public data class Timeout(val afterUpload: Boolean) : GenError

    public data object AuthFailed : GenError

    public data class NeedsVerification(val hint: String) : GenError

    public data class NoCredit(val topUpUrl: String?) : GenError

    public data class RateLimited(val retryAfterMillis: Long?) : GenError

    /** Safety filter. Never retried or auto-fallen-back. */
    public data class ContentRefused(val provider: String) : GenError

    public data class Unsupported(val what: String) : GenError

    public data class BadResponse(val detail: String) : GenError

    public data class Server(val code: Int) : GenError

    public data object SpendCapReached : GenError

    public data object Cancelled : GenError
}

public sealed interface GenEvent {
    public data class Queued(val position: Int?) : GenEvent

    public data class Uploading(val progress: Progress) : GenEvent

    /** [fraction] null = indeterminate; [stage] is user copy ("Still working"). At most ~4 Hz. */
    public data class Working(val fraction: Float?, val stage: String?) : GenEvent

    /** Optional partial image (app-private file key). */
    public data class Preview(val imageKey: String) : GenEvent

    /** A retry or a suggested fallback is pending; the UI asks unless switching is automatic. */
    public data class FallbackSuggested(val error: GenError, val next: GenCandidate) : GenEvent

    /** Terminal. */
    public data class Done(val result: GenerationResult) : GenEvent

    /** Terminal. */
    public data class Failed(val error: GenError, val retryable: Boolean) : GenEvent
}
