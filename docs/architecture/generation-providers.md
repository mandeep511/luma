# Gallery generation providers: architecture

Status: proposed design, 9 October 2026; decisions DG1–DG10 are settled (§7). Nothing here is built. API facts below were read from vendor docs on this date; model IDs and prices drift monthly, so every ID is *(verify at build time)* and the app never hard-codes one (it discovers models at runtime, §2.4). Where only third-party pages were found, the table says so.

Read with: `ml-runtime.md` (§1 job model, §9 failures, §11 cloud generation, §15 D6), `../spec.md` (Wardrobe, screens 19/20, "Local indexing consent and deliberate cloud generation are separate controls"), `../research/wardrobe-research.md`, `../research/model-research.md`.

Product frame (unchanged by this doc): generation is an **optional presentation layer**. The exact collage and cutouts always work offline and are never replaced. A generated image is a labelled derivative linked to its sources.

---

## 0. Decisions in one table

| # | Decision | Why |
|---|---|---|
| G1 | Generation goes through one `ImageGenProvider` interface with four adapter families: **OpenAI-compatible Images**, **OpenRouter**, **Gemini native**, **LocalOnDevice**. | Covers hosted APIs, self-hosted servers and the ≥12 GB local path (D6) behind one contract. |
| G2 | MVP = OpenAI-compatible adapter (`/v1/images/generations` + `/v1/images/edits`), OpenRouter (`/api/v1/images`, same family of shape but its own JSON) **and** Gemini native (`generateContent`, up to 14 reference images). | OpenAI shape is the de facto standard; OpenRouter gives many models behind one key; Gemini is the best-documented multi-reference API. |
| G3 | Wardrobe outfit/ghost-mannequin needs **multi-reference edit**. Capability-gate it per provider+model; never assume. | Many "OpenAI-compatible" servers only do text-to-image. |
| G4 | All network code lives in one module `:core:generation-remote`, the only module that declares `INTERNET`. There is **no** separate no-network build flavour: network-dependent features degrade gracefully at runtime and self-heal (§2.7). | One build to test and ship; the network boundary is a code boundary (§3.3). |
| G5 | Keys: Android Keystore AES-GCM key wrapping a DataStore/Tink blob. **Not** `EncryptedSharedPreferences` (deprecated). Never logged, never in backups. | See §5.1. |
| G6 | Remote jobs run on the existing **Net lane**; same priorities, supersession and cancellation as local jobs, no accelerator, no residency. | `ml-runtime.md` §1.1, §11. |
| G7 | A detailed **disclosure** shown once per provider (what is uploaded, to whom, why), then a small non-bloating **indicator** on every request (§4.7). Default upload set = garment cutouts **plus the user's reference photo when included** (G10); original library photos are not part of it. | Spec screen 19; fidelity needs the real person, but the person image is one the user chose for this purpose. Revised by G10 (was: the original photo the cutouts came from). |
| G10 | The person image is an explicit, private **reference** (spec, "Your reference"), not the source photo of the garments. Per request the user includes or excludes it. Included: `OutfitOnYou`. Excluded: `OutfitFlatLay` / `GhostMannequin`. The provider must be capability-checked for garments + reference before the call (§2.8). | Privacy (no implicit upload of library photos), a better face/body source than whatever photo a garment came from, and a visible per-request choice. |
| G8 | On provider failure the app **asks** by default; switching from on-device to remote always asks by default. The setting **Switch automatically** (off by default) allows automatic fallback along the user's own chain. | Privacy and trust. |

---

## 1. Research: API shapes

### 1.1 Comparison

