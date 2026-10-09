# Luma generation providers: architecture

Status: proposed design, 9 October 2026. Nothing here is built. API facts below were read from vendor docs on this date; model IDs and prices drift monthly, so every ID is *(verify at build time)* and the app never hard-codes one (it discovers models at runtime, §2.4). Where only third-party pages were found, the table says so.

Read with: `ml-runtime.md` (§1 job model, §9 failures, §11 cloud generation, §15 D6), `../spec.md` (Wardrobe, screens 19/20, "Local indexing consent and deliberate cloud generation are separate controls"), `../research/wardrobe-research.md`, `../research/model-research.md`.

Product frame (unchanged by this doc): generation is an **optional presentation layer**. The exact collage and cutouts always work offline and are never replaced. A generated image is a labelled derivative linked to its sources.

---

## 0. Decisions in one table

| # | Decision | Why |
|---|---|---|
| G1 | Generation goes through one `ImageGenProvider` interface with three adapter families: **OpenAI-compatible Images**, **OpenRouter**, **LocalOnDevice**. | Covers hosted APIs, self-hosted servers and the ≥12 GB local path (D6) behind one contract. |
| G2 | MVP = OpenAI-compatible adapter (`/v1/images/generations` + `/v1/images/edits`) **and** OpenRouter (`/api/v1/images`, same family of shape but its own JSON). | OpenAI shape is the de facto standard; OpenRouter gives many models behind one key. |
| G3 | Wardrobe outfit/ghost-mannequin needs **multi-reference edit**. Capability-gate it per provider+model; never assume. | Many "OpenAI-compatible" servers only do text-to-image. |
| G4 | All network code lives in one module `:core:generation-remote`. It is the only module that declares `INTERNET`. A `noNetwork` build flavour omits it entirely. | Today the app has no network permission. Keep that provable. |
| G5 | Keys: Android Keystore AES-GCM key wrapping a DataStore/Tink blob. **Not** `EncryptedSharedPreferences` (deprecated). Never logged, never in backups. | See §5.1. |
| G6 | Remote jobs run on the existing **Net lane**; same priorities, supersession and cancellation as local jobs, no accelerator, no residency. | `ml-runtime.md` §1.1, §11. |
| G7 | A mandatory **disclosure sheet** per request (what leaves, where, estimated cost). Default upload set = garment cutouts only; faces/full photos need a separate explicit opt-in. | Spec screen 19. |
| G8 | Fallback is **offered, never silent** when it changes where data goes (remote -> remote ok within a user-ordered chain; remote -> local is a pure privacy gain and can be one tap; local -> remote always asks). | Privacy and trust. |

---

## 1. Research: API shapes

### 1.1 Comparison

| Shape | Text->image | Edit with image input | Multi-reference | Mask | Output | Progress / streaming | Notes |
|---|---|---|---|---|---|---|---|
| **OpenAI Images API** `POST /v1/images/generations`, `POST /v1/images/edits` | yes | yes, **multipart/form-data** `image[]` | **yes**, multiple `image` parts (docs examples use 4; no hard max stated on the guide page; a gateway claims 16, unverified) | `mask` PNG with alpha, same size as image, applies to **first** image; "prompt-based", shape not guaranteed | `b64_json` (png/jpeg/webp). Current docs describe only base64 for GPT Image models; `url` is legacy (DALL-E) | `stream:true` + `partial_images` 0-3 | Current models per docs: `gpt-image-2.5-sunburst` (edit precision), `gpt-image-2.5-flare` (fast); quality `low/medium/high/xhigh/max/auto`; sizes 1024x1024, 1536x1024, 1024x1536 or custom (multiples of 16, ratio <= 3:1, 655k-8.3M px); API **organization verification required** |
| **OpenAI Responses API** `image_generation` tool | yes | yes (URLs, base64, file IDs) | yes | `input_image_mask` | base64 `result` | partial images | Multi-turn editing; needs a "mainline" model + tool. Skip for MVP |
| **OpenRouter Images API** `POST /api/v1/images` | yes | yes via `input_references` (URL or base64 data URL) | **yes if model's `supported_parameters` lists `input_references`**; count varies by provider | not documented | `data[].b64_json` + `media_type`, optional `usage.cost` | SSE `image_generation.partial_image/completed` when `supports_streaming` (n must be 1) | JSON body, not multipart. Models: `GET /api/v1/images/models` (+ `/{author}/{slug}/endpoints` for per-provider caps, passthrough, pricing). Examples named in docs: `openai/gpt-image-2`, `black-forest-labs/flux.2-pro`, `google/gemini-2.5-flash-image`, `bytedance-seed/seedream-4.5`. Failures return 502 and are **not billed**; paid calls need balance > $1 pre-auth else 402 |
| **OpenRouter chat completions** (`modalities:["image","text"]`, `image_config`, images in `message.images`) | yes | yes (image parts in messages) | yes (several image parts) | no | data-URL in message | normal chat SSE | Older path, still the way Gemini-style models are reached. I could not re-read its docs page today (the current docs now document `/images`), so treat as secondary and verify before implementing. Not in MVP |
| **Gemini API native** (`generateContent`, newer Interactions API) | yes | yes | **yes, up to 14 reference images** (Flash: 10 objects + 5 characters; Pro: 6 objects + 3 style) | conversational edit, no mask | inline base64 | stream | Model IDs on docs today: `gemini-nano-banana-2.1`, `gemini-3.1-flash-lite-image`, `gemini-3.1-flash-image`, `gemini-3-pro-image`; all output carries **SynthID**. Best multi-reference fit for outfit composition |
| **Gemini OpenAI-compat** `https://generativelanguage.googleapis.com/v1beta/openai/` | `images.generate` only (`prompt, model, n, size, response_format`; unknown params **silently ignored**) | **not documented** | n/a | n/a | b64/url | no | Beta. Usable as a text->image preset only; for wardrobe use OpenRouter or native later |
| **Together** `/v1/images/generations` | yes | FLUX Kontext via single `image_url` | single in docs | no | url or b64 | no | Edit is single-image in the docs found |
| **fal.ai** queue API (`queue.fal.run/{model}`; status; result; cancel) | yes | per-model schema | per-model | per-model | **public CDN URLs** (expiring) | status polling/webhook | Non-OpenAI shape. Cancel only before start. Post-MVP adapter |
| **Replicate** predictions API | yes | per-model schema | per-model (some `images[]`) | per-model | URL | poll / sync (60 s default) | Non-OpenAI shape. Post-MVP adapter |
| **LocalAI** | `/v1/images/generations` (Stable Diffusion, FLUX via stable-diffusion.cpp backend) | Flux Kontext via `ref_images` array on the **generations** endpoint (newer docs); `/v1/images/edits` not confirmed | via `ref_images` | no | b64/url | no | Extra params `mode`, `step`; version-dependent |
| **vLLM-Omni** | (generation route not confirmed) | `POST /v1/images/edits` multipart, e.g. `Qwen-Image-Edit-2511`; also via chat completions | multi-image via extra input list; Qwen-Image-Edit-2509 is the multi-image variant | not confirmed | b64 | no | One model per server instance; diffusion knobs via `extra_body` |
| **Ollama** | experimental `/v1/images/generations` (size + base64 only; other fields dropped), e.g. model `x/z-image-turbo` | no | no | no | b64 | no | Text->image only; capability-probe, don't assume |
| **ComfyUI** | native `/prompt` workflow API, **no OpenAI shape** | via workflow | via workflow | via workflow | files | WebSocket progress | Needs a shim/proxy exposing `/v1/images/*`. We document "any server that speaks the OpenAI shape"; no ComfyUI adapter in MVP |

