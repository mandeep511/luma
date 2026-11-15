# 02 — Embedding configuration (authoritative)

Every other doc points here. Change a value here first, then in code; a value not in this table is not a setting.
Reference implementation: `gpu-index/core/ml/.../{EmbeddingPrep,Slots}.kt`. `app/` lags — see Mismatches.

## Artifact

| Field | Value | Class | Source |
|---|---|---|---|
| Repo / revision | `litert-community/embeddinggemma-2-text-vision-440m-litert-lm` @ `e301f74d5551b0c2641bd5cb4652a76239d5c5f8` | MEASURED | `ModelCatalog.Semantic`; public, `gated=false` |
| File / size | `embeddinggemma-2-text-vision-440m.litertlm` · 387,710,976 B (388 MB published) | MEASURED / DOCUMENTED | tree; [L1] |
| Modalities | Text + images. **No audio** (that is the 740M) | DOCUMENTED | [L1] |
| Licence | Apache-2.0 | DOCUMENTED | [L1] |
| Scheme | int4 per-channel QAT transformer + embeddings; int8 per-channel QAT vision | DOCUMENTED | [L1] spec table |
| Delivery | Public HF, downloaded in-app, SHA-256 verified | MEASURED | `ModelCatalog` / `ModelPackManager` |

## Precision

| Setting | Implemented | Recommended, not yet implemented | Source |
|---|---|---|---|
| Accelerated engines | `ActivationDataType.FLOAT32` (text and/or vision) | — | MEASURED, `Slots.openEngine`; DOCUMENTED, [C1] |
| CPU engines | `null` (delegate default, FLOAT32) | — | DOCUMENTED, [C2] [C3] |
| `null` on GPU | **forbidden** — resolves to FLOAT16 | — | DOCUMENTED, [C1] [C2] |
| `FLOAT16` | **forbidden** | — | DOCUMENTED, [M1] |
| bfloat16 | not exposed by the API (`FLOAT32/FLOAT16/INT16/INT8`) | — | DOCUMENTED, [C3] |
| Space identity | accelerated space carries `-f32` in `prep`; CPU space keeps its legacy marker | — | MEASURED, `EmbeddingPrep.dtypeTagFor` |

> Model card, verbatim: *"Run inference in `bfloat16` or `float32`. **Do not use `float16`.** EmbeddingGemma 2's activation range exceeds the dynamic range of `float16`. In `float16` the model returns NaN or silently degraded embeddings rather than raising an error, so the failure is easy to miss."* [M1]

## Text signature

| Setting | Implemented | Recommended, not yet implemented | Source |
|---|---|---|---|
| `maxInputLength` | **256** | — | MEASURED, `EmbeddingPrep.MAX_INPUT_LENGTH` |
| Prep / cache key | `prep-v2-txt256-img70` | — | MEASURED |
| Selection | first static signature ≥ requested; error if above the largest | — | DOCUMENTED, [C5] [C4] |

> 128 cannot hold 140 image soft tokens plus markers, and the default overflow policy is `kError` [C4] — INFERRED arithmetic. Reference apps: Gallery Smart Album 256, Gallery Video Moments 1024, official Flutter sample 1024 [G2] [F1].

## Vision tokens

| Setting | Implemented | Recommended, not yet implemented | Source |
|---|---|---|---|
| `visionTokensPerImage` | **70**, every asset | **140** for text-document assets (corpus-wide, or a separately tagged space) | DOCUMENTED, [L1] [M1] |
| Supported values | **70**, **140** — this bundle ships no other budget | — | DOCUMENTED, [L1] |
| Floor | **70** — nothing lower exists | — | DOCUMENTED, [L1] [M1] |
| Mixing rule | 70 and 140 are different `prep` spaces; one index cannot hold both | — | MEASURED, `EmbeddingPrep.marker` + `VectorSpace` |

> 140 payoff, DOCUMENTED [P1] Table 5 (intermediate checkpoint): VisDoc NDCG@5 **51.61 → 63.60** (+23 % relative); MMEB overall 50.07 → 55.37.

## Dimensions

| Setting | Implemented | Recommended, not yet implemented | Source |
|---|---|---|---|
| Native output | 768 | — | DOCUMENTED, [M1] [L1] |
| Stored | **256** (`vec/semantic-256`, one int8 per dim) | **768** — store full width, truncate on read | MEASURED, `MlHost.semanticIndex` |
| Read / ranking | **256** | **512** | MEASURED, `VectorIndex.dims` |
| Truncation | `Vector.truncateNormalized` (slice + L2 renormalise) | — | MEASURED; renormalisation DOCUMENTED as mandatory, [M1] |

| Dim | MMEB v2 overall | Relative loss vs 768 | Corpus @ 23,534 assets, int8 |
|---:|---:|---:|---:|
| 768 | 59.01 | 0 % | 18.1 MB |
| 512 | 58.38 | −1.1 % | 12.0 MB |
| 256 | 56.24 | −4.7 % | 6.0 MB |
| 128 | 45.65 | −22.6 % | 3.0 MB |

> MMEB DOCUMENTED, [M1] MRL table (full precision). Corpus bytes INFERRED (`23,534 × dim`, decimal MB, vector payload only); the 12 MB spread is irrelevant against a 388 MB model.