| Shape | Text->image | Edit with image input | Multi-reference | Mask | Output | Progress / streaming | Notes |
|---|---|---|---|---|---|---|---|
| **OpenAI Images API** `POST /v1/images/generations`, `POST /v1/images/edits` | yes | yes, **multipart/form-data** `image[]` | **yes**, multiple `image` parts (docs examples use 4; no hard max stated on the guide page; a gateway claims 16, unverified) | `mask` PNG with alpha, same size as image, applies to **first** image; "prompt-based", shape not guaranteed | `b64_json` (png/jpeg/webp). Current docs describe only base64 for GPT Image models; `url` is legacy (DALL-E) | `stream:true` + `partial_images` 0-3 | Current models per docs: `gpt-image-2.5-sunburst` (edit precision), `gpt-image-2.5-flare` (fast); quality `low/medium/high/xhigh/max/auto`; sizes 1024x1024, 1536x1024, 1024x1536 or custom (multiples of 16, ratio <= 3:1, 655k-8.3M px); API **organization verification required** |
| **OpenAI Responses API** `image_generation` tool | yes | yes (URLs, base64, file IDs) | yes | `input_image_mask` | base64 `result` | partial images | Multi-turn editing; needs a "mainline" model + tool. Skip for MVP |
| **OpenRouter Images API** `POST /api/v1/images` | yes | yes via `input_references` (URL or base64 data URL) | **yes if model's `supported_parameters` lists `input_references`**; count varies by provider | not documented | `data[].b64_json` + `media_type`, optional `usage.cost` | SSE `image_generation.partial_image/completed` when `supports_streaming` (n must be 1) | JSON body, not multipart. Models: `GET /api/v1/images/models` (+ `/{author}/{slug}/endpoints` for per-provider caps, passthrough, pricing). Examples named in docs: `openai/gpt-image-2`, `black-forest-labs/flux.2-pro`, `google/gemini-2.5-flash-image`, `bytedance-seed/seedream-4.5`. Failures return 502 and are **not billed**; paid calls need balance > $1 pre-auth else 402 |
| **OpenRouter chat completions** (`modalities:["image","text"]`, `image_config`, images in `message.images`) | yes | yes (image parts in messages) | yes (several image parts) | no | data-URL in message | normal chat SSE | Older path, still the way Gemini-style models are reached. I could not re-read its docs page today (the current docs now document `/images`), so treat as secondary and verify before implementing. Not in MVP |
| **Gemini API native** (`generateContent`, newer Interactions API) | yes | yes | **yes, up to 14 reference images** (Flash: 10 objects + 5 characters; Pro: 6 objects + 3 style) | conversational edit, no mask | inline base64 | stream | Model IDs on docs today: `gemini-nano-banana-2.1`, `gemini-3.1-flash-lite-image`, `gemini-3.1-flash-image`, `gemini-3-pro-image`; all output carries **SynthID**. Best multi-reference fit for outfit composition; supported from the start (G2) |
| **Gemini OpenAI-compat** `https://generativelanguage.googleapis.com/v1beta/openai/` | `images.generate` only (`prompt, model, n, size, response_format`; unknown params **silently ignored**) | **not documented** | n/a | n/a | b64/url | no | Beta. Usable as a text->image preset only; for wardrobe use Gemini native or OpenRouter |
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

### 1.3 Consequences for Gallery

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
    val kind: ProviderKind                  // OpenAiCompat | OpenRouter | Gemini | OnDevice (| Fal | Replicate later)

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
    val references: List<GenInput>,         // ordered; role = Garment | Person | Pose | Style | Base
    val mask: MaskInput? = null,
    val size: GenSize,
    val quality: Quality = Quality.Auto,
    val fidelity: Fidelity = Fidelity.High,
    val count: Int = 1,
    val seed: Long? = null,
)
data class GenInput(val assetFp: ContentFingerprint, val variant: UploadVariant, val role: InputRole)
// UploadVariant = Cutout(maxEdge, background: Transparent|Neutral) | Reference(maxEdge)
// Default outfit request = Garment cutouts, plus Person = the user's reference (only when included, §2.8); all re-encoded, metadata stripped (§3.4)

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
    val switchAutomatically: Boolean = false,         // setting "Switch automatically"; off = always ask on failure and before on-device -> remote
    val monthlyCapUsd: Money? = null,                 // offered on first use, pre-selecting $5.00; user-changeable
    val askAboveUsd: Money = Money(0.25),             // confirm if estimate exceeds; user-changeable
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
4. Fallback is only a **suggestion** in the plan, executed after a failure, and only after asking unless `switchAutomatically` is on (G8).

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
:core:generation-remote       OkHttp client, OpenAiCompatibleImages, OpenRouterImages, GeminiNativeImages, SecretStore, NetworkPolicy
                              (the ONLY module with INTERNET; contributes bindings via Metro @ContributesBinding)