### 1.2 Answer to "which shape supports multi-image edit"

| Shape | Multi-image edit | Confidence |
|---|---|---|
| OpenAI `/v1/images/edits` (`image[]`) | Yes | High (official guide) |
| OpenRouter `/api/v1/images` (`input_references`) | Yes, per model/provider | High (official docs); check `supported_parameters` |
| Gemini native | Yes, up to 14 | High (official docs) |
| OpenRouter chat completions | Yes (image parts) | Medium (not re-verified today) |
| LocalAI `ref_images`, vLLM-Omni edits | Yes on some models | Medium (docs vary by version) |
| Gemini OpenAI-compat, Ollama, Together (docs found) | No / single only | Medium-High |

### 1.3 Consequences for Luma

- The wardrobe jobs map to shapes as: **outfit preview** = N cutouts -> one image (multi-reference edit, prompt "arrange as a studio flat-lay / on a neutral mannequin, keep each garment unchanged"); **ghost mannequin** = 1-3 views of one garment -> one flat product shot (single or few-reference edit); **text-only restyle/background** = text->image or single edit.
- Fidelity ("a render that changes a shirt is a failure", wardrobe research) is a model property, not an API property. Keep `fidelity: High` as a request hint: OpenAI `input_fidelity` exists for `gpt-image-1`/`1.5`-era models and is not supported on mini; the newer models may apply it implicitly (vendor claims only). The adapter passes it only if the model advertises it.
- Masks are **prompt-guided** on OpenAI, so we never rely on a mask to guarantee untouched pixels. Provenance and "Collage" tab remain the truth.
- OpenAI wants org verification; OpenRouter wants a funded balance. The "test connection" flow must surface both clearly (§4.3).

Sources: https://developers.openai.com/api/docs/guides/image-generation, https://developers.openai.com/cookbook/examples/generate_images_with_high_input_fidelity, https://openrouter.ai/docs/guides/overview/multimodal/image-generation, https://openrouter.ai/blog/tutorials/image-generation-models/, https://openrouter.ai/docs/api-reference/models/get-models, https://openrouter.ai/docs/api/api-reference/api-keys/get-current-key, https://ai.google.dev/gemini-api/docs/image-generation, https://ai.google.dev/gemini-api/docs/openai, https://docs.together.ai/docs/quickstart-flux-kontext, https://fal.ai/docs/documentation/model-apis/inference/queue, https://localai.io/docs/features/image-generation/, https://docs.vllm.ai/projects/vllm-omni/en/latest/serving/image_edit_api/, https://docs.langchain4j.dev/integrations/image-models/ollama, https://docs.openwebui.com/features/images

---

## 2. Provider abstraction (Kotlin sketches)

Module `:core:generation` (pure Kotlin/JVM, no Android, no network): interfaces, value types, chain logic, cache key. Types are deeply immutable (CLAUDE.md compose-stability rule). Adapters live elsewhere (§2.5).

### 2.1 Capabilities

