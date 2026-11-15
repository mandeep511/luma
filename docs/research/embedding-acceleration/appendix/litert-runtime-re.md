# LiteRT-LM 0.19.1 runtime forensics: what actually bounds EmbeddingGemma 2 vision latency

**Date:** 15 November 2026
**Scope:** static reverse engineering of the **shipped** `liblitertlm_jni.so` inside `litertlm-android:0.19.1`, plus the Kotlin API surface in the same AAR. **No device run, no Gradle, no weight modification.** Every number attributed to the Pixel 9 is quoted from the measured baseline supplied with this task, not measured here.

**Relationship to neighbouring documents.** [`litert-throughput-official-2026-11-15.md`](litert-throughput-official-2026-11-15.md) reads upstream *source* and Google's published numbers; [`embedding-runtime-internals-2026-11-15.md`](embedding-runtime-internals-2026-11-15.md) reads tagged source plus a first pass at this binary. This document is the **binary-only** view: what the bytes we actually ship do, with instruction-level evidence, so a claim here does not rest on a source checkout that may differ from the packaged artifact. Where the three agree, that agreement is noted.

---

## 0. Verdict in six lines

1. **`computeEmbeddingBatch` is a `for` loop, proved at two layers.** The JNI entry calls `EmbeddingEngineImpl::ComputeEmbeddingBatch` exactly once; that method walks a 24-byte-stride vector calling the *same* single-request routine per element; the JNI layer then runs a second loop purely to build the Java result objects. No batching dimension, no shared arena, no weight reuse win. **Dead lever — do not pursue.**
2. **`visionTokensPerImage` is a real, per-call, runtime-honoured integer**, validated per invocation, separate from the engine-level field. It is not a display value and not rounded away by the Kotlin layer.
3. **The token budget feeds a patch budget that drives image resize**, so it plausibly scales vision-tower work *superlinearly*, not just the text prefix. The exact tokens→patches formula lives in model metadata I do not have, so this is a mechanism, not a measurement.
4. **The budget is clamped by a model-declared maximum and minimum.** The runtime knows both (`nativeMaxVisionTokenBudget`, `min_vision_tokens_per_image`). 70 may or may not be the max. **Ask the model, don't assume.**
5. **CPU thread count is a real knob the app does not touch** (`Backend.CPU(threadCount=…)` is plumbed to native), and **there is no thread knob for the vision stage at all**.
6. **Most of the 3.8 s per asset is not the 1.6–1.9 s invoke.** ~1.9–2.2 s per asset is outside the model call. Even a perfect model-side result leaves the wall clock dominated by plumbing. This is the least glamorous finding and probably the largest.

---

## 1. What `computeEmbedding(List<InputData>)` actually does

The full chain, recovered from disassembly. All addresses are file offsets (= virtual addresses; `.text` is mapped identity).

| Layer | Address | What it is |
|---|---|---|
| JNI `nativeComputeEmbedding` | `0x6938fc`, size 508 | entry for the single entry point |
| `EmbeddingEngineImpl` vtable slot `0x10` | `0x8bb810` | single-request implementation |
| `DoCompute` | `0x8b9e1c` | the real work: per-modality dispatch + two-stage embed |
| JNI `nativeComputeEmbeddingBatch` | `0x693c24`, size 756 | entry for the batch entry point |
| `EmbeddingEngineImpl` vtable slot `0x18` | `0x8bbf6c` | batch implementation — **the loop** |

Both JNI functions share one shape — null-check the engine handle, marshal the optionals into a stack struct, call one virtual method — but the batch variant additionally loops a second time over the returned vector to construct Java `EmbeddingResponse` objects.

### 1.1 The list argument is one request, not N requests

`nativeComputeEmbedding` converts the Java `InputData[]` into a `vector<InputData>` and hands it to `DoCompute` **once** (`0x693a18` builds the vector, `0x693a8c` makes the single call). `DoCompute` then walks the vector and switches on a modality tag at `InputData+0x90` (`0x8b9e98`: `ldr w8,[x23,#0x90]; cmp w8,#4; b.hi`), accumulating one embedding.

