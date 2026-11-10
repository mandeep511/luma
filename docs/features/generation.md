# Generation (`:core:generation-remote` + `:core:data/.../generation`)

## 1. What it does
Makes AI outfit previews through a user-ordered chain of image providers (OpenAI-compatible, OpenRouter, Gemini native).
It handles one-time disclosure, spend limits, retries and fallback, the render cache and a Wi-Fi-only offline queue.
Product rules live in [generation-providers.md](../../docs/architecture/generation-providers.md) (DG1–DG10). App wiring is in [WIRING.md](../../core/generation-remote/WIRING.md).

## 2. Entry points
| Type | Where | Used by |
|---|---|---|
| `GenerationService` | `core/data/.../api/ServicesApi.kt`, implemented by `DefaultGenerationService` | wardrobe and settings features |
| `GenerationQueue` | `generation/GenerationQueue.kt` | wardrobe ("Queue for when I'm online", status chip) |
| `GenerationProbes` | `generation/GenerationProbes.kt` | settings (paid multi-reference test) |
| `RemoteGenerationGateway` (port) | `generation/RemoteGenerationGateway.kt`, implemented by `DefaultRemoteGenerationGateway` here | `:core:data` only |

Features use the `:core:data` interfaces only. They never depend on this module.

## 3. How it works
```
plan(request) ─► GenPlan[candidates: caps, estimate, disclosure, blockedReason]
      │  UI: confirmDisclosure / confirm cost
      ▼
generate(plan, c) ─► Runner: gates ─► cache hit? ─► Done
                         │ miss
                         ▼
                 NetLane (supersede gen.outfit(id), per-provider permits)
                         ▼
                 Gateway.generate ─► sanitize ─► adapter ─► HTTP
                         │ Err: RetryPolicy ─► backoff | FallbackSuggested + Failed
                         ▼ Ok
                 RenderCache.put + SpendLedger.record ─► Done
offline ─► GenerationQueue.enqueue ─► WorkManager(UNMETERED) ─► Processor ─► Runner(Bulk, unattended)
```
| Type | Role |
|---|---|
| `GenerationPlanner` | Builds candidates in chain order. Unusable ones stay in the list with a `blockedReason`. Makes no network calls. |
| `GenerationRunner` | Gates (disclosure, cleartext, spend), input composition, cache, lane, retries, fallback. Ends with exactly one `Done` or `Failed` event. |
| `InputComposer` | Person reference first, then garments. If over the model's limit, keeps only the primary reference (§2.8 step 1). |
| `RenderKeys` / `RenderCache` | SHA-256 cache key; image file plus a JSON record; 500 MB trimmed oldest-first; saved renders never evicted. |
| `SpendRules` / `SpendLedger` | Ask above the threshold, monthly and per-provider caps, keyless LAN servers are free. |
| `GenerationRetryPolicy` | Which errors retry, backoff timing, whether fallback is allowed. |
| `GenerationStateStore` | DataStore JSON: providers, disclosures, model cache, probe results, spend, queue. |
| `ImageApiAdapter` (internal) | One wire format each: `OpenAiCompatibleImages`, `OpenRouterImages`, `GeminiNativeImages`. |
| `RemoteHttp` | Shared OkHttp setup, call cancellation, error mapping, size caps, upload progress. |

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| Port in `:core:data`, HTTP only here (`remote -> data`) | `:core:data` stays free of HTTP; the network boundary is a module boundary (DG1) | `:core:data` depending on the remote module (would leak OkHttp) |
| OkHttp 5 | Stable, `Call.cancel()`, interceptors, pooled connections | Ktor (heavier, another engine layer) |
| Our own interceptor + DNS guard as the only cleartext gate; platform config allows cleartext | Static XML can't list LAN IPs that users type in (DG2) | HTTPS-only (blocks self-hosted servers) |
| Re-encode every upload, then byte-strip metadata | Never forward original bytes; defence in depth for EXIF/GPS (DG4) | Strip only (keeps original pixels and sizes) |
| No retry after upload except OpenRouter once | A retried upload could be billed twice; OpenRouter documents that failures aren't billed | Blind retry on timeout |
| Fallback only suggested unless "Switch automatically" is on; never after a refusal | Privacy and trust (DG3, §3.5) | Automatic fallback by default |
| Provider bytes stored and saved as returned | No visible mark, no embedded metadata from Gallery (DG7) | Writing C2PA/XMP ourselves |
| DataStore JSON for state | Avoids a Room schema bump in this phase | Room tables (planned, see TODO) |
| No HTTP logging interceptor in any build | Keys and images never reach logcat | Debug-only header-redacted logger |