```kotlin
@Immutable
data class GenCapabilities(
    val textToImage: Boolean,
    val imageEdit: Boolean,                 // img2img with >=1 input
    val maxReferenceImages: Int,            // 0 = none, 1 = single, N
    val maskSupport: MaskSupport,           // None | PromptGuided | Exact
    val maxOutputPixels: Int,               // e.g. 1536*1024
    val sizes: Set<GenSize>,                // discrete sizes or AspectRatio+Tier
    val outputFormats: Set<ImageFormat>,
    val streamingPreviews: Boolean,         // partial images
    val cancelSemantics: CancelSemantics,   // BestEffortHttp | Server (fal cancel) | LocalCooperative
    val costModel: CostModel,               // Free | PerImage(usd) | PerMegapixel | PerToken | Unknown
    val dataLocation: DataLocation,         // OnDevice | LocalNetwork | ThirdPartyCloud
    val watermarks: Boolean = false,        // e.g. SynthID: surfaced in label
)
```

### 2.2 Provider contract

```kotlin
interface ImageGenProvider {
    val id: ProviderId                      // stable, user-visible name via ProviderConfig
    val kind: ProviderKind                  // OpenAiCompat | OpenRouter | OnDevice (| Gemini | Fal | Replicate later)

    /** Cheap, no billing. Used by chain ordering and settings. */
    suspend fun health(): Health            // Ok(latency) | AuthFailed | NoCredit | Offline | Degraded(reason) | Unverified
    suspend fun models(): List<GenModel>    // discovered; cached 24 h

    fun capabilities(model: ModelId): GenCapabilities
    fun estimate(req: GenRequest, model: ModelId): Estimate   // cost range + time range + bytes uploaded
    fun disclosure(req: GenRequest): Disclosure               // §5.3, exact outbound payload summary

    /** Cold flow; cancelling the collector cancels the HTTP call / local job. */
    fun generate(req: GenRequest, model: ModelId): Flow<GenEvent>
}

sealed interface GenEvent {
    data class Queued(val position: Int?) : GenEvent
    data class Progress(val fraction: Float?, val stage: String?) : GenEvent  // null = indeterminate
    data class Preview(val image: ImageHandle) : GenEvent                     // partial image, optional
    data class Done(val result: GenResult) : GenEvent
}
```

```kotlin
@Immutable
data class GenRequest(
    val feature: GenFeature,                // OutfitPreview | GhostMannequin | Restyle | ...
    val prompt: String,                     // built from templates, never raw user photos' captions
    val references: List<GenInput>,         // ordered; role = Garment | Pose | Style | Base
    val mask: MaskInput? = null,
    val size: GenSize,
    val quality: Quality = Quality.Auto,
    val fidelity: Fidelity = Fidelity.High,
    val count: Int = 1,
    val seed: Long? = null,
)
data class GenInput(val assetFp: ContentFingerprint, val variant: UploadVariant, val role: InputRole)
// UploadVariant = Cutout(maxEdge, background: Transparent|Neutral) | FullPhoto(maxEdge) -- Full* needs explicit opt-in

data class GenResult(
    val image: ImageHandle,
    val provenance: Provenance,             // provider, model, requestHash, createdAt, settings, cost?, watermark?
    val sources: List<ContentFingerprint>,  // spec: "Generated previews retain a label and source links"
)
```

Errors are a closed set so UI copy and retry logic are exhaustive:

```kotlin
sealed interface GenError {
    data object Offline : GenError
    data class Timeout(val phase: Phase) : GenError
    data object AuthFailed : GenError                 // 401/403
    data class NeedsVerification(val hint: String) : GenError   // OpenAI org verification
    data class NoCredit(val topUpUrl: String?) : GenError       // 402
    data class RateLimited(val retryAfter: Duration?) : GenError // 429
    data class ContentRefused(val provider: String) : GenError  // safety filter; do NOT retry or auto-fallback
    data class Unsupported(val what: String) : GenError         // e.g. multi-ref on this model
    data class BadResponse(val detail: String) : GenError       // no image / unparsable
    data class Server(val code: Int) : GenError                 // 5xx
}
```

### 2.3 Provider chain, per-feature preference

```kotlin
data class ProviderConfig(
    val id: ProviderId, val kind: ProviderKind, val displayName: String,
    val baseUrl: HttpUrl, val defaultModel: ModelId?, val enabled: Boolean,
    val network: NetworkClass,              // PublicHttps | LanHttp | Localhost
    val limits: Limits,                     // monthly cap, per-job cap, concurrency
    val keyRef: SecretRef?,                 // pointer into secure store, never the key itself
)

data class GenerationPolicy(
    val preferRemote: Boolean,                        // the "prefer over on-device" toggle
    val chain: Map<GenFeature, List<ProviderId>>,     // ordered, per feature; LocalOnDevice may appear
    val askBeforeFallbackToRemote: Boolean = true,    // locked on; not user-disableable in MVP
    val autoFallbackWithinRemote: Boolean = false,    // opt-in later
    val monthlyCapUsd: Money? = null,
    val askAboveUsd: Money = Money(0.25),             // always confirm if estimate exceeds
)

interface GenerationRouter {
    /** Resolve candidates without running anything: capability-filtered, health-aware, ordered. */
    suspend fun plan(req: GenRequest): GenPlan        // list of Candidate(provider, model, estimate, disclosure, blockedReason?)
    fun run(plan: GenPlan, choice: Candidate): Flow<GenEvent>   // router wraps retries/backoff
}
```

Resolution rules for `plan()`:

1. Start from `chain[feature]` (or the global default order). If `preferRemote` and a healthy remote exists, remotes come first, else local first when `LocalOnDevice.available` (>= 12 GB, calibration pass, model present, D6).
2. Drop candidates whose `capabilities` cannot satisfy the request (e.g. 3 references but `maxReferenceImages = 1`); keep them in `plan` with a `blockedReason` so the UI can say "Sandals need a model that accepts several images".
3. Mark `Offline` candidates (see §4.2) rather than hiding them.
4. Fallback is only a **suggestion** in the plan, executed after a failure and per G8.

### 2.4 Resilience: health, timeouts, retries, cancel, cache

| Concern | Design |
|---|---|
| Health | Passive first: results of the last N real calls (EWMA success + latency) and `ConnectivityManager` validated-network state. Active probe only on settings screen, on "Test connection", and once on app foreground if the provider is `preferred` (a `GET /models`, free). A probe never uploads user images. |
| Timeouts | OkHttp `connect` 10 s; `write` 60 s (uploads); **read** is per-provider: 120 s default for synchronous image endpoints (gpt-image `high` can take over a minute; OpenAI streaming `partial_images` keeps the socket alive), 300 s max. Plus a **job deadline** (default 5 min) enforced in the router. Show the user "still working" at 20 s, never a spinner without Cancel. |
| Retries | Idempotent-ish: only retry `Timeout(connect)`, `Offline->Online` transitions, `429` (honour `Retry-After`), `5xx`. Exponential backoff with full jitter: 2 s, 6 s, 18 s, max 3 attempts, total <= job deadline. **Never retry** `AuthFailed`, `NoCredit`, `ContentRefused`, `Unsupported`, or a request that already received the response body (double billing). A read-timeout after upload completed is **not** auto-retried silently (it may have been billed): offer "Try again" with the cost shown. OpenRouter: failed generations are not billed (502), so an automatic single retry is safe there. |
| Cancel | Collector cancellation -> `Call.cancel()` (OkHttp) closes the socket. Billing after cancel is provider-dependent: OpenRouter says cancelled/early-terminated generations are not billed; OpenAI is not documented to refund, so UI says "Cancelled. The provider may still charge." for OpenAI-kind. fal cancel only works before start. |
| Cache | Key = `H(feature, providerKind+baseUrlHost, model, promptTemplateVersion, sorted(reference assetFp+variant+transform), mask hash, size, quality, fidelity, seed)`. Hit returns the stored `GenResult` instantly ("From earlier, no charge"). Retry deliberately **bypasses** the cache (changes `seed` / `attempt` counter). Results are stored as app-private files + a Room row (`generated_render`: key, paths, provenance JSON, source fps); deleting a render never deletes sources (wardrobe research entity model). LRU cap (default 500 MB) never evicts "Saved" renders. Idempotency key header sent where supported (e.g. OpenRouter `user`) is optional. |
| Concurrency | Per-provider semaphore (default 2); wardrobe batch (§4.6) uses 1-2 parallel. |

### 2.5 Adapters and modules

```
:core:generation              interfaces, GenRequest/Event/Error, Router, chain policy, cache key (JVM)
:core:generation-remote       OkHttp client, OpenAiCompatibleImages, OpenRouterImages, SecretStore, NetworkPolicy
                              (the ONLY module with INTERNET; contributes bindings via Metro @ContributesBinding)
:core:ml (existing)           LocalOnDevice adapter wraps Ml.run(MlTask.Generate(local))
:feature:wardrobe             UI; depends on :core:generation only (never on -remote directly)
:feature:settings?            Generation settings screen (see §4.1 for placement)
```

| Adapter | Endpoint(s) | Request encoding | Response parse | Capabilities source |
|---|---|---|---|---|
| `OpenAiCompatibleImages` | `{base}/images/generations`, `{base}/images/edits`, `{base}/models` | JSON for text->image; **multipart** `image[]`, `mask`, `prompt`, `model`, `size`, `quality`, `n` for edits | `data[].b64_json` (preferred) or `data[].url` (download over same HTTPS rules, size-capped) | Presets for OpenAI; for `custom`, **probe-and-remember** + user toggles ("This server accepts several images") because `/models` does not advertise it |
| `OpenRouterImages` | `{base}/images` (POST JSON), `{base}/images/models`, `{base}/images/models/{slug}/endpoints`, `{base}/key` | JSON with `input_references` (data URLs), `resolution`/`aspect_ratio`/`quality`/`output_format` only if in `supported_parameters` | `data[].b64_json`, `media_type`, `usage.cost` | `supported_parameters` per endpoint: authoritative. Also `provider.sort/only/allow_fallbacks` exposed as "Prefer cheapest / fastest" later |
| `LocalOnDevice` | in-process | `MlTask.Generate(GenRequest, GenTarget.Local)` | Flow of previews from latent decode | Calibration (§ml-runtime 4.6): feasible only if >= 12 GB and predicted time acceptable (D6); estimate shown before start |
| *Later:* `GeminiNative`, `FalQueue`, `ReplicatePredictions` | per vendor | per vendor | per vendor | adapters are small once the contract exists |

OpenAI-compat dialect quirks to absorb in the adapter (config switches, not code forks): `response_format` accepted vs rejected (GPT Image rejects it), `size` as WxH vs aspect tier, `n` limits, URL-only responses on some servers, `Authorization` optional on LAN servers, silent-ignore of unknown params (Gemini compat, Ollama) -> verify result size/aspect after receipt and warn if a parameter was ignored.

### 2.6 Plugging into the ML runtime scheduler