Consequence: `computeEmbedding(listOf(imageA, imageB))` is **one joint request producing one vector**, concatenating both images into one sequence — not two embeddings. It is not a batching primitive, and using it that way changes the vectors' meaning.

### 1.2 The batch entry point is a loop, at both layers

`EmbeddingEngineImpl::ComputeEmbeddingBatch` (`0x8bbf6c`) is short enough to read in full:

```
8bbfd8  ldp  x9, x8, [x22]        ; outer vector begin
8bbfe8  sub  x8, x8, x9
8bbfec  mov  w9, #0x18            ; stride = 24 bytes = vector<InputData>
8bbff0  sdiv x1, x8, x9           ; count = (end-begin)/24
8bbff4  bl   reserve              ; reserve output
8bbff8  ldp  x24, x27, [x22]      ; begin, end
8bc008  cmp  x24, x27
8bc00c  b.eq done                 ; ---- loop head ----
8bc098  bl   0x8b9e1c             ; DoCompute(item_i, same options)
8bc184  add  x24, x24, #0x18      ; i++
8bc188  b.eq 0x8bc008             ; ---- loop tail ----
```

`0x8b9e1c` is byte-for-byte the function the single-request path calls. The JNI wrapper above it (`0x693c24`) calls this once, then runs its own second loop purely to construct `EmbeddingResponse` Java objects with `NewObject` (JNI function-table index 29, variadic — hence the `q0–q7`/`x3–x7` register-save frame at `0x693b80`) and `SetObjectArrayElement` per item.

**Therefore:** N images cost N × `DoCompute`. The only savings are one JNI crossing, one option validation and one lock acquisition — microseconds against 1.6 s. **Evidence class: disassembly, unambiguous.**

This independently reproduces the source-derived conclusion in `litert-throughput-official-2026-11-15.md` §1.1. Agreeing through two different methods.

### 1.3 No per-invoke model load, and no per-invoke arena rebuild

`DoCompute` touches only members of the long-lived engine object: `[x20+0x10]`, `[x20+0x14]`, `[x20+0x28]`, then virtual-calls into pre-built executor components. Engine-created state is checked by the `is_initialized` byte at `[this+0x190]` (guarded at `0x8bbf98` and `0x8ba084`). Nothing constructs an interpreter, reloads a flatbuffer or re-allocates a GPU arena per call.

**So the per-invoke setup cost is already near-zero.** There is no large "removable per-invoke overhead" sitting inside the 1.6–1.9 s. That is an important negative result: it rules out a whole family of optimisations (arena pinning, session cloning, repeated warm-up) that would otherwise look tempting.

---

## 2. Config fields: honoured vs inert

`EmbeddingEngineConfig` in the shipped AAR (from `javap`, not docs):

```
EmbeddingEngineConfig(modelPath, backend, visionBackend, audioBackend, cacheDir,
                      modelFd, maxInputLength, visionTokensPerImage, activationDataType)
```

Nine fields. What the native side does with each:

| Field | Honoured? | Binary evidence | Confidence |
|---|---|---|---|
| `modelPath` / `modelFd` | yes | both passed; `-1` fd means "use path" | high |
| `backend` | yes | name string → executor selection | high |
| `visionBackend` | yes | separate name string; absent ⇒ no vision encoder | high |
| `audioBackend` | yes | separate name string; this model has no audio | high |
| `cacheDir` | **plumbed, destination unproven** | string arg → settings struct at `+0x60`, printed by the settings dumper at `0xffb264`; delegate has a full persisted cache (§4) | medium |
| `maxInputLength` | yes | `max_input_length must be positive` (`0x9273dc`); `) cannot be greater than max_input_length (` (`0x9be6e0`) — used as an upper bound | high |
| `visionTokensPerImage` | yes | `vision_tokens_per_image must be positive` (`0x8bf63c`, `0x927734`); `) must not exceed vision_tokens_per_image (` (`0x9276d4`); consumed by the vision executor | high |
| `activationDataType` | yes, and validated | enum `FLOAT32=0 FLOAT16=1 INT16=2 INT8=3`; `Unsupported activation data type: ` exists, so unsupported values are rejected rather than ignored | high |
| `modelFd` | yes | first integer arg | medium |