## Prefixes

| Input | Implemented | Recommended, not yet implemented | Source |
|---|---|---|---|
| Query | `task: search result \| query: {content}` | — | DOCUMENTED, [M1] |
| Document | `title: {title} \| text: {content}`; `title: none` when untitled | — | DOCUMENTED, [M1] |
| Image / video frame | **none** — prefixes are text-only | — | DOCUMENTED, [M1] |
| Trim | strip leading/trailing whitespace before prepending | — | DOCUMENTED, [D1] |

> Document slot was wrong, now fixed. See [`04-failures.md`](04-failures.md).

## Backends

| Setting | Implemented | Recommended, not yet implemented | Source |
|---|---|---|---|
| Index role | both stages on the GPU: `text=Gpu, vision=Gpu` | — | MEASURED; DOCUMENTED default pairing, [D1] |
| Query role | encodes on the **same** engine shape as the corpus; no reopen, no CPU pin | — | MEASURED, `EmbeddingRoles.pinnedTo` |
| CPU | supported fallback; corpus remains a valid CPU space | — | MEASURED, `EmbeddingBackendResolver` |
| NPU | unavailable on Tensor G4 (Pixel 9) — no artifact exists | Pixel 10/11 (G5/G6) with `_Google_Tensor_G5/G6.litertlm` | DOCUMENTED, [T1] [L1] |

> NPU published, DOCUMENTED [L1]: 49 ms text+vision, 125 MB CPU memory (Pixel 11 Pro TPU). The per-SoC bundle is W4AFP32/W8A8 — different quantisation from our int4 file, so switching is a full re-index [T1].

## Mismatches

| # | Where | Table says | Tree says | Verdict |
|---:|---|---|---|---|
| 1 | `app/` vs `gpu-index/` | FLOAT32 accelerated, 256/70, `-f32`, doc prefix `title: none` | `app/Slots.kt`: no `maxInputLength`, no `visionTokensPerImage`, `activationDataType = if (fp32) FLOAT32 else null`, doc prefix `task: search result \| text:`, no `EmbeddingPrep` | **`app/` is stale.** Only `gpu-index` matches this table. Port before any build from `app/` |
| 2 | Storage dim | 768 | 256 (`vec/semantic-256`, `dims = 256`) | Not implemented |
| 3 | Read dim | 512 | 256 | Not implemented |
| 4 | Document vision budget | 140 for text-document assets | 70 for all | Not implemented; requires a corpus-wide switch or a second tagged space |
| 5 | Official-app shorthand | "256 Gallery / 1024 Flutter" | Gallery Smart Album 256, **Video Moments 1024**; Flutter 1024 | 256 is not Gallery-wide; Flutter 1024 is correct |
| 6 | CPU space identity | accelerated spaces carry `-f32` | existing CPU corpus is frozen at `LEGACY_CPU_PREP` (no `-f32`, no `txt256`) | By design: a prep change must not re-embed the library on upgrade |

## Sources

| ID | URL | Claim |
|---|---|---|
| [L1] | https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm | 388 MB, modalities, int4/int8 QAT scheme, supported signatures 70/140 + 128…8192, NPU latency/memory |
| [M1] | https://huggingface.co/google/embeddinggemma-2 | fp16 prohibition, bf16/fp32, prefixes, MRL 768/512/256/128 quality, images take no prefix |
| [P1] | https://arxiv.org/html/2610.37364v2 | Table 5: VisDoc 51.61 @70 vs 63.60 @140; MMEB 50.07 vs 55.37 |
| [C1] | https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/engine/embedding_engine_settings.cc | dtype precedence: user → metadata → FLOAT16 on GPU; cache-dir rules |
| [C2] | https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/kotlin/java/com/google/ai/edge/litertlm/Config.kt | "GPU backends typically default to FLOAT16"; enum has no bf16 |
| [C3] | https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/kotlin/java/com/google/ai/edge/litertlm/EmbeddingConfig.kt | `maxInputLength`, `visionTokensPerImage`, `activationDataType` semantics; signature selection |
| [C4] | https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/engine/embedding_engine.h | default `input_overflow_strategy = kError` |
| [C5] | https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/executor/model_signature_utils.cc | signature selection by capacity; error above the largest available |
| [D1] | https://developers.google.com/edge/litert-lm/embedding_models | official backend pairing (`backend` + `visionBackend`); trim whitespace before prefix |
| [T1] | https://developers.google.com/edge/tensor-sdk/slm-compilation | G5/G6 only; Embedding Gemma V2 = W4AFP32/W8A8 |
| [G2] | https://github.com/google-ai-edge/gallery/blob/main/Android/src/app/src/main/java/com/google/ai/edge/gallery/services/semanticretrieval/OnDeviceEmbedder.kt | "Smart Album with 70 vision tokens / 256 max tokens vs. Video Moments Finder with 70 vision tokens / 1024" |
| [F1] | https://github.com/google-ai-edge/litert-samples/blob/main/samples/litert/flutter/lib/config/knowledge_config.dart | `const kEmbedderMaxInputTokens = 1024;` |