:core:ml (existing)           LocalOnDevice adapter wraps Ml.run(MlTask.Generate(local))
:feature:wardrobe             UI; depends on :core:generation only (never on -remote directly)
:feature:settings?            Generation settings screen (see §4.1 for placement)
```

| Adapter | Endpoint(s) | Request encoding | Response parse | Capabilities source |
|---|---|---|---|---|
| `OpenAiCompatibleImages` | `{base}/images/generations`, `{base}/images/edits`, `{base}/models` | JSON for text->image; **multipart** `image[]`, `mask`, `prompt`, `model`, `size`, `quality`, `n` for edits | `data[].b64_json` (preferred) or `data[].url` (download over same HTTPS rules, size-capped) | Presets for OpenAI; for `custom`, **probe-and-remember** + user toggles ("This server accepts several images") because `/models` does not advertise it |
| `OpenRouterImages` | `{base}/images` (POST JSON), `{base}/images/models`, `{base}/images/models/{slug}/endpoints`, `{base}/key` | JSON with `input_references` (data URLs), `resolution`/`aspect_ratio`/`quality`/`output_format` only if in `supported_parameters` | `data[].b64_json`, `media_type`, `usage.cost` | `supported_parameters` per endpoint: authoritative. Also `provider.sort/only/allow_fallbacks` exposed as "Prefer cheapest / fastest" later |
| `GeminiNativeImages` | `{base}/models`, `{base}/models/{model}:generateContent` | JSON with inline base64 image parts (up to 14 references; Flash 10 objects + 5 characters, Pro 6 objects + 3 style) and a text prompt | `inlineData` image parts; output carries SynthID, recorded as observed | Static table per model id plus the models listing; reference limits enforced in `capabilities()` |
| `LocalOnDevice` | in-process | `MlTask.Generate(GenRequest, GenTarget.Local)` | Flow of previews from latent decode | Calibration (§ml-runtime 4.6): feasible only if >= 12 GB and predicted time acceptable (D6); estimate shown before start |
| *Later:* `FalQueue`, `ReplicatePredictions` | per vendor | per vendor | per vendor | adapters are small once the contract exists |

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

### 2.7 Self-healing instead of a no-network build

There is one build and one network module. Every module that needs the network (generation, model downloads, the optional telemetry exporter) detects network or provider unavailability itself, shows a calm state and recovers without the user doing anything where it safely can.

| Behaviour | Rule |
|---|---|
| Detect | Validated-network state from `ConnectivityManager` plus the health signals of §2.4; a failed call is classified into the closed `GenError` set. |
| Show | One plain sentence in place (for example "You're offline"), never a modal or an error wall. The exact collage, cutouts and every non-network feature keep working. |
| Retry | Idempotent-safe retries with backoff (§2.4). Provider health is re-probed when connectivity returns or the app returns to the foreground. |
| Resume | Queued previews and model downloads resume when the network (and, for queued previews, the Wi-Fi-only constraint) is available. A resume never uploads more than the confirmed disclosure covers (§4.2). |
| Ask when it matters | Anything that changes where data goes (another provider, on-device to remote) asks first unless the user turned on **Switch automatically** (G8). |

### 2.8 Request composition with a reference image

`GenFeature` gains `OutfitOnYou` next to `OutfitFlatLay` (outfit, no person) and `GhostMannequin` (single item, no person). `InputRole.Person` marks the reference. The reference is a private app file (`wardrobe_reference`, §5), never an `assetFp` of a library photo; `GenInput` carries a `ReferenceId` and its `revision` for it.

| Step | Rule |
|---|---|
| Choose feature | Include on and a usable reference exists: `OutfitOnYou` (outfit) or single garment worn on the person (item). Include off: `OutfitFlatLay` / `GhostMannequin`. No reference: flat-lay or ghost mannequin, with the Add row (spec screen 19). |
| Compose references | Order: `Person` first (primary full-body, then face close-up if the user set one), then `Garment` cutouts in outfit order. Every image is re-encoded at the request `maxEdge`, EXIF/GPS/filenames stripped (§3.4). The reference is decrypted in memory only for the resize and never written back to disk unencrypted. |
| Prompt template | Dress the person in image 1 in the garments in the following images; keep the person's face, body shape, skin tone and hair unchanged; keep garment colour, pattern and proportions; neutral background; no text or logos added. Item names and categories appear as in §3.4. Never include the person's name or any caption. |
| Capability check | Required count = `personRefs + garmentRefs`. `GenerationRouter.plan()` compares it with `maxReferenceImages` before showing the method. Pass: normal. Fail: apply the ladder below. |
| Fallback ladder | 1. Send only the primary full-body reference (drop the face close-up and second angle). 2. If still over the limit, merge the garment cutouts into the one exact collage image (already built for the outfit) and send `Person` + collage (2 references). 3. If the model takes one image, or ignores references: **ask** (never silent, even with Switch automatically on): *Choose another model* / *Make a flat-lay instead* / *Cancel*. Steps 1 and 2 are shown in the details line ("Used one reference photo" / "Used the collage") and logged. |
| Refusal | `ContentRefused` on a request with a person image offers *Try without reference* in addition to Edit selection / Cancel; still no automatic provider switch (§3.5). |
| Cache and redo | `request_hash` includes `include_reference`, `reference_id` and `reference_revision`. Changing or removing the reference never rewrites an existing render; it only marks it "made with an earlier reference" and offers a redo. |
| Disclosure | A new input class (the reference) re-opens the one-time disclosure for that provider the first time it is included (§3.4). Later requests use the indicator (§4.7). |
| Tests | Fakes assert: reference present iff included; the ladder steps; no reference bytes in any request with include off; EXIF stripped; the request hash changes with the reference revision. |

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
| LAN (RFC1918, `*.local`, Tailscale CGNAT 100.64/10) | HTTP allowed only after a one-time "This is a server on my network, not encrypted" confirmation, stored per provider. The provider row keeps a quiet "not encrypted" note. |
| Redirects | Same-host only; never follow https -> http; never forward the `Authorization` header cross-host. |
| Result `url` downloads | Only from the same host/scheme rules; size cap (e.g. 30 MB); content-sniff for image magic bytes; decode with bounded dimensions (guards decompression bombs). |
| Enforcement | Android's `network_security_config.xml` cannot whitelist arbitrary user-entered LAN IPs (domain rules are static) *(verify)*. MVP: allow cleartext at the platform level and make our own `NetworkPolicy` OkHttp interceptor (plus a `Dns` guard that resolves the host and checks the address class) the **sole gate**, with an instrumented test asserting that `http://` to a public host is refused. The telemetry exporter uses the same policy (`telemetry.md` §9). HTTPS-only was considered and rejected (DG2). |