**Fields callers never set but that exist:** `audioBackend` (inert for this artifact — it has no audio encoder), `modelFd` (an alternative to `modelPath`, avoids a path-length limit), `maxInputLength` (the production path never sets it, so the engine picks its default signature set).

**A tenth knob that is not in `EmbeddingEngineConfig` at all:** `Backend.CPU(threadCount)`. `EmbeddingEngine.initialize()` validates it (`> 0`, else `-1`) and passes it as a trailing `int` to `nativeCreateEmbeddingEngine`. The production mapping in `EmbeddingBackend.kt:357` is `ResolvedBackend.Cpu -> LmBackend.CPU()` — **no thread count**, so `-1`, so the runtime decides.

**Not exposed anywhere in 0.19.1:** a thread count for the **vision** stage. `initialize()` asks `getThreadCount()` on the main backend and on the audio backend only. Vision CPU thread control requires a rebuilt artifact or direct use of the LiteRT C API.

### 2.1 `EmbeddingOptions` — the per-call knobs, which are the interesting ones

```
EmbeddingOptions(normalize, insertSpecialTokens, outputSize, visionTokensPerImage)
```

All four are boxed/nullable and marshalled into a stack options struct at `sp+0x60` in `nativeComputeEmbedding`, with optional hashtags. Layout recovered from `0x693960–0x6939dc`:

| Offset | Field |
|---|---|
| `+0x00` | `normalize` (bool) |
| `+0x01` | `insertSpecialTokens` (bool) — read at `[x21+1]` in the batch loop, gates per-item prompt wrapping |
| `+0x08` / `+0x0c` | `visionTokensPerImage` value / has-value |
| `+0x10` / `+0x14` | `outputSize` value / has-value |

`DoCompute` opens with exactly this check (`0x8b9e44`):

```
ldrb w9, [x2, #0xc]     ; visionTokensPerImage.has_value
cbz  w9, 0x8b9e58       ; absent -> skip
ldr  w8, [x21, #8]      ; value
cmp  w8, #0
b.le -> "vision_tokens_per_image must be positive, got: ..."
```

**This is the single most useful fact in the report for experimentation:** you can change the vision token budget **per call**, with no engine reopen, no weight change, no rebuild. `EmbeddingOptions` is ignored by the production path today.

---

## 3. The vision token budget: real, clamped, and load-bearing

### 3.1 What the binary proves

- The request is validated per call against `> 0` and against a **model-declared ceiling** (`0x927680`): the model's max must be positive, and the requested value `) must not exceed vision_tokens_per_image (`.
- A **minimum** exists: `min_vision_tokens_per_image must be non-negative, got: ` (`0x927764`). It is non-negative, so zero is legal — a vision encoder can be asked for *no* soft tokens.
- The engine can be interrogated without loading weights: `nativeMaxVisionTokenBudget` (exported, surfaced as `ModelInfo.maxVisionTokenBudget()`), alongside `visionSignatureSelection()`, `signatureSelection()` and `isDynamicContext()`.
- The budget is a patch/resize input, not a post-hoc reshape. Settings carry `num_patches` (`Vision num patches` logged at `0x9a3988`), a shrink factor, and a resize loop (`0x1028400`) that computes `num_patches = (w / patch) * (h / patch)` (`sdiv`/`sdiv`/`mul` at `0x1028488`) and then **iteratively shrinks the image** until `num_patches` fits `max_num_patches`, logging `patches to fit the max_num_patches: `; the failure string is `Resizing exceeds max patches.`
- `Multi-signature vision models require patch_num_shrink_factor to be set.` — so a bundle **may** carry several vision encoder graphs at different resolutions, and the runtime needs the shrink factor to map tokens↔patches.

### 3.2 What that means for 35 / 70 / 140

Two mechanisms are interleaved and the binary alone cannot say which dominates:

- **Mechanism A (patching):** fewer tokens → smaller `max_num_patches` → smaller resized image → vision tower FLOPs fall roughly with **area**, i.e. quadratically in linear dimension. 70→35 would be a ~4× reduction *in the vision tower*.
- **Mechanism B (signature snapping):** if only discrete vision signatures ship (the upstream reading says the bundle ships **two** token values), a request for 35 is either rejected, clamped to the nearest supported value, or served by a graph at 70 with only 35 soft tokens consumed — in which case the tower cost is **unchanged** and you only save the 35-token text prefix.

**Mechanism B is the outcome to fear, and it is cheap to rule out.** The deciding experiment is 30 lines of code (§5, experiment 1 combined with `visionSignatureSelection()`). Until it runs, treat "lower the token budget" as **promising but unverified**, and do not quote a 4× figure.

### 3.3 Is 70 real?

70 is a value the *caller* passes; the shipped engine-level default is `null`, which the runtime resolves itself. Whether the resolved value is 70 is written to logcat by two strings in the binary: `MaxVisionTokensPerImage: ` (`0x9c0d9c`, printed only when the executor settings carry it) and `vision_tokens_per_image is set, but the model does not contain a vision encoder. Image inputs will not be supported.` **Read the value out of logcat rather than inferring it.** Evidence class: string + control flow, high confidence that the log exists; the *value* is unmeasured.

---

## 4. Weight layout, dequantisation, and the persisted caches

### 4.1 The runtime is fully int4-blockwise capable

- `litert_get_block_wise_quantization` and `litert_get_per_channel_quantization` are both in the LiteRT C API surface baked into this `.so`.
- `EMBEDDING_LOOKUP: Use external weights for blockwise quantization.` and `BlockwiseQuantization block_shape entries must be positive.`
- `kTfLiteInt4` / `kTfLiteInt2` appear throughout tensor-type checks; `INT2 and UINT2 data types are not supported for prepacked tensors.`
- ML Drift shaders contain `expand_int4_to_int8`, `int4`/`uint4` vector loads and `dequantize_to_`.

**Consistent with the artifact:** 387,710,976 B over ~440 M parameters ≈ 0.88 B/param, which is int4 weights plus per-block fp16 scales. So **the shipped file is already the compressed form.** There is no "switch the model to int4" lever left — that is done.

### 4.2 There is no prepacked model artifact to prefer

The C API surface contains `litert_create_compiled_model`, `litert_run_compiled_model*`, `litert_compiled_model_resize_input_tensor` — and **no `litert_serialize_compiled_model`**. There is nothing to export and reload at the model level. Persistence in this stack is **delegate-internal**, with two distinct caches:

| Cache | Artifact filename | Scope |
|---|---|---|
| ML Drift weight cache | `_mldrift_weight_cache.bin` (`0x1069d5`) | dequantised/prepacked GPU-resident weights |
| ML Drift program cache | `_mldrift_program_cache.bin` (`0x10fb51`) | compiled OpenCL programs / shader pipelines |
| XNNPACK weight cache | (CPU path) `XNNPack weight cache loaded from '%s'.` / `written to '%s'.` | packed CPU weights |

Both ML Drift caches are keyed on a `serialization_dir`, are gated on a non-null `model_cache_key` (`` `model_cache_key` cannot be null. ``), and log `Setting serialization dir: ` when armed. The ML Drift delegate also exposes `serialize_program_cache` and `weight_cache_fd`/`program_cache_fd` knobs.

### 4.3 The 2.1 GiB transient: hypothesis, not finding

A plausible chain is: 388 MB of int4 file → read into memory → flatbuffer parse → per-weight int4→fp16 expansion on the GPU path → arena allocation for the largest selected signature. int4→fp16 is a 4× blow-up, so a ~0.9 GB expanded weight set plus parse buffers plus arena can reach ~2 GiB transiently and then release.

**I could not prove this statically.** It is also not obviously *removable*: if the caches are working, the second open should be much cheaper, and if they are not, the fix is the `cacheDir` wiring (table entry L4), not the model. The distinguishing test is the presence of the two `_mldrift_*` files under the app's cache directory — one `Get-ChildItem`, listed as experiment 2.

**Note the app already builds a well-keyed cache directory** (`Slots.kt:207–222`): `lm-cache/<modelHash>/<runtimeVersion>-<fingerprintHash>-<text>-<vision>`. That is a better key than most. Whether the native side consumes it is the open question.