The Conductor already models a **Net lane** and has `MlTask.Generate(request, target)` with `GenTarget` = local|cloud (`ml-runtime.md` §8, §11). This doc fills in the cloud branch.

| Aspect | Rule |
|---|---|
| Entry | Features call `Ml.stream(MlTask.Generate(req, GenTarget.Provider(id,model)))`; `Ml` delegates to `GenerationRouter` for remote targets. Features never touch HTTP. |
| Priority | User-initiated single generation = **C0 Interactive** *without a short deadline* (no EDF pressure; exempt from degrade policy). Wardrobe **batch** = **C3 Bulk** stream `gen.batch` with low weight; user taps on one item promote it to C0 (promotion rule §1.3). |
| Lane | Net lane. No GPU/NPU/CPU-big admission, no residency lease, no quantum. Governor modes do **not** pause an in-flight upload/download (no frame risk), but **decode/encode of cutouts** (resize, PNG/JPEG encode, EXIF strip) runs as a normal `Decode`/`Preprocess` quantum on CPU-little under the governor. Large base64 decode of results also runs as a bounded quantum, off the main thread. |
| Local generation | `LocalOnDevice` keeps the **exclusive lease** and checkpoint rules (§2.3, §11). A router fallback remote -> local simply submits the local job; the exclusive lease parks other ML. |
| Supersession | `SupersessionKey = gen.outfit(outfitId)` / `gen.item(itemId)`. Starting a new generation for the same outfit cancels the older queued/in-flight one (user sees "Replaced previous attempt"). Retry = new attempt id, same key. |
| Coalescing | Same cache key in flight twice -> one HTTP call, many waiters (singleflight on the cache key). |
| Cancellation | Structured: UI scope cancel -> `Flow` collector cancel -> `Call.cancel()`. "Dismiss progress" (spec screen 19: "progress can be dismissed while the gallery remains usable") **detaches the UI but keeps the job** under the app scope until done, with a quiet completion notice; "Cancel" aborts. |
| Durability | Remote jobs are **not** durable across process death in MVP (can't resume an HTTP generation). Batch plans are durable at item level in `ml_work_item`-style rows (`node = gen.studio`, key = cache key); on restart, incomplete items return to Queued and cost is re-estimated before resuming (no silent spend after restart: batch resumes only if the user's confirmation is still valid, else it waits for a tap). |
| Observability | Perfetto track `ml/net`; counters: bytes up/down, latency, retries, cost; all local telemetry per D3, **no prompts, images, URLs or keys**. |
| Failure table | Replaces the one-row "Cloud generation failure / offline" in `ml-runtime.md` §9 with §4.2 below. |

---

## 3. Security and privacy

### 3.1 Secrets

| Requirement | Design |
|---|---|
| Storage | `SecretStore`: a random AES-256-GCM key in Android Keystore (StrongBox when available, `setUserAuthenticationRequired(false)` by default; optional "require device unlock to use keys" setting) wrapping API keys in a DataStore file via Tink AEAD. `androidx.security:security-crypto` (EncryptedSharedPreferences/MasterKey) is **deprecated**, so don't adopt it (https://developer.android.com/reference/kotlin/androidx/security/crypto/package-summary.html, https://blog.includesecurity.com/2026/08/encryptedsharedpreferences-is-dead-heres-what-you-should-use-instead/). |
| Exposure | Keys held in memory only while a request is built; `ProviderConfig.keyRef` is an opaque id; keys excluded from backup (`android:allowBackup="false"` / `dataExtractionRules` exclude the file); no key in logs, crash reports, telemetry, nav args, `toString()` (value class `Secret` with redacted `toString`). OkHttp logging interceptor is **headers-redacted** and compiled only in debug builds with body logging off. |
| Entry | Paste field, "show" toggle, clear-on-leave. Never read keys from clipboard automatically. Can import from a QR/`luma://` link? **No** (links are untrusted input). |
| Honesty | An on-device key is extractable by a determined attacker with a rooted device. Say so in the help text and recommend per-app spend-limited keys (OpenRouter per-key `limit`; OpenAI project key with budget). |

### 3.2 Network policy

| Endpoint class | Rule |
|---|---|
| Public host | HTTPS only; system trust store; no user-CA trust unless the user enables "Trust my own CA" per provider (certificate pin of leaf SPKI, TOFU, shown in settings). |
| `localhost` / `127.0.0.1` / `[::1]` | HTTP allowed. |
| LAN (RFC1918, `*.local`, Tailscale CGNAT 100.64/10) | HTTP allowed only after an explicit "This is a server on my network, not encrypted" confirmation, stored per provider; warn on every first use per session that images travel unencrypted on that network. |
| Redirects | Same-host only; never follow https -> http; never forward the `Authorization` header cross-host. |
| Result `url` downloads | Only from the same host/scheme rules; size cap (e.g. 30 MB); content-sniff for image magic bytes; decode with bounded dimensions (guards decompression bombs). |
| Enforcement | Android's `network_security_config.xml` cannot whitelist arbitrary user-entered LAN IPs (domain rules are static) *(verify)*. MVP: allow cleartext at the platform level and make our own `NetworkPolicy` OkHttp interceptor (plus a `Dns` guard that resolves the host and checks the address class) the **sole gate**, with an instrumented test asserting that `http://` to a public host is refused. Alternative is HTTPS-only (decision DG2). |

### 3.3 Permission and module isolation