### 3.3 Permission and module isolation

- `INTERNET` is declared once, in `:core:generation-remote`'s manifest (the merged app manifest carries it), and is shared by model downloads, generation and the optional telemetry exporter. Isolation is by code boundary, not OS. Enforce with: (a) a Gradle check/ArchUnit-style test that no module except `-remote` depends on OkHttp/URLConnection; (b) a `lint` rule banning `java.net.*`/`okhttp3.*` imports elsewhere. There is no no-network build flavour (G4); with the network off, `GenTarget.Provider` resolves to `Unavailable` at runtime and the app self-heals when it returns (§2.7).
- Network permission is also a trust signal: Settings > Generation has a visible "Network use" line ("Gallery only goes online for generation and model downloads you start, plus a telemetry exporter only if you configure one"). Model downloads (ml-runtime Net lane) share the same module and the same policy; they never send user data.

### 3.4 What leaves the device (disclosure)

| Rule | Detail |
|---|---|
| Default upload set | Garment **cutouts** (transparent PNG or neutral background) **and, only when the user includes it for this request, the user's reference photo** (spec, "Your reference"; G10). The photo a garment was cut from is not uploaded. Excluding the reference uploads cutouts only. Everything is resized to `maxEdge` (default 1024) and re-encoded: **no EXIF, no GPS, no filenames, no color-profile identifiers beyond sRGB**. Recompression always (we never forward original bytes). |
| Never | Photos the user did not choose for this item or outfit, original library photos, other library photos, album names, captions, OCR text and locations. The reference is never uploaded outside a request that includes it, and never used for anything else. |
| Extra references | A separately chosen reference image can be added per request. It appears in the indicator like any other input. |
| Prompt | Built from templates + item names/categories the user sees. Free-text user notes are shown verbatim in the details. |
| Detailed disclosure, **once** | Before the first request to each provider the user sees one clear sheet: **what** is uploaded (thumbnails of the cutouts and, if included, the reference photo, count, total size), **to whom** (provider name + host, model, "the provider may keep data per their policy" with link) and **why** (the reference lets the result show the outfit on them; without it only the garments are used). Includes the estimated cost. It is shown again only if the kind of data or the destination changes (a new provider or host, a new input class: the first time the reference is included for a provider counts as one), or when the user opens it from Settings > Generation. |
| Every request | A small, tasteful indicator of what is happening and being sent (§4.7). Never a repeated blocking sheet. |
| Local/LAN servers | Same disclosure, with "stays on your network" wording. |
| Records | The job row stores: provider, host, model, hashes of uploaded variants, settings, estimate and actual cost, time. Enough to answer "what did I send, when" in Settings > Generation > Activity (local only, deletable). |
| Provider-side | Docs link to each provider's data-retention page; for OpenRouter surface its per-provider routing option `data_collection`/ZDR filters later *(verify field names)*. |