## 5. Performance and threading
- Every `suspend` function is main-safe. The runner flow uses `flowOn(Default)`. HTTP, files and DataStore run on IO. Upload sanitizing and base64 encoding run on Default.
- `Uploading` progress is throttled to 4 Hz or less at the source (`CountingRequestBody`), plus one final event. `Working` text changes only on stage changes.
- Collect `GenEvent`s in the leaf composable that shows them. Never recompose the screen on progress.
- Cancelling the collector cancels the coroutine, which calls `Call.cancel()` and closes the socket.
- `NetLane` never touches the main thread and doesn't pause for gestures or governor modes, but bulk work waits while interactive work is queued.

## 6. How to extend
**Add a provider or API format**
1. Add a value to `ApiFormat` (`core/model/Generation.kt`) and handle it in every `when`. The compiler lists them, e.g. `RemoteHttp.topUpUrl`.
2. Implement `ImageApiAdapter` here. Use `Wire.url`, `http.exchange(...)` and `CountingRequestBody`, and finish with `Wire.image(...)`. Map errors through `RemoteHttp.mapHttpError` or add format-specific markers there.
3. Return capabilities you can prove; never assume multi-reference support.
4. Register it in `DefaultRemoteGenerationGateway.adapter()`.
5. Tests: add a MockWebServer case in `AdaptersTest` covering path, auth header, body shape, parsing, a refusal and an auth error.

**Other extensions**
- **New error kind:** add it to `GenError` (core/model), then decide its handling in `GenerationRetryPolicy` (`shouldRetry`, `isRetryable`, `allowsFallback`) and in `ProviderHealthTracker.failure`.
- **New setting:** read it in `GenerationPolicySource` (key in `core/preferences/SettingKeys.kt`).
- **New request input:** extend `GenInput`, `RenderKeys.of`, `GenerationStateCodec` (queue persistence), `InputComposer` and `GenerationInputLoader`.

## 7. Gotchas and open TODOs
- `generate()` refuses unless `confirmDisclosure` covers the current hash. The hash changes with provider, host or format, and when the reference is first included.
- `GenerationRunner` is the only code that may call `gateway.generate`. `GenerationProbes` is the one exception and uploads synthetic images only.
- LAN `http://` needs the `provider.<id>.cleartext_ok` setting. Without it, the candidate is blocked.
- The key is decrypted per request. `SecretStore.put(String)` means the `CharArray` key can't be fully zeroed.
- `ReferencePhotoStore` has no implementation yet, so the DI graph won't compile until one exists.
- TODOs:
  - Move state to Room tables (§5)
  - LocalOnDevice adapter
  - Ladder step 2 (collage)
  - Align `FileCutoutBytesSource` with the wardrobe cutout store
  - Fold `NetLane` into the `:core:ml` Conductor
  - Hide the queue notification while in the foreground
  - Lint rule banning `okhttp3` outside this module
- Verify at build time:
  - OpenAI reference limit (10)
  - OpenRouter `input_references` shape and the default limit of 4
  - Gemini Pro limit (9)
  - OkHttp 5.3.0 resolves

## 8. Tests (JVM, written, not yet run)
| File | Covers |
|---|---|
| `src/test/.../AdaptersTest.kt` | Multipart `image[]`, generations JSON, keyless LAN, OpenRouter references/cost/`/key`/402, Gemini parts/header/refusal, error mapping, upload progress |
| `src/test/.../NetworkPolicyTest.kt` | Cleartext rules (public, LAN, localhost, names resolving to public addresses), DNS guard, cross-host redirect refused |
| `src/test/.../MetadataStripperTest.kt` | PNG/JPEG metadata removal, unknown formats rejected, synthetic PNGs valid |
| `core/data/src/test/.../generation/GenerationPolicyRulesTest.kt` | Retry matrix and backoff, spend rules, host classes and URL parsing, cache key changes, composition ladder, supersession key, queue codec round trip |

Run: `./gradlew :core:generation-remote:testDebugUnitTest :core:data:testDebugUnitTest`.

## Integration update (9 October 2026)

App includes generation-remote, references its network security config, disables the default WorkManager initializer and supplies GenerationWorkerFactory. The factory falls through for standard-constructor ML workers. Application Configuration getter handles the graph-free :ml process. Existing blanket backup exclusions cover keys, generation state and references; onboarding restore is therefore still disabled. Notification intent routing remains unfinished.
Validation: build 21 assembled the debug APK on 11 October; full generation device flows remain unverified. No performance targets are claimed as measured.

Remote HTTP classifies policy/transport IOExceptions after checking caller coroutine cancellation. The blocking helper cancels finished calls during cleanup, so OkHttp's canceled flag alone cannot identify user cancellation. Security regressions keep public cleartext and cross-host redirects refused; an in-flight cancellation test checks that the blocking request finishes promptly when its caller cancels.

Validation on 11 October: build 23 passed all 24 remote-generation tests, including policy refusal and real in-flight HTTP cancellation. Whole-project validation remains incomplete.