- The app currently declares no `INTERNET` permission. Add it **only** in `:core:generation-remote`'s manifest; manifest merger will put it in the app, so isolation is by code boundary, not OS. Enforce with: (a) a Gradle check/ArchUnit-style test that no module except `-remote` depends on OkHttp/URLConnection; (b) `lint` rule banning `java.net.*`/`okhttp3.*` imports elsewhere; (c) a `noNetwork` product flavour that excludes the module and the permission (the "airgapped" and F-Droid-purist build); `Ml`'s `GenTarget.Provider` then resolves to `Unavailable`.
- Network permission is also a trust signal: Settings > Generation has a visible "Network use" line ("Luma only goes online for generation and model downloads you start"). Model downloads (ml-runtime Net lane) share the same module and the same policy; they never send user data.

### 3.4 What leaves the device (disclosure)

| Rule | Detail |
|---|---|
| Default upload set | Garment **cutouts** (transparent PNG or neutral background), resized to `maxEdge` (default 1024) and re-encoded: **no EXIF, no GPS, no filenames, no color-profile identifiers beyond sRGB**. Recompression always (we never forward original bytes). |
| Never by default | Faces, full photos, background context, person masks of the wearer. A cutout whose mask includes skin/face region is flagged at inventory time. |
| Opt-in extras | "Include a reference of me" (separately consented reference image per wardrobe research), "Include original photo for better fidelity" (per request, off by default, red-tinted disclosure). |
| Prompt | Built from templates + item names/categories the user sees. Free-text user notes are shown verbatim in the disclosure. Never auto-include captions, OCR text, album names or locations. |
| Disclosure sheet | Required before the **first** request to each provider, and on any request whose upload set, provider or estimated cost changed since the last confirmed one. Shows: thumbnails of exactly what is sent, count and total size, provider name + host, model, estimated cost, "provider may keep data per their policy" with link. Mirrors spec screen 19 ("Only these 3 item cutouts will be uploaded"). Remembered as "Don't ask again for these cutouts with this provider" (per-item-set, expires 30 days), never globally. |
| Local/LAN servers | Same sheet, with "stays on your network" wording. |
| Records | The job row stores: provider, host, model, hashes of uploaded variants, settings, estimate and actual cost, time. Enough to answer "what did I send, when" in Settings > Generation > Activity (local only, deletable). |
| Provider-side | Docs link to each provider's data-retention page; for OpenRouter surface its per-provider routing option `data_collection`/ZDR filters later *(verify field names)*. |

### 3.5 Content and trust

- Refusal (`ContentRefused`) is shown plainly; no auto-retry on another provider (would route around a safety filter and send data again).
- Outputs carry an in-app "Generated" label (UI chip, never burned into pixels); if the provider/model watermarks (Gemini SynthID), keep that in provenance. We also write our own sidecar provenance (never claim an image is real).
- Treat downloaded images as untrusted input (decode limits, no EXIF trust).

---

## 4. UX

Fits existing screens 19 and 20 (calm ivory/taupe, serif titles, radio-card choice, quiet lock note, "Generated preview" chip, "Details may change. Fit is not guaranteed.", Save/Retry). The design below extends them; it doesn't add new roots (no permanent dock, child tasks replace root chrome).

### 4.1 Settings: Generation (Settings > Wardrobe > Image generation)

```
Image generation
  Where previews are made                       (summary row)
  [x] Prefer an online provider over this phone   <- "prefer remote" toggle
      Greyed note if phone is not eligible: "This phone can't make previews itself (needs 12 GB)." toggle forced on, row explains
  Providers                                      (ordered list, drag handle = order)
    1  OpenRouter   · google/gemini... · ● Ready · $2.31 left     >
    2  Home server  · 192.168.1.20    · ○ Offline now           >
    3  This phone   · Unavailable on this device (grey)
    + Add provider
  Spending
    Monthly limit  $5.00   ·  Ask when a preview costs more than $0.25
  Privacy
    What gets uploaded: Garment cutouts only  (change)
    Activity: 14 previews this month · $0.84   >
  Network use: Luma goes online only when you generate or download a model.
```

Add provider (bottom sheet, three presets + custom):

| Preset | Prefills | Needs |
|---|---|---|
| OpenAI | `https://api.openai.com/v1`, kind OpenAiCompat | API key; note "requires organization verification on OpenAI" |
| OpenRouter | `https://openrouter.ai/api/v1`, kind OpenRouter | API key; shows key balance/limit from `/key` |
| Custom (OpenAI-compatible) | blank base URL | URL, optional key, checkboxes: "Supports editing with images", "Accepts several images" |
| (later) Gemini, fal, Replicate | | |

Provider detail screen: name, base URL (read-only for presets), key (masked, replace/remove), **Test connection**, **Model** picker (from `/models` or `/images/models`; filter chips: *Edits images*, *Several images*, *Cheapest*; each row shows capability badges + price/est. time; "Recommended for outfit previews" tag only when `maxReferenceImages >= 3` was verified), network class (HTTPS / this device / my network), spending limit, enable/disable, delete (removes the key).

### 4.2 In-flow behaviour matrix

Screen 19 gains three quiet states without changing its structure: the method list is built from `GenerationRouter.plan()`. Each row shows status as a **second line** (as "Unavailable on this device" does today).

