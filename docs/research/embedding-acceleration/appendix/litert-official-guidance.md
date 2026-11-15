# LiteRT throughput: what the platform authors actually expect

**Date:** 15 November 2026
**Scope:** primary-source web research plus a read of this tree. **No device, no Gradle, no new
measurements.** Every number below is either (a) published by Google, (b) read out of upstream source,
or (c) explicitly labelled as ours, taken from
[`embedding-acceleration-ledger-2026-11-15.md`](embedding-acceleration-ledger-2026-11-15.md).

**Why this document exists:** the ledger answers "what did we measure?". This answers a different
question: "what did the people who wrote this runtime intend, and where are we quietly doing something
else?" Our measurements are not evidence about the platform, and this document does not treat them as
such.

**Model identity check.** Our artifact is 387,710,976 B. That is byte-for-byte the published download
size of `embeddinggemma-2-text-vision-440m.litertlm` (**388 MB**, text + images, no audio)
[\[L1\]](#sources). So the relevant published benchmarks are the 440M row, not the 740M omnimodal row.
This matters: the 740M adds a 300M audio encoder we never load.

---

## 0. Verdict in five lines

1. **We run the GPU in a precision the model card forbids.** LiteRT-LM defaults GPU activations to
   `FLOAT16`; the EmbeddingGemma 2 model card says, in as many words, *"Do not use float16… returns NaN
   or silently degraded embeddings rather than raising an error."* Our production config sets
   `activationDataType = null`, which resolves to that forbidden default on GPU.
2. **Our index role runs half of every image through the CPU.** `text=Cpu, vision=Gpu` is not a
   "vision-only engine": the main 130M transformer also executes per image, and we left it on CPU. The
   official examples set both to GPU.
3. **`70` vision tokens and `128` text tokens are the officially benchmarked / smallest-supported
   configuration.** These two are not deviations. `70` is one of only two values this bundle ships.
4. **`computeEmbeddingBatch` is a `for` loop.** There is no hardware batching anywhere in this stack,
   and no published bulk-indexing playbook. Google's advice is: one long-lived engine, persisted GPU
   program cache, smallest sufficient signature, fastest accelerator.
5. **A Pixel 10/11 changes the order of magnitude**: the public G5/G6 artifact of *this same 440M
   model* is published at **49 ms** text+vision and 125 MB CPU memory on a Pixel 11 Pro TPU. The
   blocker on Pixel 9 is the SoC, not the SDK being private.

---

## 1. The nine questions, answered from source

### 1.1 Is there an official batch API, and what is it worth?

**Yes, `computeEmbeddingBatch` exists — and it is a serial loop.** The Kotlin API takes
`List<List<InputData>>` and returns one response per request
[\[K1\]](#sources). The native implementation iterates:

```cpp
for (const auto& single_contents : contents) {
  ...
  ABSL_ASSIGN_OR_RETURN(auto response,
                        ComputeEmbeddingInternal(executor_inputs, options));
  batch_responses.push_back(std::move(response));
}
```

[\[C1\]](#sources). One image, one full two-stage execution, sequentially. There is no batching
dimension in the encoder and no parallel hardware path.

**Why it exists.** Straight from the change that added the async variants:

> "Originally, EmbeddingEngine only exposed synchronous methods because we expected **offline
> batch/indexing usage** rather than real-time interactive usage."
> — LiteRT-LM PR #3730 [\[P1\]](#sources)

So the authors' mental model is: a background job, one engine, a blocking loop. Which is exactly our
architecture. **What Google recommends for bulk on-device indexing** is not a document that exists.
The published levers are the latency table (pick the accelerator), `cacheDir` (avoid recompiling), and
`maxInputLength` (load fewer signatures). Anything beyond that — decode overlap, ledger batching,
fsync amortisation — is our engineering, not theirs.

**Where we sit:** we never call `computeEmbeddingBatch` (no match in `app/core/ml/src/main/kotlin`).
That costs nothing in throughput. It would save JNI crossings and lock acquisitions per asset, but the
loop still executes one image at a time.

### 1.2 What does `visionTokensPerImage` mean, and is 70 supported?

`visionTokensPerImage` is the number of **soft tokens** the vision tower emits per image **after 3×3
patch pooling**. The runtime converts it to a patch budget and selects the matching static signature:

```cpp
const int patch_num_shrink_factor = pooling_kernel_size * pooling_kernel_size;
vision_max_num_patches = vision_tokens_per_image * patch_num_shrink_factor;
```

[\[C2\]](#sources). Selection is by capacity: the runtime keeps every signature up to and including the
first one whose length is ≥ the requested value, and **errors if the request exceeds the largest
available signature** [\[C3\]](#sources).

**Supported values for our artifact: 70 and 140.** The LiteRT-LM model spec table lists image soft
tokens as `70, 140` for both the 440M and 740M bundles; text signatures are
`128, 256, 512, 1024, 2048, 8192` [\[L1\]](#sources). The Hugging Face processor accepts
`{70, 140, 280, 560, 1120}` [\[H1\]](#sources) and the model card says soft-token budgets range
`70…1120` [\[M1\]](#sources), **but the `.litertlm` bundle we actually load only contains 70 and 140.**
Asking for 280 on this file fails signature validation rather than silently degrading.

**Documented trade:** *"Increasing the vision budget for input images trades latency and token count
for quality… higher input sequence lengths capture more information… improving fine-grained visual
understanding"* [\[M1\]](#sources). Google's own on-device benchmark uses **70**
[\[L1\]](#sources), i.e. the fastest, least detailed tier.

**Where we sit:** 70 is legitimate, supported, and the benchmarked configuration. It is also the
minimum: for a library where people search `aadhaar`, `menu`, `black tshirt`, fine text and small
objects are precisely what 70 tokens discards. This is a quality decision that has never been
retrieval-tested against 140.

**Hard constraint nobody wrote down:** at 140 tokens, an image alone exceeds a 128-token text
signature. The default overflow policy is `InputOverflowStrategy::kError`
[\[C4\]](#sources), so `visionTokensPerImage=140` **requires** `maxInputLength ≥ 256`. Our
`128 + 70` pairing is internally consistent; a naive "raise to 140 for quality" would fail to embed any
image.

### 1.3 `maxInputLength`: semantics, and does it shrink the open transient?

**Documented semantics:** *"Maximum sequence length (in tokens) for text encoder signatures"*
[\[K2\]](#sources); MediaPipe's wrapper restates it more plainly as *"Maximum input signature sequence
length to load from the multisignature model"* [\[U1\]](#sources).

**Mechanism** [\[C2\]](#sources) [\[C3\]](#sources):

- unset → default taken from model metadata (`max_input_length`), not "unlimited";
- set → `SelectTextEncoderSignatures` keeps signatures from smallest up to the first ≥ the request;
- request > largest available → hard `InvalidArgumentError`;
- a native `minInputLength` also exists but is **not exposed** in the Kotlin config.

**Does it shrink the activation working set at open?** By construction, yes: signatures that are not
selected are not compiled or loaded. That is the only real lever the public API gives you over text
memory. Google publishes no number for the saving. Our hypothesis (a query paying for an 8K context it
never fills) is mechanistically sound but remains unquantified.

**Where we sit:** `128` is the **smallest** signature this bundle ships, so this is the memory-optimal
choice and cannot be improved further. But note the tree split below: the `gpu-index` worktree passes
`maxInputLength = 128`; the `app` worktree's `openEngine()` passes **only** `modelPath`, backends,
`cacheDir`, and `activationDataType` — no `maxInputLength`, no `visionTokensPerImage`
(`app/core/ml/.../Slots.kt:194-233`). If the installed build came from `app`, the engine opened with
the metadata default and loaded every signature up to it.

### 1.4 Activation dtype: what the GPU delegate does, and what we should set

This is the most consequential answer in the document.

**What LiteRT-LM does when you pass `null`** [\[C5\]](#sources):

```cpp
// 1. User settings in code.
// 2. prefer_activation_type from model metadata / TOML.
// 3. FLOAT16 fallback if the backend is GPU.
if (executor_settings.GetBackend() == Backend::GPU) {
  executor_settings.SetActivationDataType(ActivationDataType::FLOAT16);
}
```

And the Kotlin doc string says the same: *"When null, use the default value from the model or the
engine (typically FLOAT16 for GPU backends and FLOAT32 for CPU backends)"*
[\[K3\]](#sources). The GPU options layer then maps `FLOAT16` → `GpuOptions::Precision::kFp16` and
`FLOAT32`/mixed-precision → `kFp32` [\[C6\]](#sources). There is **no BF16 option**: the enum is
`FLOAT32, FLOAT16, INT16, INT8` [\[K3\]](#sources).

**What the model authors say** [\[M1\]](#sources):

> "Run inference in `bfloat16` or `float32`. **Do not use `float16`.** EmbeddingGemma 2's activation
> range exceeds the dynamic range of `float16`. In `float16` the model returns **NaN or silently
> degraded embeddings rather than raising an error**, so the failure is easy to miss."

That is not a preference about throughput. It is a numerical-range statement about this checkpoint.

**Therefore the recommended setting for this model on GPU is `ActivationDataType.FLOAT32`.** Since
BF16 is unavailable, FP32 is the only supported safe precision on the GPU delegate. The ~1.5 GiB of
extra open transient we measured at FP32 is the **price of correctness**, not a config bug to be
optimised away.

**Where we sit — bluntly:** we chose `null` on GPU specifically to save memory, recorded "−~1.5 GiB at
open" as a win, and labelled FP32 "diagnostic only" (ledger §7, §16). Against the model card that is
backwards. Our CPU↔GPU cosine drift (0.9928 min at fp16, 0.9945 at fp32) and the recall@5 spread
(0.950 fp16 vs 0.975 fp32) are consistent with exactly the silent degradation the card warns about,
though we cannot prove causation from ten assets.

> **Inference, not measurement:** the fact that fp32 never reached our old 0.999 cosine gate is *not*
> evidence that fp32 is wrong. Cosine agreement between two backends is not the model's quality
> target; the model card's constraint is about representable range, which cosine similarity does not
> test at all.

### 1.5 Engine reuse, open cost, and whether compilation is persisted

**One long-lived engine per process is what every official example does** — `EmbeddingEngine(config)
.use { … }` with a loop inside [\[D1\]](#sources). MediaPipe's wrapper advertises the same design
explicitly: *"Runs completely on-device on the LiteRT-LM runtime with a **shared embedding engine** for
a small memory footprint"* [\[U1\]](#sources). There is no documented per-query open/close pattern, and
none of the APIs are cheap enough to suggest one.

**Open cost is real and the fix is documented.** LiteRT's GPU delegate serialization *"can reduce
startup time by up to 90%"* [\[G1\]](#sources). LiteRT-LM wires that up when `cacheDir` is set: it
persists a **program cache** (compiled shaders) and **serialized external tensors** (prepared weights),
keyed by model basename + a file-derived metadata id, and validates at open that the directory exists
and is writable [\[C7\]](#sources). Sentinels: `":nocache"` disables serialization, `":memory"` is also
accepted as a non-directory value.

**So: yes, shader/pipeline compilation is persisted — but only when a valid `cacheDir` is supplied, and
it persists *compiled programs + prepared weights*, not activation scratch.** That distinction is the
whole story of our 24 s cold / 4.8 s warm text-GPU open and our multi-GiB transients: the cache removes
compile time, not arena allocation.

**Where we sit:** one handle, close-before-reopen, lease-scoped lifetime — aligned. Our nested cache
path (`lm-cache/<modelHash>/<runtime>-<fingerprint>-<backendPair>`) is stricter than required (the
runtime already keys on model file identity), which is harmless and protects against a stale program
cache after an OS/model update. The `app` tree's "omit `cacheDir` if `mkdir` fails" fallback is also
correct behaviour, just slow.

### 1.6 NPU: the exact matrix, and what a Pixel 10/11 would actually buy

**Official support matrix** [\[T1\]](#sources):

> "Google Tensor SDK supports the following pre-compiled Small Language Models (SLMs) on `Tensor_G6`
> (Pixel 11) and `Tensor_G5` (Pixel 10) chipsets."

That page lists **Embedding Gemma V2 — Dynamic W4AFP32 or W8A8 — with downloadable
`_Google_Tensor_G5.litertlm` and `_Google_Tensor_G6.litertlm` bundles.** Those files exist publicly on
Hugging Face **for the 440M artifact we already use**, not only for the 740M
[\[H2\]](#sources). Compiling a *fine-tuned* checkpoint for Tensor requires the beta compiler
[\[T1\]](#sources), but the precompiled per-SoC bundles do not.

**Tensor G4 (Pixel 9) has no published bundle.** Nothing in the Tensor SDK pages lists G4 for this
model. The G4 path is "experiment with the compiler and hope", exactly as a Google maintainer suggested
in [\[I1\]](#sources), and the public compiler archive was HTTP 404 when we checked it
([`embedding-runtime-internals-2026-11-15.md`](embedding-runtime-internals-2026-11-15.md)). So:

- **On this device: NPU is unavailable. Full stop.** Not "unsupported by the SDK in principle" —
  unavailable in practice, because no artifact exists and the compiler is gated.
- **On Pixel 10/11: NPU is a drop-in accelerator for the same 440M model.** Published on Pixel 11 Pro
  TPU: **8.3 ms text, 49 ms text+vision, 125 MB CPU memory** [\[L1\]](#sources).
- The API surface already has a dedicated backend: `Backend.GOOGLE_TENSOR`
  (`"GOOGLE_TENSOR_ARTISAN"`), distinct from generic `Backend.NPU(nativeLibraryDir)` [\[K3\]](#sources).
  Deployment needs the NPU runtime libraries (`com.google.ai.edge.litert:litert-npu-runtime-google-tensor`)
  and arm64 + minSdk 31 [\[N1\]](#sources).

**Two traps:**

1. The NPU bundle is a **different quantization** (W4AFP32/W8A8) from the base CPU/GPU file (int4 QAT
   transformer + int8 QAT vision) [\[L1\]](#sources). It is the same checkpoint but not the same
   numerics. A corpus built on GPU and continued on NPU is two spaces; treat the NPU switch as a full
   re-index, exactly as our space guard already demands.
2. `49 ms` is a **text+vision call**, i.e. the whole image path, on a G6. That is ~35× faster than the
   1.7 s we pay today. It is the only single change that turns 25 h into under an hour.

### 1.7 Video: what "search inside videos" actually means here

There is **no Google Photos engineering doc**, and no published frame-density-vs-recall study. What does
exist, and is authoritative:

- **The shipped pattern is keyframe indexing with timestamps.** Google's own launch post for this model
  describes *Video Moments Finder*: *"On-device **video keyframe indexing** and natural language search…
  compares it against the video frame embedding, and instantly **highlights the exact timestamps** where
  matching moments occur"* [\[B1\]](#sources).
- **The published sampling default is 1 frame per second.** *"By default, video is processed as sampled
  frames through the vision encoder at 1 frame per second; FPS sampling rate is configurable"* [\[M1\]](#sources).
- **The reference video processor defaults:** `fps=1`, `max_frames=32`, `overflow_strategy="uniform"`,
  `add_timestamps=False` [\[H1\]](#sources).
- **Cost per frame in tokens:** 140 soft tokens per video frame by default; 8,192-token context ⇒ ~58
  frames default, ~114 at a lower budget [\[M1\]](#sources). For our 440M bundle the per-frame choice is
  70 or 140 [\[L1\]](#sources).
- MediaPipe's Universal Embedder page claims video embedding support, but the documented Android inputs
  are text, image, audio, and composite content only [\[U1\]](#sources). **We sample frames ourselves.**

**The one architecture decision that is not optional:** embed **per frame**, store
`(assetId, tMs, vector)`. Do **not** collapse a clip into one vector by interleaving N frames: it is
cheaper per clip, but (a) it destroys timestamps, which is the entire feature, and (b) with
`maxInputLength = 128` it cannot even run — 32 frames × 70 tokens = 2,240 soft tokens, needing a 4,096
signature and several GiB more arena.

### 1.8 Smaller / faster embedding models in the official catalogue

| Option | Size | Modalities | Published latency | Can it answer a text query about a photo? |
|---|---|---:|---|---|
| **EG2 Text-Vision 440M** (ours) | 388 MB | text, image | Pixel 11 TPU **49 ms**; S26U GPU **119 ms**; S26U CPU **175 ms** | **Yes** — this is the smallest artifact with a shared text/image space |
| EG2 Text 270M | 165 MB | text | no published LiteRT-LM row | No |
| EG2 Omnimodal 740M | 485 MB | text, image, video, audio | Pixel 11 TPU 49 ms; S26U GPU 119 ms | Yes, plus audio — 40 % larger, nothing we need |
| MediaPipe Image Embedder, MobileNetV3-small | 224×224 | image | Pixel 6 **CPU 3.94 ms / GPU 7.83 ms** | **No** — ImageNet classifier embedding, no text space |
| MediaPipe Image Embedder, MobileNetV3-large | 224×224 | image | Pixel 6 **CPU 9.75 ms / GPU 9.08 ms** | No |

Sources: [\[L1\]](#sources) for EG2; [\[MP1\]](#sources) for the embedder benchmarks.

Two honest readings:

1. **There is no smaller model that does our job.** The 270M cannot see; the MobileNet embedders cannot
   be queried in natural language and live in a completely different (1024-D ImageNet) space. Swapping
   to them would not be an optimisation, it would be a different product (image-to-image similarity and
   clustering only).
2. **GPU is not automatically faster.** MobileNetV3-small is the canonical counter-example: **7.83 ms on
   GPU vs 3.94 ms on CPU**, a 2× regression, because per-invocation delegate overhead dominates a tiny
   graph. LiteRT's own GPU guide explains the general failure mode: partial delegation with CPU/GPU
   synchronisation *"often results in slower performance than when the whole network is run on the CPU
   alone"* [\[G2\]](#sources). This is the reason our OCR GPU failure is not surprising — and the reason
   "just put it on the GPU" must always be measured, never assumed.

Also relevant: MediaPipe's own retrieval task, `SemanticRetriever`, advertises **single-digit
millisecond** ANN lookup over the on-device store [\[B1\]](#sources) — retrieval is not the bottleneck;
embedding generation is.

### 1.9 Quantised artifacts and the documented quality delta

**There are no int8/int4 *variants* to choose from for LiteRT-LM — the official artifact is already
quantised.** Per the model spec table [\[L1\]](#sources):

| Component | Scheme |
|---|---|
| Transformer (130M) | int4 per-channel, QAT |
| Embeddings (140M) | int4 per-channel, QAT |
| Vision encoder (170M) | int8 per-channel, QAT |

Download sizes: 165 MB (text), **388 MB (text+vision — ours)**, 485 MB (omnimodal). A 440M-parameter
model at int8 would be ~440 MB and at BF16 ~880 MB, so 388 MB is only consistent with the int4 scheme.
**Our file is the quantised artifact.**

**Documented quality delta: none.** The model card's benchmark table is explicitly *"All results reported
below use the full-precision checkpoint"* [\[M1\]](#sources). Google publishes **no** int4-QAT vs
full-precision comparison for the deployed `.litertlm` bundles. Anyone quoting "int4 costs X points" is
inventing a number.

The only published quality/latency trade we *can* cite is **Matryoshka truncation**, which we also apply
(we store 256-D) [\[M1\]](#sources):

| Dim | MTEB multilingual | MIEB (image) | MMEB overall (multimodal) |
|---:|---:|---:|---:|
| 768 | 61.36 | 65.67 | 59.01 |
| 256 | 60.41 | 64.16 | 56.24 |
| 128 | 57.89 | 59.97 | 45.65 |

256-D is "close to lossless" for text (−1.5 % relative) but loses **4.7 % relative on MMEB**. Google
says 128-D is *"best suited to text-only workloads"*. Our 256-D choice is the correct floor for a
multimodal corpus; going to 128-D to save 256 bytes/row would be a real quality cut.

---

## 2. One table: what we do → what the guidance says → the delta

| # | Lever | What we do now | Official guidance (source) | Delta |
|---|---|---|---|---|
| 1 | **Activation dtype (GPU)** | `activationDataType = null`; FP32 labelled "diagnostic only" and retired (ledger §7/§16) | `null` → **FLOAT16** on GPU; model card: **"Do not use float16… NaN or silently degraded embeddings"**, use bf16/fp32; no bf16 in the API [\[C5\]](#sources) [\[K3\]](#sources) [\[M1\]](#sources) | **Wrong.** Correct GPU setting is **FLOAT32**. Our memory "win" is a correctness bug with a plausible signature in the fp16 cosine/recall drift. |
| 2 | **Backend pairing for image embedding** | index role `text=Cpu, vision=Gpu` (ledger §17 log); called a "vision-only engine" | Image = vision executor **then** main text encoder (`ProcessAndCombineContents` → `RunEncoderForTokens`); official examples set `backend=GPU` **and** `visionBackend=GPU` [\[C1\]](#sources) [\[D1\]](#sources) | **Structurally slower.** The 130M transformer runs on CPU for every image. Consistent with 1.6–1.9 s vs the 120 ms our own `Priors.IMAGE_GPU` assumes. |
| 3 | **Batching** | One `computeEmbedding` per asset; batch API never called | `computeEmbeddingBatch` loops; sync API designed for offline indexing [\[C1\]](#sources) [\[P1\]](#sources) | **No throughput loss.** We do miss one lock + JNI crossing per asset; not worth a rewrite. |
| 4 | **`maxInputLength`** | `gpu-index`: **128**. `app`: **not set** (metadata default) (`Slots.kt:194-233`) | Smallest signature up to the requested length is loaded; 128 is the smallest this bundle ships [\[K2\]](#sources) [\[C3\]](#sources) [\[L1\]](#sources) | **Split tree.** `gpu-index` is optimal. `app` may load every signature — a plausible cause of the 2.1 GiB text open. Verify which tree shipped. |
| 5 | **`visionTokensPerImage`** | **70** (`gpu-index`); unset in `app` | Bundle supports exactly **70 or 140**; Google benchmarks **70**; higher = better fine detail, more latency/tokens [\[L1\]](#sources) [\[M1\]](#sources) | **Supported and benchmarked.** Also the minimum: untested quality risk for text-in-image queries. 140 would require `maxInputLength ≥ 256`. |
| 6 | **Engine lifetime + cache** | One handle per process, lease-scoped, close before reopen; per-backend `cacheDir` keyed by fingerprint | One engine reused; `cacheDir` persists compiled programs + prepared weights; GPU serialization "up to 90 %" faster startup [\[D1\]](#sources) [\[C7\]](#sources) [\[G1\]](#sources) | **Aligned.** Cache removes compile time, not activation scratch — which is what our multi-GiB peaks are. |
| 7 | **Input bytes** | Cached grid thumbnail (366 px) as-is, else 512 px JPEG90 re-encode (`ImagePrep.kt:75-88`) | *"LiteRT-LM automatically scales and patchifies images of any size"* [\[L1\]](#sources) | **Double work + possible undersampling.** We decode→resize→JPEG→(runtime decodes again). At 70 tokens ~350–400 px is enough; for 140 (~500 px) our 366 px thumbnails are below model resolution. |
| 8 | **Task prefixes** | Query `task: search result | query: ` ✔; document `task: search result | text: ` ✘ (used only for the texty probe) | Model card: document = `title: {title} | text: {content}`, or `title: none` (images take **no** prefix) [\[M1\]](#sources) | **Document side wrong.** Query matches the model card. Note LiteRT-LM's own doc page lists a *different* pair (`task: search query | text:`), i.e. Google's two docs disagree — see §5. |
| 9 | **Output dim** | Truncate to 256-D + renormalise in Kotlin | `EmbeddingOptions.outputSize` does it in-engine; MRL 256-D near-lossless for text, −4.7 % MMEB [\[K1\]](#sources) [\[M1\]](#sources) | **Equivalent.** In-engine truncation saves a 768-float copy, not compute. Cosmetic. |
| 10 | **Quantised artifact** | 388 MB int4/int8 QAT `.litertlm` | The only published bundle; no fp16/int8 variants; no published quality delta vs full precision [\[L1\]](#sources) | **Aligned, and unknowable.** Published benchmark scores describe a checkpoint we are not running. |
| 11 | **OCR** | CPU only; GPU delegate fails to compile | No official claim of GPU support; split delegation is documented to often be slower than CPU [\[G2\]](#sources) | **Correct call.** Settled negative. |
| 12 | **NPU** | Out of scope on Pixel 9 | G5/G6 only; **public** 440M G5/G6 bundles exist; Pixel 11 Pro TPU = 49 ms text+vision, 125 MB [\[T1\]](#sources) [\[H2\]](#sources) [\[L1\]](#sources) | **Right for G4, stale as a general statement.** On Pixel 10/11 this is the only 30× lever. |
| 13 | **Video** | Not implemented | 1 fps, `max_frames=32`, uniform overflow, per-frame vectors, timestamps in results [\[M1\]](#sources) [\[H1\]](#sources) [\[B1\]](#sources) | **Missing feature**, not a tuning gap. Design in §3. |
| 14 | **Per-asset overhead** | ~2 s of decode/prep/claim/append/fsync per 3.8 s asset (ledger §17) | No guidance. Batch API only amortises *our* overhead, not the model's [\[C1\]](#sources) | **Self-inflicted.** 55 % of wall clock is ours. |

---

## 3. Video: a defensible default, its cost, and the hit surface

### 3.1 The recommendation

Adopt the reference processor's shape, with one addition that is ours:

| Parameter | Default | Why |
|---|---|---|
| Sampling | **1 frame per second** | Published model default [\[M1\]](#sources) |
| Cap | **32 frames per clip** | Reference processor `max_frames=32` [\[H1\]](#sources) |
| Over-cap behaviour | **Uniform spacing** across the clip | `overflow_strategy="uniform"` [\[H1\]](#sources) |
| Very short clips | `<1 s` → 1 frame; `1–4 s` → 1 fps (1–4 frames) | Do not let a 2 s clip consume 32 |
| Vision budget per frame | **70 soft tokens** | Only 70/140 exist for this bundle; 70 is the benchmarked config [\[L1\]](#sources) |
| Pre-embed skip | 64-bit dHash of the decoded frame; skip if Hamming ≤ 2 from the last **kept** frame, but always keep one per 10 s and the first/last | Ours. Saves inference on static footage; bounded by the 10 s floor |
| Scene-change detection | **Not** the primary sampler. Optional: add one frame at a detected cut if under the cap | No published density/recall evidence; handheld personal video has few cuts, so it would under-sample |
| Storage | One row per frame: `(assetId, tMs, 256-D int8)` | Timestamps are the feature |

That yields **N = min(32, ceil(duration_s))** vectors per clip, uniformly spaced when the clip is longer
than 32 s (i.e. one frame every `duration/32` seconds).

### 3.2 What it costs

Per frame we pay the **same** invoke as an image: 1.6–1.9 s on our current GPU path. Assume ~2.0 s per
frame including decode and prep when frames come from a single sequential `MediaCodec` pass (much
cheaper than seeking + decoding per frame):

| Clip length | Frames | Compute @ 1.7 s | Compute @ 2.0 s |
|---|---:|---:|---:|
| 10 s | 10 | 17 s | 20 s |
| 30 s | 30 | 51 s | 60 s |
| 60 s | 32 (uniform, 1 per 1.9 s) | 54 s | 64 s |
| 3 min | 32 (uniform, 1 per 5.6 s) | 54 s | 64 s |
| 10 min | 32 (uniform, 1 per 18.8 s) | 54 s | 64 s |

**Whole-library order of magnitude.** We do not have a video/photos split in the ledger, so this is an
assumption stated as one: if ~1,000 clips average 40 s, that is ~32,000 frames ≈ **15 h** of GPU time on
top of the ~25 h for stills; at ~2,000 clips it is ~30 h. Video is not a rounding error — it can double
the drain. Under the caps above the cost is **bounded per clip**, which is the main argument for them.

**Scenarios this rules out:**

- *Every frame.* A 60 s 30 fps clip is 1,800 invokes ≈ 51 min. Never.
- *One vector per clip* (interleave frames, one call). Cheap, but no timestamps, and needs a 4,096
  signature (32 × 70 tokens) — several GiB more arena than our 128-token configuration.

### 3.3 Timestamp and hit-surface implications

This is where a frame index differs from an image index, and where a naive implementation degrades the
product:

1. **One video must not flood the grid.** A 30-frame clip that matches "birthday candles" produces
   ~10 near-identical frame hits. Collapse **per asset**: keep the best-scoring frame, merge any other
   hit within **±3 s**, and return at most **2 timestamps per video**, at most **2 videos** in a
   top-10. This is temporal non-maximum suppression, and it is not optional.
2. **The result card carries a time, not a thumbnail-only.** Show the frame at `tMs` plus a `0:42`
   badge; tapping opens the viewer **at that timestamp** with playback paused. The query is answered by
   "where", and a result that opens at 0:00 answers a different question.
3. **Cost per row is trivial; the merge is the work.** 256-D int8 = 256 B + 8 B timestamp. 32k frames ≈
   8.6 MB. Search cost is a scan over ~32k extra rows, i.e. still single-digit ms.
4. **Recall has a floor you must state in the UI.** At 1 fps, a sub-second event between samples is
   invisible. At 70 tokens, small text in a frame is worse than at 140. There is **no published
   precision/recall curve** for frame density — so do not claim one. If recall disappoints, the first
   knob is density (2 fps) and the second is tokens (140, which forces `maxInputLength ≥ 256` and a full
   re-index), in that order.
5. **Space guard.** Frame vectors must carry the same `VectorSpace` as image vectors (same model,
   backend, prep marker, dims). A video frame is just an image at a timestamp; if it is produced by a
   different engine configuration, the two spaces must not be searched together.

---

## 4. No free lunch

### 4.1 Already at or near the published floor

- **70 vision tokens.** The exact configuration Google used for its on-device numbers. Getting faster by
  going lower is impossible; 70 is the minimum supported value.
- **128 text tokens.** The smallest signature the bundle ships. Nothing to gain.
- **One engine, persistent cache, close-before-reopen.** Matches the documented pattern.
- **CPU as the quality-safe default.** The model card forbids fp16; the CPU delegate runs FP32. Our
  "CPU remains the default" decision is defensible on correctness grounds even though it is slow.
- **OCR on CPU.** No documented GPU path for this graph, and split delegation is documented to be slower.
- **No hardware batching to unlock.** The batch API is a loop [\[C1\]](#sources). Any plan that assumes
  "turn on batching for 4×" is fiction.
- **Quantisation is already done.** The artifact is int4/int8 QAT; there is no smaller official file to
  switch to.

### 4.2 Self-inflicted, in order of expected payoff

| Symptom | Cause | Fixable offline? |
|---|---|---|
| GPU vectors are numerically suspect | FP16 on GPU, which the model card forbids | **Yes** — set `FLOAT32`; accept the memory |
| 1.6–1.9 s per image vs a 120 ms prior and 119 ms published | Main transformer pinned to CPU in the index role | **Yes** — GPU/GPU, or accept CPU-bound |
| 2.1 GiB text open transient | `app` tree sets no `maxInputLength`; every signature may load | **Yes** — port the `gpu-index` config |
| ~2 s per asset outside inference | Decode → resize → JPEG90 → runtime decodes again; per-item claim/append/fsync | **Yes** — pass the original/least-processed bytes; amortise commits |
| 25 h drain | 1.7 s × 23.5 k, multiplied by thermal duty cycling | **No** — only hardware (NPU) or a different model changes the order of magnitude |
| 3.8 s per asset reported as "GPU throughput" | 55 % is not GPU work | Naming fix in the docs; the number is honest, the label is not |

### 4.3 The uncomfortable arithmetic

At the published 119 ms (S26U GPU, 70 tokens), 23,534 assets would be **~47 minutes** of inference. At
our 1.7 s the same work is **~11 hours** of inference, and ~25 h with our overheads and thermals. That
is a **~14× inference gap** on newer silicon, of which some is G4 vs S26U and some is fixable. On a
Pixel 11 Pro TPU (49 ms) the same corpus is **~19 minutes** of inference.

So: "the accelerator is not the bottleneck" (ledger §17) is true *only because we made the CPU the
bottleneck*. The published floor says the model is not the problem.

---

## 5. Where this contradicts the acceleration ledger

These are the points where the ledger's stated decision and the primary sources disagree. They are
listed as contradictions to resolve, not as edits to make silently.

1. **`activationDataType = null` as the production default (ledger §7, §16) — contradicted by the model
   card.** The ledger treats null as "model default" and FP32 as an expensive diagnostic that was
   retired. On GPU, null *is* FP16 [\[C5\]](#sources), and the model card forbids FP16 for this
   checkpoint [\[M1\]](#sources). Either the GPU path moves to FP32, or the GPU path is not a valid
   production configuration and CPU stays the only correct backend on this device. There is no third
   option, because BF16 is not in the API.
2. **The role split (ledger §10, §17) is the configuration the ledger elsewhere calls forbidden.**
   §6 records "mixed GPU-image / CPU-text" scoring 1.000 and says *"this is explicitly **not**
   permission"*; §10 then ships `Index: vision=Gpu, text=Cpu`, which is that mix. Our own
   [`embedding-runtime-internals-2026-11-15.md`](embedding-runtime-internals-2026-11-15.md) already
   states the mechanism plainly: pinning the main backend to CPU *"moves a real stage of image embedding
   to CPU"*. §17's 15.6 images/min is that cost, measured.
3. **§9 NPU: "no exact-SoC artifact exists … a hypothesis about future hardware."** True for G4, but the
   unqualified phrasing is now stale. Public `_Google_Tensor_G5/G6` bundles exist for the **440M** model
   we run [\[H2\]](#sources), and Google publishes 49 ms / 125 MB on Pixel 11 Pro [\[L1\]](#sources).
   The decision "NPU out of scope" is correct **for this device only** and should say so.
4. **§7: "`maxInputLength` 128, `visionTokensPerImage` 70 — Now."** The `gpu-index` worktree matches.
   The `app` worktree does not: `openEngine()` passes neither field. A doc that claims a config the
   shipped tree does not set will mislead the next sweep. Verify which build produced the 2.1 GiB number.
5. **§3/§13: CPU ~17 s/image → 111 h.** Published CPU text+vision on an S26 Ultra is **175 ms**
   [\[L1\]](#sources). Even allowing for a slower G4 and per-asset overhead, a 100× gap is not
   inference — it is decode, admission, or measurement contamination. The ledger already flags the
   capture as internally inconsistent; this external number says the same thing more loudly.
6. **§16: "Choose the index backend before the first large drain."** Still right, and now stronger: the
   G5/G6 NPU artifact uses a **different quantisation** (W4AFP32/W8A8) from our int4/int8 base file
   [\[L1\]](#sources) [\[T1\]](#sources). A GPU corpus is not reusable on NPU; a Pixel 10/11 migration
   would re-embed from zero. If a G5/G6 device is plausibly in the next year, the "which backend first"
   question has a third answer: *wait*.

**Not contradicted, worth keeping:** §6's replacement of cosine with retrieval agreement (correct — the
model card's precision constraint is about range, not cosine), §8 (OCR CPU), §11 (all five retractions),
and §12 (the search admission bug). Nothing in the primary sources rescues those numbers.

---

## 6. Sources

Every link below is cited above for one specific claim. Upstream file links are pinned to the version we
ship (`v0.19.1`) where a version exists; web docs are living pages and were read on 15 Nov 2026.

| ID | Source | Claim it supports |
|---|---|---|
| **K1** | [LiteRT-LM `EmbeddingEngine.kt` @ v0.19.1](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/kotlin/java/com/google/ai/edge/litertlm/EmbeddingEngine.kt) | `computeEmbeddingBatch(List<List<InputData>>)` exists; `computeEmbedding(contents)`; official usage = one engine, loop |
| **K2** | [LiteRT-LM `EmbeddingConfig.kt` @ v0.19.1](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/kotlin/java/com/google/ai/edge/litertlm/EmbeddingConfig.kt) | `maxInputLength` = "maximum sequence length for text encoder signatures"; `visionTokensPerImage`; nullable `activationDataType` |
| **K3** | [LiteRT-LM `Config.kt` @ v0.19.1](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/kotlin/java/com/google/ai/edge/litertlm/Config.kt) | `ActivationDataType {FLOAT32, FLOAT16, INT16, INT8}` (**no BF16**); "GPU backends typically default to FLOAT16"; `Backend.GOOGLE_TENSOR` ("GOOGLE_TENSOR_ARTISAN"); `Backend.NPU(nativeLibraryDir)` |
| **C1** | [`runtime/core/embedding_engine_impl.cc` @ v0.19.1](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/core/embedding_engine_impl.cc) | Batch is a `for` loop; image goes through `ProcessAndCombineContents` then `ComputeEmbeddingInternal`; `IsPixelTensorDevice()` pins CPU affinity |
| **C2** | [`runtime/core/embedding_engine_impl.cc` @ v0.19.1](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/core/embedding_engine_impl.cc) | `vision_tokens_per_image × pooling² = max_num_patches`; vision signature selection at create; error when vision settings are absent |
| **C3** | [`runtime/executor/model_signature_utils.cc` @ v0.19.1](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/executor/model_signature_utils.cc) | Signature selection by capacity; error if request > largest available; selects smallest→first ≥ target; vision adapter selected separately |
| **C4** | [`runtime/engine/embedding_engine.h` @ v0.19.1](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/engine/embedding_engine.h) | Default `input_overflow_strategy = kError`; `EmbeddingResponse` carries `input_length`, `truncated_length`, `num_chunks` |
| **C5** | [`runtime/engine/embedding_engine_settings.cc` @ v0.19.1](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/engine/embedding_engine_settings.cc) | Activation dtype precedence: user → metadata → **FLOAT16 if GPU**; `min/max_input_length` default from metadata; `cacheDir` must exist or be `:nocache`/`:memory` |
| **C6** | [`runtime/executor/litert_compiled_model_executor_utils.cc` @ v0.19.1](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/executor/litert_compiled_model_executor_utils.cc) | `FLOAT16` → `GpuOptions.Precision.kFp16`; `FLOAT32`/mixed → `kFp32`; constant sharing, convert-weights-on-GPU, texture weights |
| **C7** | Same file, `SetGpuCacheOptions` / `GetGpuModelCacheData` | Program cache + serialized external tensors persisted under `cacheDir`; cache key = model basename + file metadata id; `:nocache` disables |
| **C8** | [`runtime/executor/embedding_litert_compiled_model_executor.cc`](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/executor/embedding_litert_compiled_model_executor.cc) | `RunEncoderForTokens()` executes the compiled main encoder per image (the stage we leave on CPU) |
| **P1** | [LiteRT-LM PR #3730](https://github.com/google-ai-edge/LiteRT-LM/pull/3730) | "Originally… expected **offline batch/indexing usage** rather than real-time interactive usage" — the authors' own usage model |
| **D1** | [LiteRT-LM **Embedding Models** guide](https://developers.google.com/edge/litert-lm/embedding_models) | Official Kotlin/Python examples: one engine, `backend` + `visionBackend`; task-prefix table (`task: search result \| text:` / `task: search query \| text:`) — **conflicts with the model card** |
| **L1** | [litert-community/embeddinggemma-2-text-vision-440m-litert-lm](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm) | 388 MB size (matches our file); image soft tokens **70, 140**; text signatures 128…8192; int4/int8 QAT scheme; **published latency + memory**, incl. Pixel 11 Pro TPU 8.3/49 ms and S26U CPU 175 ms / GPU 119 ms |
| **L2** | [litert-community/embeddinggemma-2-740m-litert-lm](https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm) | 740M row, audio tokens, same benchmark table shape |
| **H1** | [HF `google/embeddinggemma-2` model card](https://huggingface.co/google/embeddinggemma-2) | **"Do not use float16"** (activation range, silent NaN/degradation); bf16/fp32 guidance; **task prefixes** (`task: search result \| query:`, `title: none \| text:`); images take no prefix; video 1 fps, 140 tokens/frame; MRL 256-D/128-D quality table; benchmark = full precision |
| **H1a** | [HF Transformers `EmbeddingGemma2` docs](https://huggingface.co/docs/transformers/main/en/model_doc/embedding_gemma2) | Video processor defaults: `fps=1`, `max_frames=32`, `overflow_strategy="uniform"`, `add_timestamps=False`; `max_soft_tokens ∈ {70,140,280,560,1120}` |
| **H2** | [HF repo file listing, 440M](https://huggingface.co/api/models/litert-community/embeddinggemma-2-text-vision-440m-litert-lm) | `_Google_Tensor_G5.litertlm` and `_G6.litertlm` exist **publicly** for the 440M model; also Intel/MediaTek/Qualcomm variants |
| **M1** | [Gemma docs: EmbeddingGemma 2 model card](https://ai.google.dev/gemma/docs/embeddinggemma/model_card_2) | Vision token budget 70–1120, higher = better fine detail; image 280 default / video 140 per frame; video 1 fps; 8,192 context |
| **T1** | [Google Tensor SDK: Compile SLMs](https://developers.google.com/edge/tensor-sdk/slm-compilation) | Precompiled SLMs **only on Tensor_G6 (Pixel 11) and Tensor_G5 (Pixel 10)**; Embedding Gemma V2 = W4AFP32/W8A8 with G5/G6 bundles; fine-tuned compilation requires beta compiler |
| **N1** | [LiteRT NPU guide](https://ai.google.dev/edge/litert/next/npu) | NPU needs API 31+, arm64-v8a; runtime libs via Play Feature Delivery (`litert-npu-runtime-google-tensor`); Tensor = AOT only, no on-device JIT (beta); NPU compilation caching |
| **G1** | [LiteRT GPU delegates](https://ai.google.dev/edge/litert/performance/gpu) | Serialization "reduce startup time by up to 90 %"; use app-private dir; model token must be unique per model/device |
| **G2** | [LiteRT GPU, Android](https://ai.google.dev/edge/litert/android/gpu) | Split delegation / unsupported ops "often results in slower performance than when the whole network is run on the CPU alone"; GPU delegate must run on the thread that created it |
| **MP1** | [MediaPipe Image Embedder (Android)](https://ai.google.dev/edge/mediapipe/solutions/vision/image_embedder/android) | MobileNetV3-small Pixel 6: **CPU 3.94 ms, GPU 7.83 ms** (GPU slower); large: 9.75 / 9.08; model shapes and quantisation option |
| **U1** | [MediaPipe Universal Embedder (Android)](https://developers.google.com/edge/mediapipe/solutions/retrieval/universal_embedder/android) | `maxInputLength` / `visionTokensPerImage` / `activationDataType` / `cacheDir` semantics; "shared embedding engine"; Android default delegate = CPU; video mentioned but not an Android input |
| **B1** | [Google Developers Blog: multimodal semantic search with EmbeddingGemma 2](https://developers.googleblog.com/google-ai-edge-with-embeddinggemma-2) | "Video **keyframe indexing**… highlights the exact **timestamps**"; SemanticRetriever ANN in single-digit ms |
| **I1** | [LiteRT issue #10740](https://github.com/google-ai-edge/LiteRT/issues/10740) | Maintainer suggestion to experiment with `target=Tensor_G4`; upcoming limited Model Garden support (no G4 artifact) |

### Local files read (not external evidence)

| Path | What it establishes |
|---|---|
| `app/core/ml/src/main/kotlin/app/luma/core/ml/models/Slots.kt:194-233` | `app` `openEngine()` sets neither `maxInputLength` nor `visionTokensPerImage` |
| `gpu-index/core/ml/src/main/kotlin/app/luma/core/ml/models/Slots.kt:176-204` | `gpu-index` sets `128` / `70`, `activationDataType = null` |
| `gpu-index/.../EmbeddingPrep.kt` | Prep marker `prep-v2-txt128-img70`, part of cache key and space identity |
| `app/.../models/Slots.kt:805-821` | `QUERY_PREFIX = "task: search result \| query: "`, `DOCUMENT_PREFIX = "task: search result \| text: "` |
| `app/.../models/EmbeddingEngines.kt:30-31` | We call `computeEmbedding`, never `computeEmbeddingBatch` |
| `app/.../pipeline/BulkExecutors.kt:55-62, 131-226` | One invoke per image; prefetch of one decode; per-batch fsync |
| `app/.../pipeline/AndroidTaskExecutor.kt:57-66` | Cost priors: `TEXT_GPU=20 ms`, `IMAGE_GPU=120 ms`, `IMAGE_CPU=175 ms` |
| `app/.../pipeline/ImagePrep.kt:75-88` | Grid thumbnail as-is (<2 MB), else 512 px JPEG90 re-encode |
| `app/.../imageloading/ThumbnailFrame.kt:29` | Grid thumbnails are **366 px** long side |