---

## 5. Every lever found

Effect sizes are **estimates from structure**, not measurements, unless the row says otherwise. Confidence is about the *mechanism*, not the size.

| # | Lever | What it touches | Evidence class | Expected effect | Risk | Exact confirming experiment | Confidence |
|---|---|---|---|---|---|---|---|
| **L1** | `EmbeddingOptions(visionTokensPerImage = k)` for k ∈ {min, 35, 70, 140} | vision patch budget → resize → tower FLOPs, and soft-token count → text prefix | disassembly (`0x8b9e44`, `0x927680`) + string | **Largest single model-side lever if Mechanism A holds.** Potentially ~2–4× on the tower; zero if signatures snap | Retrieval degradation; possible rejection if k outside [min,max]; vectors no longer comparable across k | §6 experiment 1 | mechanism **high**, effect **low** |
| **L2** | `visionBackend = GPU` while `text = GPU` (app currently runs text on CPU for images) | which device executes the 130M transformer stage of every image | app source (`EmbeddingBackend.kt`) + this runtime reads both names | Large: removes a CPU stage from every image | GPU memory: engine must hold both stages | §6 experiment 3 | mechanism **high**, effect **medium** (already suspected in the ledger) |
| **L3** | `Backend.CPU(threadCount = n)` on the CPU fallback | XNNPACK/TFLite thread pool for the CPU path | disassembly (`initialize()` → trailing int) + `num_threads > 0`, `NumThreads(CPU only): ` | Matters only for the **17 s** CPU path; could cut it several-fold | Thermal; CPU contention with the decode lane | Instrumented CPU-image run at n ∈ {4, 6, 8} | **high** that the knob exists; effect unmeasured |
| **L4** | Verify `cacheDir` reaches the ML Drift `serialization_dir` | persisted dequantised weights → kills the 2.1 GiB transient and the 24 s cold open | string + settings struct, wiring **unproven** | Large on *open*, ~zero on steady-state invoke | Cache poison across runtime/SoC changes (the app's key already handles this) | §6 experiment 2 | **medium** |
| **L5** | Persisted **program** cache across process restarts | OpenCL program/shader compilation | same as L4, `_mldrift_program_cache.bin` | Removes repeat shader compilation; the 24 s cold text open is a plausible victim | Stale programs after driver update — keyed cache mitigates | Same as experiment 2, plus record open time on run 1 vs run 5 | **medium** |
| **L6** | Keep one engine alive for the whole run (already done) | per-open setup | disassembly: no per-invoke construction | Already captured; **nothing left here** | — | n/a — verify by confirming open count == 1 in logs | **high** (negative) |
| **L7** | `maxInputLength` small (e.g. 128) | number/size of loaded text signatures, arena, KV | `max_input_length` cap strings | Small on latency, positive on memory. Note: image soft tokens consume this capacity too | Truncation of long text queries | Set 128, confirm queries still fit | **high** (mechanism) |
| **L8** | `activationDataType` | numeric precision of GPU activations | enum incl. `INT8`, `Unsupported activation data type:` | fp16 is the fast correct-ish choice; INT8 may or may not have ML Drift kernel coverage; **fp16 is documented as unsafe for this model family** | NaN / silently degraded vectors with fp16; unsupported int8 graphs | Compare 1.6–1.9 s fp16 against fp32 and verify vector sanity | **high** (mechanism), effect **low** |
| **L9** | `computeEmbeddingBatch` | nothing | disassembly, both layers | **Zero.** Dead lever | Wasted work | none — do not pursue | **very high** (negative) |
| **L10** | `computeEmbedding(listOf(img1…imgN))` | nothing; changes semantics | disassembly `0x8b9e1c` modality switch | **Negative** — one joint vector, not N | **Correctness**: silently wrong index | none — do not pursue | **very high** (negative) |
| **L11** | `outputSize = 256` | post-encoder truncation only | `output_size cannot be larger than default output embedding size (`, truncation after encode | **Zero on compute.** Do not expect speedup | Recall loss | none | **high** (negative) |
| **L12** | Concurrency: two engines, or overlapping invokes | GPU is one device; app serialises on `synchronized(model)` | app source | **Zero or negative.** Time-slicing, not speedup | Memory: 0.88 GiB per vision engine | none on a single GPU | **medium** (negative) |
| **L13** | Native JPEG decode of the 512-px q90 thumbnail + native resize | preprocessing inside the invoke | `bad JPEG`, `Resize image from `, `Failed to resize image.` | Small (tens of ms): the input is already 512 px, not 12 MP | None | Feed q75 vs q90 vs 384 px and diff invoke time | **medium** |
| **L14** | **The ~2 s per asset outside the invoke** | decode lane, JPEG re-encode at q90/512, vector upsert, quantum scheduling | arithmetic on the supplied baseline + app source | **Largest of all.** 3.8 s e2e vs 1.6–1.9 s invoke | None technical; touches the pipeline, not the model | Per-stage timings (`CpuStages.record` already exists: `embed.image.decode`, `embed.image.invoke`) — read the distribution | **high** (by subtraction) |
| **L15** | XNNPACK weight cache | CPU-path packed weights | `XNNPack weight cache loaded from '%s'.` | Removes repeat packing on the CPU path | same as L4 | Same file check on a CPU run | **medium** |
| **L16** | ML Drift GPU priority (`high`/`low` command queue) | queue priority hint | `Using high priority for GPU accelerator.`, `cl_khr_priority_hints` | Neutral on an idle device; may reduce tail jitter while the UI runs | Little | Compare p50/p95 with the gallery UI active | **low** |

### Batch geometry, asked and answered (N = 1, 2, 4, 8)

There is **no N**. Because both batch layers are loops, N images means N sequential `DoCompute` calls on one engine, one after another, each allocating nothing new. Consequences:

- **Latency is exactly linear** in N. No amortisation to discover.
- **Memory is flat in N** (the arena is per-invoke and reused), so the 0.88 GiB vision figure does not multiply with batch size.
- **The only way to multiply memory is N concurrent engines** — 0.88 GiB × N — and that buys no throughput on a single GPU.
- Therefore "find where N stops fitting" has no interesting answer: at N ≥ 2 nothing improves, and the memory curve never rises. **Batch geometry is a non-question in this runtime.**

---

## 6. Irreducible vs removable

### Irreducible (the model, given one image and the current budget)

- One vision-tower forward at the selected resolution. Scale it by the budget (L1) or not at all.
- One transformer forward over (soft tokens + special tokens), on whichever backend you selected (L2).
- One mean-pool/normalise to a 768→256 vector.
- Native JPEG decode + resize of the supplied bytes at whatever resolution the graph demands.

Rough shape of the 1.6–1.9 s (an **estimate from structure, explicitly not measured**): vision tower ~1.0–1.3 s, text prefix over ~70 soft tokens ~0.3–0.5 s (anchored on the measured 188 ms p50 for a short text query, which is a smaller sequence), preprocessing ~0.05–0.1 s. §7 experiment 1 is designed to replace this estimate with two numbers.

### Removable (runtime setup and surroundings)

- **Engine open cost** — 24 s cold, 2.1 GiB transient. Cache-wiring question (L4/L5). This is *setup*, not inference; it buys nothing per image today because the engine is already long-lived, but it is the difference between a usable and unusable restart.
- **The ~2 s per asset outside the invoke** (L14). Bigger than any model-side lever.
- **The CPU stage inside every image** if the plan still routes text to CPU for images (L2).
- **The CPU fallback's 17 s** via thread count (L3).

### Explicitly not removable

- Per-invoke setup. Already zero (§1.3).
- Batching. Does not exist (§1.2).
- Output truncation. Free already (§L11).
- Weight compression. Already int4 (§4.1).
- Prepacked artifact. Does not exist in this API (§4.2).

**Sharpest honest statement of the ceiling:** with the current 70-token budget and GPU vision, ~1.3 s/image of the 1.6–1.9 s looks like real model work. Getting to ~1.5 s/image end-to-end is a plumbing problem. Getting below ~1 s/image requires L1 to actually shrink the patch grid — and that is exactly the thing the binary cannot promise and a 30-line experiment can settle.

---

## 7. The three experiments a device run should do next, ranked

### Experiment 1 — Ask the model its budget, then sweep it (highest value, ~1 hour)

**Why first:** it is the only lever that touches the dominant term, it needs no rebuild or new artifact, and it simultaneously kills the largest uncertainty in this report (does the budget shrink the tower, or just the prefix?).

Step 1 — enumerate what the artifact actually supports. This is a pure metadata read, no inference, and it does not load weights:

```kotlin
val info = ModelInfo.from(modelPath)          // static factory; nativeCreateModelInfo
Log.i("TAG", "type=${info.modelType}")
Log.i("TAG", "maxVisionTokenBudget=${info.maxVisionTokenBudget()}")
Log.i("TAG", "visionSignatures=${info.visionSignatureSelection().toList()}")
Log.i("TAG", "maxContextTokens=${info.maxContextTokens()}")
Log.i("TAG", "dynamic=${info.isDynamicContext()} minRuntime=${info.minRuntimeVersion()}")
Modality.entries.forEach {
    Log.i("TAG", "backends($it)=${info.supportedBackends(it)}")
}
val emb = info as ModelInfo.Embedding
Log.i("TAG", "dim=${emb.dimension()} embeddingSignatures=${emb.signatureSelection().toList()}")
info.close()
```

Record the **count** of vision signatures. One ⇒ Mechanism B (clamping), and L1 is small. Several ⇒ Mechanism A is live.

Step 2 — sweep, one engine, one image set, per-call options so nothing else changes:

```kotlin
val img = InputData.Image(bytes)                    // same bytes every run
for (k in listOf(minBudget, 35, 70, 140)) {
    val opts = EmbeddingOptions(visionTokensPerImage = k)   // normalize untouched
    repeat(3) { e.computeEmbedding(listOf(img), opts) }    // warm
    val t = measureNanoTime { repeat(10) { e.computeEmbedding(listOf(img), opts) } }
    Log.i("TAG", "k=$k  ${t / 10 / 1_000_000.0} ms  vec=${vectorHash(...)}")
}
```

Also run a **text-only** invocation of ~70 tokens and subtract: that isolates the transformer term from the tower term, converting the estimate in §6 into a measurement.

**Pass/fail:** latency falls materially from 70→35 *and* top-10 retrieval on a fixed probe set holds within tolerance. If latency is flat, the tower is not budget-driven: stop, and move L1 to "closed".

### Experiment 2 — Prove whether the persisted caches exist (5 minutes, decides 2.1 GiB and 24 s)

After a full engine open with the production `cacheDir`, list the directory:

```powershell
adb shell run-as app.luma.gallery find files -name '_mldrift_*' -o -name '*weight_cache*'
```

Then open the engine twice in one process run, and once more after a process restart, logging `elapsedRealtime` around `initialize()` each time, plus `adb shell dumpsys meminfo app.luma.gallery:ml` at the peak.

**Interpretation:**
- `_mldrift_weight_cache.bin` **and** `_mldrift_program_cache.bin` present, and open #2 is much faster ⇒ the caches work; the 2.1 GiB transient is arena/parse and is *not* the cache's job. Stop looking here.
- Files absent ⇒ `cacheDir` is **not** reaching `serialization_dir`. That is a bug worth fixing, and it explains both the transient and the 24 s. The fix is a config/wiring change in this repo or an upstream issue — **not** a rebuilt native artifact.
- Files present but open #2 is equally slow ⇒ the transient is arena allocation for the largest selected signature; attack it with L7 (`maxInputLength`), not with caching.

### Experiment 3 — Close the 3.8 s → 1.6 s gap before optimising the model (cheapest large win)

The app already records `CpuStages` for `embed.image.decode` and `embed.image.invoke`. Dump the per-asset distribution over ~500 assets:

```powershell
adb logcat -s LumaIndex | Select-String 'EmbedImage invoke|EmbedImage done'
# or read the CpuStages rings the pipeline already keeps
```

Sum the stages against the 3.8 s wall clock. If decode + JPEG-encode + upsert is ~2 s, then:

- reduce `encodedForEmbedding` from 512 px / q90 (`ImagePrep.kt:75–83`) — the native side re-decodes and re-resizes anyway, so a smaller, cheaper thumbnail may be free in vector quality and cheaper in bytes;
- overlap the decode lane with the invoke lane rather than serialising on the quantum.

**Why this outranks re-testing the backend split:** L2 (text=CPU→GPU for images) is already known and already in the ledger. L14 is the same size of prize and is currently unquantified.

---

## 8. What I could not determine without the device

1. **The split of the 1.6–1.9 s between vision tower and text prefix.** Needs experiment 1. Everything in §6's shape estimate is inference.
2. **How many vision signatures the `.litertlm` actually contains**, and therefore whether 35 is honoured or clamped. The artifact is download-on-demand and is not in this tree (I searched it: the only model present is `google-face/fssd_25_8bit_v1.tflite`). `visionSignatureSelection()` answers it in one call.
3. **The tokens→patches formula.** It depends on `patch_num_shrink_factor`, which lives in model metadata. I proved the *code path* (`0x1028400` computes patches from resized dimensions and shrinks until it fits) but not the coefficient.
4. **Whether `cacheDir` reaches ML Drift's `serialization_dir`.** Plumbed to the settings struct; the copy into delegate options is not statically visible to me in reasonable time. Experiment 2 is decisive and takes five minutes.
5. **Whether the 2.1 GiB transient is int4→fp16 expansion or arena allocation.** Both are consistent with the strings; only instrumentation separates them.
6. **Whether INT8 activations have ML Drift kernel coverage for this graph.** The enum and the shader helpers exist; per-op coverage for a conv-heavy vision encoder does not follow.
7. **Any on-device latency, memory or vector-quality number.** Nothing in this report is a measurement.

---

## 9. Reproducing this analysis

```powershell
# AAR from the Gradle cache
$aar = Get-ChildItem "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1\com.google.ai.edge.litertlm\litertlm-android\0.19.1\*\*.aar"
Expand-Archive $aar -DestinationPath litertlm
# liblitertlm_jni.so (arm64-v8a): 22,692,856 B
# SHA-256 1b2a020e948136e5560703ab85600d0b6bc39e34223f6c0fa6fb30d454316bd5
```

ELF facts: AArch64, no `.symtab` (RTTI strings survive in `.data.rel.ro`, which is how the vtable was found), `.text` at `0x68d480` size `0xe4bdc4`, `.rodata` at `0x40e00` size `0x29d93c`, and sections are mapped identity so file offsets equal virtual addresses outside `.data`.

Tools: `lief` (sections, relocations, dynamic symbols), Capstone 5 (`CS_ARCH_ARM64`) for a whole-`.text` ADRP+ADD scan to resolve string cross-references, `javap` from the RE-lab JDK 25 for the Kotlin/Java surface. `EmbeddingEngineImpl`'s vtable was recovered by walking the RTTI: name at `0x1bda18` → typeinfo at `0x1509e10` → vtable base `0x1509d78`, slots `0x00…0x40`.

**Exported embedding symbols and sizes** (from `.dynsym`, so these are authoritative function extents):

| Symbol | Address | Size |
|---|---|---|
| `nativeCreateEmbeddingEngine` | `0x692a94` | 2964 |
| `nativeComputeEmbedding` | `0x6938fc` | 508 |
| `nativeComputeEmbeddingBatch` | `0x693c24` | 756 |
| `nativeEmbeddingDimension` | `0x692a64` | 32 |
| `nativeEmbeddingSignatureSelection` | `0x692a84` | 16 |
| `nativeDeleteEmbeddingEngine` | `0x6938f0` | 12 |

### Confidence legend

| Label | Meaning |
|---|---|
| **very high** | Exported symbol bounds or a straight-line disassembly read; reproducible by anyone with the same AAR |
| **high** | Disassembly plus corroborating strings, or a validated API contract |
| **medium** | Strings and structure agree, but the wiring between two layers is not visible |
| **low** | Mechanism plausible from names alone; could be dead code |
| **negative** | Proven absent or proven useless — treat as closed |

Anything phrased "I think" in this document is labelled an estimate and is not evidence.