### 3.5 Content and trust

- Refusal (`ContentRefused`) is shown plainly; no auto-retry on another provider (would route around a safety filter and send data again).
- Outputs carry an in-app "Generated" label (UI chip, never burned into pixels). Gallery adds **no visible mark and no embedded metadata** (no C2PA manifest, no IPTC/XMP written by us). "Generated by Gallery" is tracked only in Gallery's database and shown through the in-app AI-info indicator and details. Signals the provider embeds in the returned bytes (for example SynthID or C2PA) are left as returned: Gallery neither adds nor strips them, and notes their presence in the details (`../research/ai-image-provenance.md` §6.5).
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
    Monthly limit  $5.00   ·  Ask when a preview costs more than $0.25   (both changeable)
  Privacy
    What gets uploaded: Item cutouts, and your reference photo when you include it  (see disclosure)
    Switch automatically when a provider fails   [off]
    Send queued previews: Wi-Fi only  (change)
    Activity: 14 previews this month · $0.84   >
  Network use: Gallery goes online only when you generate or download a model.
```

Add provider (bottom sheet). A compact segmented toggle at the top chooses the **API format**: *OpenAI-compatible* · *OpenRouter* · *Gemini*. The choice selects the adapter and the fields below it.

| Format | Prefills | Needs |
|---|---|---|
| OpenAI-compatible | Preset **OpenAI** (`https://api.openai.com/v1`) or **Custom** (blank base URL) | API key (optional on LAN servers); OpenAI note "requires organization verification"; Custom adds checkboxes "Supports editing with images", "Accepts several images" |
| OpenRouter | `https://openrouter.ai/api/v1` | API key; shows key balance/limit from `/key` |
| Gemini | `https://generativelanguage.googleapis.com/v1beta` | API key from Google AI Studio |
| (later) fal, Replicate | | |