| Situation | What the user sees | Action offered |
|---|---|---|
| Normal, remote preferred and healthy | "Use online generation" selected; line: "OpenRouter · about $0.04 · ~20 s" | Generate preview |
| Phone capable and `preferRemote` off | "On this phone" selected; line: "Free · about 3 min, uses battery" ; remote listed below | Generate preview |
| **Offline before start** | Online row: "You're offline" (disabled). If local eligible: "On this phone" enabled and **auto-selected with a one-line note** "Switched because you're offline". If not: primary button becomes **Queue for when I'm online** | Queue (see below) or Cancel |
| **Offline mid-job** (connection lost during upload/wait) | Inline banner on progress: "Connection lost." | **Use this phone instead** (if eligible, restarts locally, nothing else uploaded) / **Try again** / **Wait for connection** (auto-resume once online, then asks nothing new if the upload set is unchanged) |
| Endpoint fails (5xx/timeout) after retries | "OpenRouter didn't respond." | **Try <next provider>** (one tap, shows its disclosure only if host differs), **Use this phone**, **Try again later** |
| Auth failed | "OpenRouter rejected the key." | **Open provider settings** (deep link), Cancel |
| Out of credit (402) | "OpenRouter balance is too low." | **Open OpenRouter** (external browser), **Use another provider** |
| Rate limited | "Busy. Retrying in 12 s." (auto, visible, cancelable) | Cancel |
| Content refused | "This provider declined this image set." Doesn't suggest other providers automatically | Edit selection / Cancel |
| Model can't take several images | Row note: "Pick a model that accepts several images" | Open model picker |
| Slow (>20 s) | "Still working. This can take a minute." + elapsed | Keep waiting / Cancel / Dismiss (continue in background) |
| Over per-request threshold or monthly cap | Confirm card with cost | Generate anyway / Cancel |

Offline queue ("queue-and-notify"): the collage stays on screen; a chip on the outfit shows "Preview queued · waits for Wi-Fi". Constraint choice offered once: *Any network* / *Wi-Fi only* (default, matches uploads of several MB). Runs via WorkManager `NetworkType.CONNECTED/UNMETERED` plus a short foreground-only variant; completes with a quiet in-app notice and optional notification ("Your Beach evening preview is ready"), tapping opens screen 20. Queue items store the confirmed disclosure; if provider, upload set or estimated cost rose >25%, they ask again instead of sending.

Extra UX that follows from the same principles:

1. **Smart default, visible reason.** Always say *why* a method is chosen ("Switched because you're offline", "Preferred in settings"). No silent switches between privacy classes.
2. **Estimate before, actual after.** Estimate range with provider's own pricing metadata (OpenRouter `pricing.image_output`/endpoint pricing, `usage.cost` after; OpenAI by token/quality table kept in preset, labelled "estimate"). Time range from a rolling median per provider+model+size. After: "Cost $0.04 · 18 s".
3. **Free retry framing.** Retry shows its cost again if the provider bills per attempt; shows "No charge for failed attempts" only on OpenRouter-kind (documented).
4. **Preview first, then upgrade.** If a provider streams partial images, show them as soft-blurred frames under the existing collage; never replace the collage until Done. Otherwise an indeterminate quiet progress bar (screen 19's calm style), no fake percentages.
5. **Compare.** Press-and-hold on the AI preview shows the collage (already in wardrobe-research); "Details may change" line stays.
6. **Label.** Screen 20 chip becomes "Generated · OpenRouter · gemini-3.1-flash-image" (long press / "Details" expands: date, settings, cost, source items, "Watermarked (SynthID)"). On share/export, provenance is written as metadata only: a C2PA manifest, IPTC DigitalSourceType `trainedAlgorithmicMedia` and XMP. No visible mark is ever added to pixels. Detection of AI images from other sources: `docs/research/ai-image-provenance.md`.
7. **Sources.** "Source items" strip stays; tapping opens item detail with its source photos (no change). Provenance rows persist after the provider is deleted.
8. **Retry options.** Retry sheet: *Same settings (new variation)* · *Different provider* · *Different model* · *Higher fidelity*. Variation count is explicit and each is a priced attempt.
9. **Provider memory.** If the last two successful jobs for a feature used provider X, suggest making X first in the chain (one-time card).
10. **Local-first nudge for privacy.** When phone is eligible and `preferRemote` is on, a quiet "Make this one on this phone" link below the primary button for one-off overrides.
11. **Dry-run honesty.** "Test connection" never generates an image unless the user taps "Run a $0.0x test" (§4.3).

### 4.3 Test connection flow

| Step | Call | Result UI |
|---|---|---|
| 1. Reachability + TLS | `GET {base}/models` (OpenAI/OpenRouter) | "Reached api.openai.com" / "Can't reach this address" / "Certificate problem" |
| 2. Auth | same call with key | "Key accepted" / "Key rejected" |
| 3. Account | OpenRouter `GET /key` -> `limit_remaining`; OpenAI: none (infer from 403 on org verification at first real request) | "$2.31 remaining" / "Add credit" |
| 4. Capabilities | OpenRouter `/images/models` `supported_parameters`; OpenAI presets: static table; Custom: step 5 | Badges: Text->image · Edits · Several images |
| 5. Optional paid probe (custom servers) | tiny 256 px edit with two **synthetic built-in** test images (never user photos) | "Several images: works / ignored / not supported" with cost note; user confirms before running |
| Result | Saved as `Health` + `capabilities` for that model, re-checked weekly or on error | |

### 4.4 Quotas and spend

- Per provider: monthly cap and per-job ask threshold; counters kept locally from `usage.cost` (OpenRouter) or estimates (others, labelled "about").
- Batch: running total and a "Stop at $X" cap; hitting any cap pauses (not fails) the queue and says so.
- Provider-side limits: surface OpenRouter per-key `limit`/`limit_remaining`; 429s respect `Retry-After`.

### 4.5 Accessibility and tone

All status text is plain, one sentence, no jargon ("endpoint", "502"). Details expand on tap. Honour system "Reduce motion"; no pulsing loaders.

### 4.6 Batch for wardrobe items (ghost-mannequin for many)

| Aspect | Design |
|---|---|
| Entry | Wardrobe > select items > "Studio previews" (opt-in; never automatic). Shows count, estimated total cost and time, provider, disclosure for the **union** of cutouts. |
| Execution | C3 stream `gen.batch`, concurrency 1-2, per item: cache check -> request -> save. Quiet global progress row in Wardrobe ("Making 7 of 24 previews · Pause"). |
| Control | Pause/resume, per-item skip, stop at cap, Wi-Fi only, charging not required (network, not compute). |
| Results | Each result lands as a *candidate* under the item (Studio preview tab), not replacing the cutout cover. A review tray "12 new previews" lets the user keep/discard; consistent with "AI results show source evidence and conservative review". |
| Failures | Item failures don't stop the batch except Auth/NoCredit/cap (stop all, explain once). Failed items list with one "Retry failed". |
| Fairness | Interactive single generations pre-empt batch items at admission. |

---

## 5. Data model additions (Room, sketch)

| Table | Purpose |
|---|---|
| `gen_provider` | id, kind, display_name, base_url, default_model, enabled, network_class, limits_json, key_ref, order_idx |
| `gen_provider_state` | provider_id, model, capabilities_json, health, checked_at |
| `generated_render` | cache_key (PK), feature, provider_id, model, settings_json, request_hash, result_path, cost_usd, duration_ms, saved (bool), created_at |
| `generated_render_source` | render_key, asset_fp / item_id (links; deleting a render doesn't touch sources) |
| `gen_job` | durable queue for batch/offline: key, state, attempts, next_try_at, confirmed_disclosure_hash, estimate_usd |
| `gen_activity` | local-only log of uploads (hashes, host, bytes, cost) |

Schema changes bump the Room version and ship a migration (CLAUDE.md). Keys are not in Room.

---

## 6. Phased plan

| Phase | Scope | Exit check |
|---|---|---|
| **P0 Contract** | `:core:generation` interfaces/types, router `plan()`, cache key, fake provider (returns bundled image after delay, injectable failures) driving screens 19/20 and all §4.2 states | UI states reviewed with fake; unit tests for chain resolution and retry policy |
| **P1 MVP** | `:core:generation-remote`, `SecretStore`, `NetworkPolicy`, **`OpenAiCompatibleImages`** (generations + edits multipart, b64), **`OpenRouterImages`** (`/images`, `/images/models`, `/key`), settings (presets OpenAI/OpenRouter/Custom, test connection, model picker), disclosure sheet, cost/time estimate, cancel, retry/backoff, cache, provenance label, outfit preview + single ghost-mannequin | Real outfit preview from 3 cutouts via OpenRouter and via a self-hosted server; INTERNET only via module; key never in logcat (test grep); airgap flavour builds |
| **P2 Resilience UX** | Offline queue (WorkManager), mid-job fallback card, remote->remote one-tap fallback, spend caps, activity log, streaming previews where supported, `LocalOnDevice` adapter wired to the exclusive-lease generation job on >=12 GB (D6) | Offline/fault-injection matrix passes; local fallback works on an eligible device |
| **P3 Batch** | Wardrobe batch with review tray, concurrency, caps, durable `gen_job` | 24-item batch survives process death without double spend |
| **P4 More providers** | Gemini native, fal queue, Replicate, optional provider routing prefs (cheapest/fastest, data-collection filters), ComfyUI via documented shim, pinned-cert / own-CA support | Per-provider adapter < ~300 LOC against the contract |

Out of scope here: choosing the local model (ml-runtime §11), a Luma-hosted proxy, any telemetry content beyond D3.

---

## 7. Open decisions for the user

| ID | Question | Recommendation |
|---|---|---|
| DG1 | Is one network module acceptable given Android's all-or-nothing `INTERNET` permission, plus a `noNetwork` flavour? | Yes. |
| DG2 | Cleartext policy: allow HTTP to localhost + LAN with per-provider confirmation, or HTTPS only (self-hosted users must front with TLS/Tailscale)? | Allow LAN/localhost HTTP with confirmation; public hosts HTTPS only. |
| DG3 | Default fallback aggressiveness: always ask (G8) vs. auto-fallback remote->remote within the user's own chain? | Ask by default; add "Switch automatically between my providers" as an opt-in. |
| DG4 | Default upload set: cutouts only (recommended) with "include original photo" per request as opt-in? | Yes. |
| DG5 | Add Gemini native adapter in P1 (best documented multi-reference: up to 14) or leave to P4 behind OpenRouter? | P4; OpenRouter already reaches Gemini image models. |
| DG6 | Offline queue default network: Wi-Fi only or any? | Wi-Fi only, changeable. |
| DG7 | Visible "Generated" mark on shared images? | Decided: no visible mark. Metadata provenance (C2PA + IPTC + XMP) always. |
| DG8 | Spend defaults: ask above $0.25, monthly cap off until set? | Yes; first-run prompts for a cap. |
| DG9 | Willing to rely on the deprecation-safe Keystore+Tink path (new dependency) vs raw Keystore AES-GCM? | Tink + DataStore. |