The sheet shows a short schema note under the format toggle and a link to the expected API shape, so self-hosters know what to implement: for *OpenAI-compatible*, "Your server should accept `POST /images/generations` and `POST /images/edits` (multipart `image[]`) and return `b64_json`", linking the OpenAI Images guide (https://developers.openai.com/api/docs/guides/image-generation); for *OpenRouter*, the OpenRouter images docs (https://openrouter.ai/docs/guides/overview/multimodal/image-generation); for *Gemini*, https://ai.google.dev/gemini-api/docs/image-generation. Plain HTTP to localhost or a LAN address is allowed after the one-time confirmation of §3.2.

Provider detail screen: name, base URL (read-only for presets), key (masked, replace/remove), **Test connection**, **Model** picker (from `/models` or `/images/models`; filter chips: *Edits images*, *Several images*, *Cheapest*; each row shows capability badges + price/est. time; "Recommended for outfit previews" tag only when `maxReferenceImages >= 3` was verified), network class (HTTPS / this device / my network), spending limit, enable/disable, delete (removes the key).

### 4.2 In-flow behaviour matrix

Screen 19 gains three quiet states without changing its structure: the method list is built from `GenerationRouter.plan()`. Each row shows status as a **second line** (as "Unavailable on this device" does today).

| Situation | What the user sees | Action offered |
|---|---|---|
| Normal, remote preferred and healthy | "Use online generation" selected; line: "OpenRouter · about $0.04 · ~20 s" | Generate preview |
| Phone capable and `preferRemote` off | "On this phone" selected; line: "Free · about 3 min, uses battery" ; remote listed below | Generate preview |
| **Offline before start** | Online row: "You're offline" (disabled). If local eligible: "On this phone" is offered with a one-line note "You're offline. Make this one on this phone?" (selected automatically only when **Switch automatically** is on). If not: primary button becomes **Queue for when I'm online** | Queue (see below) or Cancel |
| **Offline mid-job** (connection lost during upload/wait) | Inline banner on progress: "Connection lost." | **Use this phone instead** (if eligible, restarts locally, nothing else uploaded) / **Try again** / **Wait for connection** (auto-resume once online, then asks nothing new if the upload set is unchanged) |
| Endpoint fails (5xx/timeout) after retries | "OpenRouter didn't respond." | **Try <next provider>** (one tap, shows its disclosure only if host differs), **Use this phone**, **Try again later** |
| Auth failed | "OpenRouter rejected the key." | **Open provider settings** (deep link), Cancel |
| Out of credit (402) | "OpenRouter balance is too low." | **Open OpenRouter** (external browser), **Use another provider** |
| Rate limited | "Busy. Retrying in 12 s." (auto, visible, cancelable) | Cancel |
| Content refused | "This provider declined this image set." Doesn't suggest other providers automatically | Edit selection / Cancel |
| Model can't take several images | Row note: "Pick a model that accepts several images" | Open model picker |
| Reference included but model can't take garments + reference (after the §2.8 ladder) | Reference row: "This model can't use a reference" | Choose another model / Make a flat-lay instead / Cancel |
| Reference unusable (file missing, key lost) | Reference row treated as None: "Reference unavailable. Add it again." | Add / continue without |
| Reference older than the update interval or low quality | Chip state "Update reference?"; does not block | Update / Generate anyway |
| Slow (>20 s) | "Still working. This can take a minute." + elapsed | Keep waiting / Cancel / Dismiss (continue in background) |
| Estimate above the ask threshold (default $0.25) or monthly cap reached | Confirm card with cost | Generate anyway / Change limit / Cancel |

Offline queue ("queue-and-notify"): the collage stays on screen and the preview waits. Queued previews send on **Wi-Fi only** by default, changeable in Settings > Generation (*Wi-Fi only* / *Any network*). Runs via WorkManager `NetworkType.UNMETERED` (or `CONNECTED` when the user chose any network) plus a short foreground-only variant. While a preview is queued or sending, a quiet indicator is shown: a chip on the outfit ("Preview queued · waits for Wi-Fi") and, when the app is in the background, a low-importance notification. Both carry a **direct shortcut to the network setting** ("Change" on the chip, a "Network settings" action on the notification). Completion arrives as a quiet in-app notice and optional notification ("Your Beach evening preview is ready"); tapping opens screen 20. Queue items store the confirmed disclosure; if provider, upload set or estimated cost rose >25%, they ask again instead of sending.

Extra UX that follows from the same principles:

1. **Smart default, visible reason.** Always say *why* a method is chosen ("Switched because you're offline", "Preferred in settings"). No silent switches between privacy classes.
2. **Estimate before, actual after.** Estimate range with provider's own pricing metadata (OpenRouter `pricing.image_output`/endpoint pricing, `usage.cost` after; OpenAI by token/quality table kept in preset, labelled "estimate"). Time range from a rolling median per provider+model+size. After: "Cost $0.04 · 18 s".
3. **Free retry framing.** Retry shows its cost again if the provider bills per attempt; shows "No charge for failed attempts" only on OpenRouter-kind (documented).
4. **Preview first, then upgrade.** If a provider streams partial images, show them as soft-blurred frames under the existing collage; never replace the collage until Done. Otherwise an indeterminate quiet progress bar (screen 19's calm style), no fake percentages.
5. **Compare.** Press-and-hold on the AI preview shows the collage (already in wardrobe-research); "Details may change" line stays.
6. **Label.** Screen 20 chip becomes "Generated · OpenRouter · gemini-3.1-flash-image" (long press / "Details" expands: date, settings, cost, source items, and "Provider watermark present (SynthID), left as returned" when applicable). Gallery adds no visible mark and no embedded metadata on save, export or share; the record lives in its database and appears through the in-app AI-info indicator (G7, `../research/ai-image-provenance.md` §6.5).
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

- First use offers a monthly cap (never silently on). The offer pre-selects $5.00, so accepting takes one tap; the user can change the amount or decline. Both the ask threshold (default $0.25) and the cap are user-changeable in Settings > Generation.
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

### 4.7 Per-request upload indicator

After the one-time disclosure (§3.4), each request shows only a small indicator of what is happening and what is being sent, for example a subtle line in the generation sheet or progress chip ("Sending 3 cutouts and your reference to OpenRouter"), expandable on tap to the thumbnails and size. The reference chip's sending state (progress ring on the avatar) is the indicator for the reference part, so no extra element is added; with the reference excluded the line reads "Sending 3 cutouts to OpenRouter".

**Rule:** if the indicator would clutter the UI, use a lighter mechanism instead of adding chrome: a status line inside the existing progress, or details behind a long-press. Never add a new bar, banner or permanent control for it, and never a blocking sheet per request.

---

## 5. Data model additions (Room, sketch)

| Table | Purpose |
|---|---|
| `gen_provider` | id, kind, display_name, base_url, default_model, enabled, network_class, limits_json, key_ref, order_idx |
| `gen_provider_state` | provider_id, model, capabilities_json, health, checked_at |
| `generated_render` | cache_key (PK), feature, provider_id, model, settings_json, request_hash, result_path, cost_usd, duration_ms, saved (bool), created_at |
| `generated_render_source` | render_key, asset_fp / item_id (links; deleting a render doesn't touch sources) |
| `gen_job` | durable queue for batch/offline: key, state, attempts, next_try_at, confirmed_disclosure_hash, estimate_usd |
| `gen_activity` | local-only log of uploads (hashes, host, bytes, cost; a reference upload is a hash and revision, never pixels) |
| `wardrobe_reference` | id, slot (Full body / Face / Angle2), file_ref (encrypted file under `noBackupFilesDir/reference/`), source_asset_fp (nullable; informational only, never read back), quality_json, revision, created_at, updated_at. Max 3 rows. Not in the Room export; excluded from backup and device transfer. |
| `generated_render` (add) | `include_reference` (bool), `reference_id`, `reference_revision` (nullable), `composition_note` ("one reference", "collage") |

Schema changes bump the Room version and ship a migration (CLAUDE.md). Keys are not in Room.

---

## 6. Phased plan

| Phase | Scope | Exit check |
|---|---|---|
| **P0 Contract** | `:core:generation` interfaces/types, router `plan()`, cache key, fake provider (returns bundled image after delay, injectable failures) driving screens 19/20 and all §4.2 states | UI states reviewed with fake; unit tests for chain resolution and retry policy |
| **P1 MVP** | `:core:generation-remote`, `SecretStore`, `NetworkPolicy`, **`OpenAiCompatibleImages`** (generations + edits multipart, b64), **`OpenRouterImages`** (`/images`, `/images/models`, `/key`), **`GeminiNativeImages`** (`generateContent`, up to 14 references), settings (API-format toggle OpenAI-compatible/OpenRouter/Gemini with schema note and links, presets, test connection, model picker), one-time disclosure plus per-request indicator, cost/time estimate, spend threshold and first-use cap, cancel, retry/backoff, cache, provenance label, outfit preview + single ghost-mannequin | Real outfit preview from 3 cutouts via OpenRouter and via a self-hosted server; INTERNET only via module; key never in logcat (test grep); with the network off the app degrades calmly and recovers when it returns |
| **P2 Resilience UX** | Offline queue (WorkManager, Wi-Fi only by default, status indicator with settings shortcut), mid-job fallback card, remote->remote one-tap fallback, spend caps, activity log, streaming previews where supported, `LocalOnDevice` adapter wired to the exclusive-lease generation job on >=12 GB (D6) | Offline/fault-injection matrix passes; local fallback works on an eligible device |
| **P3 Batch** | Wardrobe batch with review tray, concurrency, caps, durable `gen_job` | 24-item batch survives process death without double spend |
| **P4 More providers** | fal queue, Replicate, optional provider routing prefs (cheapest/fastest, data-collection filters), ComfyUI via documented shim, pinned-cert / own-CA support | Per-provider adapter < ~300 LOC against the contract |

Out of scope here: choosing the local model (ml-runtime §11), a Gallery-hosted proxy, any telemetry content beyond D3.

---

## 7. Decisions

All decided on 9 October 2026 (rationale in `../decisions.md` D10–D13).

| ID | Topic | Decision |
|---|---|---|
| DG1 | Network module | One module, `:core:generation-remote`. No no-network flavour; features degrade gracefully and self-heal (§2.7). |
| DG2 | Cleartext policy | HTTP allowed to localhost and LAN with a one-time confirmation per provider; public hosts HTTPS only. The add-provider UI includes a schema note and link to the expected API shape (§4.1). |
| DG3 | Fallback | Ask by default on provider failure; on-device to remote always asks. The setting **Switch automatically** (off by default) allows automatic fallback. |
| DG4 | Upload set | Garment cutouts, plus the user's chosen reference photo only when it is included in that request. Original library photos are never uploaded. Detailed disclosure once, then a light per-request indicator (§3.4, §4.7). |
| DG5 | Gemini native | In the MVP, alongside OpenAI-compatible and OpenRouter. |
| DG6 | Offline queue network | Wi-Fi only by default, changeable; status indicator with a shortcut to the setting (§4.2). |
| DG7 | Generated-image marking | No visible mark and no embedded metadata from Gallery; provenance only in Gallery's database; provider-embedded signals left as returned (§3.5). |
| DG8 | Spend defaults | Ask above $0.25. The first-use monthly-cap offer pre-selects $5.00 (one tap to accept, never silently on); both are user-changeable (§4.4). |
| DG9 | Key storage | Android Keystore + Tink + DataStore (§3.1). |
| DG10 | Reference photo | The person image is an explicit, private reference the user can include or exclude per request; the source photo of a garment is never uploaded (§2.8, §3.4). Capability-gated with a fallback ladder that asks before degrading. |
