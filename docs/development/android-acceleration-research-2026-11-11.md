# Android acceleration research - GPU / NPU / TPU for embeddings and vision

> **Historical research (11 November 2026).** The current state, configuration, measurements and
> dead ends are owned by
> [`research/embedding-acceleration/`](../research/embedding-acceleration/README.md). This file
> remains the earlier external-evidence survey.

Date: 11 November 2026. Targets: Pixel 9 (Tensor G4, Mali-G715, API 37) and Pixel 11 Pro
(Tensor G6). Shipped runtimes: LiteRT 2.3.0, LiteRT-LM 0.18.0, MediaPipe tasks-vision 1.1.0,
ONNX Runtime 1.31.0.

Scope: documentation and external evidence only. **No code was changed, no Gradle was run, and no
device measurement was taken for this document.** Nothing here is a speedup claim; §5 is the
experiment that would produce one.

Read with:
[acceleration-probe-2026-11-11.md](acceleration-probe-2026-11-11.md) (what the Pixel 9 binaries
actually contain), [gpu-embedding-2026-11-11.md](gpu-embedding-2026-11-11.md) (the current
implementation and bake-off), [model-scan-2026-11-11.md](model-scan-2026-11-11.md),
[../architecture/ml-runtime.md](../architecture/ml-runtime.md), [../features/ml.md](../features/ml.md).

---

## 0. How to read the evidence

Every claim below carries one of these labels. They are not decoration; the whole point of this
document is that "supported" and "measured" are different things.

| Grade | Meaning |
|---|---|
| **Google-doc** | Stated on a current `ai.google.dev` / `developer.android.com` page, quoted. |
| **Google-source** | Read from the shipped source of LiteRT / LiteRT-LM (field names, enum values). |
| **Google-bench** | A number published by Google with a stated device and method. Still not our device. |
| **Local-RE** | Read out of the installed APK or the Pixel 9 by the acceleration probe. |
| **Third-party** | A GitHub issue, model card or forum post by someone else, with a device named. Anecdote, not proof. |
| **Inferred** | My reasoning from the above. Not executed, not proven. |
| **Unverified** | Could not check. Listed in §9. |

Three facts frame everything:

1. **The Pixel 9 has no supported NPU path at all.** Google's Tensor SDK supports Tensor G5 and G6,
   not G4 (§3.3). The EdgeTPU HAL that the probe found running is not reachable by a third-party app.
2. **The GPU path is OpenCL over ML Drift, and it is one manifest line away from failing silently.**
   LiteRT-LM's own docs require `<uses-native-library>` declarations for `libOpenCL.so` and
   `libvndksupport.so`; this app declares neither (§2.2, verified by search of every manifest).
3. **The 3.2 s/photo baseline is almost certainly not dominated by the vision encoder.** Google's
   published per-image vision latency is 41–148 ms depending on backend and device (§5.1). Even
   allowing for a weaker phone, most of the 3.2 s is somewhere else. **Fixing the delegate before
   finding that "somewhere else" risks a large engineering effort for a 1.2× win.**

---

## 1. LiteRT GPU delegate, done right

### 1.1 Which artifact

Google's current GPU page is explicit:

> "**Kotlin users**: Add the `com.google.ai.edge.litert:litert-gpu` Maven package to bundle the
> Android GPU Accelerator (`libLiteRtClGlAccelerator.so`) with your app."
> — <https://ai.google.dev/edge/litert/next/gpu>

and the Kotlin getting-started page:

> "Add the LiteRT Maven package to your Android project (and optionally include `litert-gpu` if your
> app uses GPU acceleration) … `implementation 'com.google.ai.edge.litert:litert-gpu:2.3.0'`"
> — <https://ai.google.dev/edge/litert/next/android_kotlin>

The artifact name `libLiteRtClGlAccelerator.so` is the giveaway: **Cl** = OpenCL, **Gl** = OpenGL.

**This app does not have it.** `gradle/libs.versions.toml:122` declares only
`com.google.ai.edge.litert:litert`; `core/ml/build.gradle.kts:27-30` pulls `litert`, `litertlm-android`,
`mediapipe-tasks-vision`, `onnxruntime-android`. The probe found no `libLiteRtClGlAccelerator.so`,
no `libLiteRtGpuAccelerator.so` and no `libLiteRtDispatch*.so` in the APK (probe §3).

There is one counter-signal that keeps this from being a certainty: the probe found
`LiteRtStaticLinkedAcceleratorGpuDef` inside `libLiteRt.so` (probe §3.1). A static GPU accelerator
*definition* is present, so the AAR may be built with GPU statically linked and the separate `.so`
may be unnecessary. The 8-byte symbol size and the absence of any ML Drift kernel-size payload in a
5.6 MB `libLiteRt.so` (against 14 MB for MediaPipe's `libmediapipe_tasks_jni.so`, which does contain
ML Drift) argue the other way.

**Verdict:** unresolved, and cheap to settle. Add `litert-gpu:2.3.0` and read logcat for the
accelerator registry lines (§5.8). Until that is done, **every "GPU" result from
`LiteRtRunner(gpu = true)` is unproven** — `CompiledModel.Options` defaults
`autoFallbackToCpu = true` (Google-source, `Model.kt`), so a failed GPU compile produces a working
CPU model with no exception.

### 1.2 Selecting the delegate: CompiledModel, not Interpreter

Two APIs exist. Google's 2026 docs lead with `CompiledModel`:

> "LiteRT simplifies the process of using GPU acceleration by allowing users to specify the hardware
> acceleration as a parameter when creating a Compiled Model (`CompiledModel`)."
> — <https://ai.google.dev/edge/litert/next/gpu>

The app already uses it (`backend/Backends.kt:102-107`):

```kotlin
CompiledModel.create(path, CompiledModel.Options(if (gpu) Accelerator.GPU else Accelerator.CPU))
```

That is the correct shape. The Interpreter + `GpuDelegate` path is the legacy one
(<https://ai.google.dev/edge/litert/android/gpu>) and buys nothing here — a third-party wrapper
measured them as the same delegate with the same performance, sometimes slower on CompiledModel
(§6). Stay on `CompiledModel`.

`CompiledModel.Options` (Google-source, `litert/kotlin/.../Model.kt`, main branch) is where all the
real knobs live and **the app currently sets none of them**:

| Field | Values | Why it matters here |
|---|---|---|
| `Options(vararg Accelerator)` | `CPU`, `GPU`, `NPU` — an ordered set | Fallback chain. `Options(NPU, GPU)` is the documented NPU-with-GPU-fallback idiom. |
| `autoFallbackToCpu` | default `true` | **Silent CPU fallback.** `disableAutoFallbackToCpu()` exists but is marked `@VisibleForTesting`. |
| `gpuOptions.precision` | `DEFAULT`, `FP16`, `FP32`, `FP16_WITH_FP32_ACCUM` | §1.4 |
| `gpuOptions.serializationDir` | path | §1.5 |
| `gpuOptions.modelCacheKey` | unique token per model | §1.5 |
| `gpuOptions.serializeProgramCache` | bool | Cache compiled OpenCL programs. |
| `gpuOptions.serializeExternalTensors` | bool | Cache converted weights. |
| `gpuOptions.backend` | `AUTOMATIC`, `OPENCL`, `OPENGL` (`WEBGPU` deprecated → `AUTOMATIC`) | Pin to `OPENCL` when diagnosing. |
| `gpuOptions.priority` | `LOW`, `NORMAL`, `HIGH` | Lower priority = fewer frame stalls, slower load (see §6, issue #4315). |
| `gpuOptions.constantTensorSharing` | bool | Reduces GPU memory for shared constants. |
| `cpuOptions.numThreads` | int | The CPU path's biggest untuned lever (§5.9). |
| `cpuOptions.xnnPackWeightCachePath` | path | The XNNPACK cache the probe found already warm (probe §4). |
| `lastNativeInferenceDurationNanoseconds` | read-only | Native invoke time, excludes marshalling. Use this, not wall clock, to split costs. |

### 1.3 OpenCL, not Vulkan

Google's supported-backend table:

> "| Android | OpenCL + OpenGL |"
> — <https://ai.google.dev/edge/litert/next/gpu>

and LiteRT-LM made this explicit in October 2026:

> "feat: default Android GPU accelerator to OpenCL/OpenGL and make WebGPU opt-in … only include
> WebGPU … when explicitly requested via `--copt=-DLITERT_USE_WEBGPU_ACCELERATOR` …"
> — PR #4327, <https://github.com/google-ai-edge/LiteRT-LM/pull/4327>

This matches the probe exactly: `MlDriftClBackend::InitEnvironment`, `libOpenCL.so` +
`libOpenCL-pixel.so` loader strings, no `MlDriftVulkan` in `liblitertlm_jni.so`, and Mali-G715
Vulkan 1.4 present but unused (probe §2, §3.2). **Vulkan is a dead end on Android in this stack.**
The probe's path G stands.

### 1.4 fp16 vs fp32

Google-doc, on quantized models: "the GPU backend only supports floating-point execution … Constant
tensors are de-quantized once into the GPU memory" (<https://ai.google.dev/edge/litert/performance/gpu>).
So an int8-weight graph is already running as float on the GPU; the precision knob only picks the
float width.

The app's model declares `prefer_activation_type=fp16` on the vision-encoder section (probe §4.1),
so **the file itself asks for fp16** — `Precision.DEFAULT` may already resolve to fp16.

Third-party counter-evidence on fp16, from the LiteRtLmSharp maintainer's release notes:

> "`ActivationDataType` defaults to `Float32` (it was `null`, the runtime's choice: F16 for the text
> executor on GPU). F16 corrupts structured output (digits, dates, JSON) on the GPUs we measured, and
> on a desktop GPU it is no faster: gemma-4-E2B on an RTX 3080 decodes 113 tok/s with F16 and 117
> with F32 … On a Moto G100 (Adreno 650) F32 decodes about 5% slower, doubles the time to first
> token and uses about 150 MB more RAM."
> — <https://github.com/OrihuelaConde/LiteRtLmSharp/releases>

**Verdict:** for *embeddings*, fp16 is acceptable if — and only if — the parity gate passes
(cosine ≥ 0.995, probe §8). Fp16's documented failure mode is on structured *decoding*, not on
vector output, so the risk is lower here than for a chat model. Do not "upgrade" to fp32 expecting
speed; it costs memory and time and buys accuracy you have not shown you need. Measure both once,
with the gate.

### 1.5 Shader / compile caching

Google-doc:

> "The GPU delegate feature allows you to load from pre-compiled kernel code and model data
> serialized and saved on disk from previous runs. This approach avoids re-compilation and can
> reduce startup time by up to 90%."
> — <https://ai.google.dev/edge/litert/performance/gpu>

with three rules quoted verbatim:

- "Store the serialization data in a directory that is not accessible to other apps. On Android
  devices, use `getCodeCacheDir()`"
- "The model token must be unique to the device for the specific model. You can compute a model
  token by generating a fingerprint from the model data using libraries such as
  `farmhash::Fingerprint64`."
- "Use of this serialization feature requires the OpenCL SDK."

Mapping to code: `gpuOptions.serializationDir = context.codeCacheDir` ,
`gpuOptions.modelCacheKey = <farmhash or sha of model>`, plus `serializeProgramCache = true`.
The project's own rule already says the cache must be keyed by
`(model hash, runtime version, Build.FINGERPRINT)` (`ml-runtime.md` §2.1) — that matches Google's
invalidation set for NPU caches ("vendor compiler version changed; Android build fingerprint
changed; model changed; options changed") and is the right policy for GPU too.

For LiteRT-LM the equivalent is one field: `EmbeddingEngineConfig.cacheDir` /
`EngineConfig.cacheDir` — "Optional: Pick a writable dir. This can improve 2nd load time."
(<https://ai.google.dev/edge/litert-lm/android>). Two third-party gotchas:

- "A cache directory that does not exist fails engine creation … `InvalidArgument` ('Cache directory
  does not exist or is not writable')" — LiteRtLmSharp, v0.18.0.
- "GPU caches written by an older runtime are rebuilt automatically on the first load (one slower
  load)" — same source. So a runtime bump costs one cold load; budget for it.

**The app passes no `cacheDir`** (`Slots.kt:142-146` sets only `modelPath`, `backend`,
`visionBackend`). That is a free win and a prerequisite for any honest cold-vs-warm comparison.

### 1.6 Warm-up

No Google page states a warm-up count. What is known:

- The first GPU invoke includes program build and weight conversion. Issue #4315 logs
  `Initializing OpenCL-based API from serialized data.` as a distinct 2 s phase inside engine init.
- `CompiledModel.run()` **only enqueues**. A third-party Pixel 8a measurement found
  "17.1 s enqueue + 61.2 s readback" for a workload whose `run()` timing suggested a 4.4× win that
  did not exist (§6). Warm-up therefore must include a readback, not just `run()`.

**Verdict:** the existing gate (3 warm-ups, then p50/p95 over ≥ 20 invokes, probe §8) is correct and
already stricter than anything Google publishes. Keep it. Add: warm up the *readback* path too, and
report `lastNativeInferenceDurationNanoseconds` alongside wall clock so a slow pre/post step cannot
hide inside "GPU time".

### 1.7 Graph limitations — the part that decides this

Google's supported-op list is short and CNN-shaped (`ADD`, `CONV_2D`, `DEPTHWISE_CONV_2D`,
`FULLY_CONNECTED`, `MUL`, `SOFTMAX`, `RESHAPE`, `STRIDED_SLICE`, `SUB`, …) and includes this warning:

> "If some of the ops are not supported by the GPU delegate, the framework will only run a part of
> the graph on the GPU and the remaining part on the CPU. Due to the high cost of CPU/GPU
> synchronization, a split execution mode like this often results in slower performance than when
> the whole network is run on the CPU alone."
> — <https://ai.google.dev/edge/litert/performance/gpu>

Google's own model-support table shows what that means for transformers
(<https://ai.google.dev/edge/litert/next/gpu>, Galaxy S24):

| Model | Delegation | GPU ms |
|---|---|---|
| `torchvision_mobilenet_v3_small` | Fully delegated | 2.3 |
| `hf_distilbert` | **Partially delegated** | 13.7 |
| `timm_pvt_v2_b1` (ViT) | **Partially delegated** | 73.5 |
| `torchvision_swin_tiny` (ViT) | **Partially delegated** | 164.4 |
| `torchvision_maxvit_t` (ViT) | **Partially delegated** | 194.0 |

Every transformer and ViT row is partially delegated. Every CNN row is fully delegated. That is the
single most relevant published fact for EmbeddingGemma's vision encoder, which the probe decompiled
as a **32-block transformer with zero convolutions** (probe §4.2).

Four specific hazards, in order of how much they should worry us:

1. **`STABLEHLO_COMPOSITE` is handled — but it used to cost a lot of memory.** The probe's open
   question #1 is answered by a Google commit:
   > "The embedding text encoder and the vision encoder are compiled for the GPU only
   > (`HwAccelerators::kGpu`), so they are always fully delegated to a single delegate. Set
   > `SetHintFullyDelegatedToSingleDelegate(true)` … Without the hint, `Subgraph::ModifyGraphWithDelegateImpl`
   > prepares all CPU kernels before delegation. `STABLEHLO_COMPOSITE::Prepare` calls
   > `AllocateTensors()` on each decomposition subgraph, which gives every `odml.rms_norm` /
   > `odml.rope` call its own CPU arena sized for the full sequence length. The GPU delegate then
   > replaces the composite nodes, but those arenas are never released."
   > — PR #3982, merged 14 Oct 2026, <https://github.com/google-ai-edge/LiteRT-LM/pull/3982>
   >
   > Measured on Windows/WebGPU: peak PrivateUsage at vision load ~2.44 GB → ~1.19 GB; steady state
   > ~2.81 GB → ~1.38 GB.

   Two conclusions. **(a)** The 224 RMSNorm composites do *not* partition the graph; the encoder is
   fully delegated. The probe's worst-case fear (CPU↔GPU ping-pong at every RMSNorm) is not what
   happens. **(b)** Before that fix, GPU vision loading allocated per-composite CPU arenas that were
   never freed. **That fix landed after 0.18.0 shipped (6 Oct 2026) and appears in 0.18.1
   (20 Oct) or later.** This app is on 0.18.0. On a phone with 718 MB free (probe §2), a
   ~2.4 GB peak is not a slowdown — it is an LMK kill or a hang. **This is the leading explanation
   for "a real image batch made no progress on GPU" on the Pixel 11 Pro** (features/ml.md, 11 Nov).
   Inferred, and testable in one build.

2. **ML Drift's maximum tensor rank is 4.** A third-party Pixel 8a port hit a hard compile failure on
   a rank-5 reshape: "ML Drift's maximum tensor rank is 4". The app's encoder is rank-4
   (`[1,1260,768]`, `[1,1260,12,64]`, probe §4.2), so this should not bite — but any re-export that
   adds a rank-5 tensor will fail at compile, not at run.

3. **BMM + broadcast `ADD` miscomputed.** Same model card: after fixing the rank issue it "miscomputed
   at both default and FP32 precision, which is the known BMM + broadcast-`ADD` bug"; pre-expanding
   the attention mask host-side from `[1,1,1,D]` to `[1,NH,1,D]` restored correlation 1.000000. The
   probe counted **66 `BATCH_MATMUL` and 422 `ADD`** in this encoder. Whether the shipped
   `.litertlm` already pre-expands its masks is unknown — **the parity gate is the only way to know,
   and it is now clearly not optional.**

4. **int8 dequant patterns.** 128 `QUANTIZE` + 224 `DEQUANTIZE` around int8 weights, with
   `prefer_activation_type=fp16` requested (probe §4.2). Google-doc says the GPU backend de-quantizes
   constants once and inserts quantization simulators between ops — so this pattern is supported by
   design, not by accident. `allowSrcQuantizedFcConvOps` exists in `GpuOptions` for the
   source-quantized FC/conv case.

### 1.8 Verdict for Q1

| Question | Answer |
|---|---|
| Artifact | `com.google.ai.edge.litert:litert-gpu:2.3.0` (docs). Add it; verify it loads. |
| API | `CompiledModel` + `Accelerator.GPU` — already correct. |
| Backend | OpenCL/OpenGL. Never Vulkan on Android. |
| Precision | Leave `DEFAULT` (model asks fp16); test `FP16` vs `FP32` once under the parity gate. |
| Caching | `serializationDir = codeCacheDir`, `modelCacheKey = farmhash(model)`, `serializeProgramCache`. Currently unset. |
| Warm-up | 3 warm-ups including readback; report native duration separately. |
| Biggest risk | Not graph partitioning — **0.18.0's composite-arena memory bug**, and silent CPU fallback. |

---

## 2. LiteRT-LM GPU backend

### 2.1 What `Backend.GPU()` actually is on Android

From the probe (Local-RE): `MlDriftClBackend::InitEnvironment`, `CreateInputBuffer`,
`CopyTensorToBuffer`, `MlDriftMixinTag` inside `liblitertlm_jni.so`; loader strings
`libOpenCL.so`, `libOpenCL-pixel.so`, `libOpenCL-car.so`; **no** `MlDriftVulkan`. Confirmed by
Google's own PR #4327 (§1.3). On Android, `Backend.GPU()` = ML Drift over OpenCL.

There are two accelerator delivery paths, and a failure in either is silent:

```
I litert : [gpu_registry.cc:114] Attempting to load GPU accelerator(libLiteRtGpuAccelerator.so).
I litert : [gpu_registry.cc:122] Dynamically loaded GPU accelerator(libLiteRtGpuAccelerator.so) registered.
I litert : [ml_drift_gpu_accelerator.cc:184] OpenCL not supported on this platform. Using WebGPU instead.
```

Those lines are from a real Pixel 7a (third-party, flutter_gemma #324) and they are the exact
sequence to grep for. Note the last line: **when OpenCL fails, LiteRT-LM falls back to WebGPU**, and
on Mali that fallback is catastrophic (§6).

### 2.2 Required native libraries — and the missing manifest lines

LiteRT-LM's Android guide is unambiguous:

> "On Android, to use the GPU backend, the app needs to request the depending native libraries
> explicitly by adding the following to your `AndroidManifest.xml` inside the `<application>` tag:
>
> ```xml
> <uses-native-library android:name="libvndksupport.so" android:required="false"/>
> <uses-native-library android:name="libOpenCL.so" android:required="false"/>
> ```"
> — <https://ai.google.dev/edge/litert-lm/android>

**Verified local fact: this app declares neither.** A search of every `AndroidManifest.xml` outside
`build/` (`app/src/main`, `app/src/debug`, `app/src/benchmark`, `core/ml/src/main`) returns zero
`uses-native-library` entries and zero `libOpenCL` references.

This is not a formality. On Android 12+ the app's linker namespace cannot `dlopen` a vendor library
just because it is listed in `/vendor/etc/public.libraries.txt`; the library must also be declared.
The probe's §2.1 correctly established that both loaders exist and are in `public.libraries.txt`, and
correctly stopped short of claiming `dlopen` succeeds. This is the missing condition.

The failure chain is documented on a Pixel, by a third party, in
<https://github.com/DenisovAV/flutter_gemma/issues/324>:

```
I litert : [gpu_registry.cc:114] Attempting to load GPU accelerator(libLiteRtGpuAccelerator.so).
I litert : [ml_drift_gpu_accelerator.cc:184] OpenCL not supported on this platform. Using WebGPU instead.
I tflite : Failed to load OpenCL library with dlopen: dlopen failed: library "libvndksupport.so" not found. Trying ICD loader.
I litert : signature=vision_280, subgraph_index=0, num_tensors=2502, num_ops=2245
```

…and then the Mali-G710 driver hard-froze compiling that 2245-op vision graph, requiring a reboot.
The maintainer's own follow-up in that thread:

> "Between v0.11.0-b and v0.13.x, LiteRT-LM's OpenCL loader switched to loading the vendor ICD via
> `libvndksupport.so` (`android_load_sphal_library`). On Android 12+ an app's linker namespace can't
> `dlopen` a vendor driver loader unless it's declared … This is actually a documented requirement
> now."

**Verdict (Inferred, high confidence):** the two manifest lines are the single highest-value change
in this document. Their absence explains, in one stroke, a silent CPU fallback, a WebGPU detour, and
a hang. The probe's §3.2 note that `liblitertlm_jni.so` `DT_NEEDED` does not include `libOpenCL.so`
is consistent — it resolves at runtime, and now we know how that resolution can fail.

### 2.3 Vision and text on different backends: yes, officially

`EmbeddingEngineConfig` (Google-source, `kotlin/java/.../EmbeddingEngine.kt`, main) passes each field
straight into `nativeCreateEmbeddingEngine`:

| Field | Native argument | Notes |
|---|---|---|
| `modelPath` / `modelFd` | path or fd | The app uses `modelPath`. |
| `backend` | `backend.name` | Text/LLM executor. |
| `visionBackend` | `visionBackend?.name ?: ""` | **Separate backend. Confirmed.** |
| `audioBackend` | `audioBackend?.name ?: ""` | |
| `cacheDir` | `cacheDir ?: ""` | Compiled-artifact cache. App does not set it. |
| `maxInputLength` | int, `-1` default | Picks a text signature. |
| `visionTokensPerImage` | int, `-1` default | **70 or 140** for this model. Direct 2× compute knob. |
| `activationDataType` | int, `-1` default | `FLOAT16` / `FLOAT32` / … |
| `Backend.CPU(threadCount)` | `threadCount` | **CPU thread count exists.** Resolves probe open question #3. |

And `EmbeddingOptions(normalize, insertSpecialTokens, outputSize, visionTokensPerImage)` per call,
plus **`computeEmbeddingBatch(contentsBatch)`** — a batched entry point the app does not use.

Google's own EmbeddingGemma 2 sample uses per-modality GPU:

```kotlin
val config = EmbeddingEngineConfig(
    modelPath = "embedding-gemma-v2.litertlm",
    backend = Backend.GPU(),
    visionBackend = Backend.GPU(),
    audioBackend = Backend.GPU(),
)
```
— <https://ai.google.dev/edge/litert-lm/embedding_models>

So the app's `backend = cpu, visionBackend = gpu` split (`Slots.kt:142-146`) is a supported
configuration, not a hack. Keeping the 11.8 KB CPU-pinned adapter on CPU while the 5.2 MB encoder
runs on GPU is exactly what the section metadata is for (gpu-embedding doc §2.1).

### 2.4 Official sample

Yes, three of them:

- Kotlin snippet above, in the Embedding Models guide.
- The `UniversalEmbedder` Android sample (§4.1) — same `.litertlm`, same delegates.
- The C++ semantic-similarity sample with "CPU/GPU/NPU inference":
  <https://github.com/google-ai-edge/litert-samples/tree/main/samples/litert/semantic_similarity/build_from_source>

There is **no Android sample app that runs EmbeddingGemma on GPU and reports latency** that I could
find. The AI Edge Gallery app does, but it ships its own runtime and is not a benchmark harness.

### 2.5 Known issues specific to EmbeddingGemma + GPU

| Issue | Evidence | Impact here |
|---|---|---|
| Composite-arena memory blow-up at vision load | PR #3982 (merged 14 Oct 2026) | **0.18.0 is affected.** Bump to ≥ 0.18.1. |
| Engine init 2.4–2.9 s warm, 5.5–5.9 s cold; ~580 ms frame freeze | #4315, Galaxy S25 Ultra, 0.18.0/0.19.0 | Fits the app's 20 s first-invoke budget, but a 580 ms UI freeze is an I1 violation if it happens on the visible lane. |
| Only 70/140 image soft-token signatures published | #4007 (open, escalated) | Caps visual fidelity; also caps latency. `visionTokensPerImage` is the knob. |
| Vision encoder compiled "GPU only", fully delegated | PR #3982 | Good news: no partitioning. |
| WebGPU fallback when OpenCL is unavailable | #324 + PR #4327 | Bad news on Mali: hard freeze. |

**Verdict for Q2:** path A (LiteRT-LM GPU vision) remains correct, but it has **three blockers
before any benchmark means anything**: the manifest declarations, a runtime bump past the
composite-arena fix, and a `cacheDir`. All three are one-line changes.

---

## 3. NPU / TPU on Pixel: present vs usable

This is where marketing and reality diverge most, so it is worth being precise about four different
things that all get called "the TPU".

### 3.1 What is physically present (Local-RE, Pixel 9)

- EdgeTPU NNAPI HAL registered and running: `android.hardware.neuralnetworks.IDevice/google-edgetpu`,
  AIDL v4, `init.svc.hal_neuralnetworks_darwinn: running`, NNAPI feature level 7.
- `/vendor/lib64/libedgetpu_litert.so` exports `thr*` / `EdgeTpuCompiler*`, **not** `LiteRtDispatch*`.
- `persist.device_config.aconfig_flags.edgetpu_native.allowlist_app4…app12` — **all empty**.
- `init.svc.edgetpu_vendor_service: stopped`.
- No `libLiteRtDispatch*.so` in the APK.

So: hardware present, HAL present, **no app-visible entry point**.

### 3.2 What Google documents as callable

LiteRT's NPU page is real and current:

> "LiteRT supports NPU acceleration with the following vendors: **Google Tensor** — Support AOT
> execution through the `CompiledModel` API. … **Beta:** Google Tensor SDK doesn't yet support
> on-device (JIT) compilation."
> — <https://ai.google.dev/edge/litert/next/npu>

> "Starting from release 2.3.0, NPU libraries are available in Maven packages. For example, Google
> Tensor libraries are available in `com.google.ai.edge.litert:litert-npu-runtime-google-tensor:<VERSION>`."

with deployment constraints: `minSdk = 31`, `abiFilters = arm64-v8a`, Play AI Pack (AOT) or Play
Feature Delivery (runtime libs), and a model compiled AOT for the target SoC by the LiteRT AOT
compiler.

### 3.3 The blocker: Tensor G4 is not a supported SoC

> "Google Tensor SDK supports the following SoCs: **Google Tensor G6 (Tensor_G6)**, **Google Tensor
> G5 (Tensor_G5)**."
> — <https://ai.google.dev/edge/litert/next/tensor-sdk>

The Pixel 9 is Tensor G4 (`ro.soc.model=Tensor G4`, probe §2). The LiteRT-LM NPU model table lists
only `Tensor_G6` and `Tensor_G5` artifacts
(<https://ai.google.dev/edge/litert/next/litert_lm_npu>). **The Pixel 9 has no supported TPU path, at
any effort level, with today's public SDK.** That is a stronger and more useful statement than
"absent": it is absent *by policy*, and no amount of manifest or dispatch-library work changes it.

Pixel 11 Pro is Tensor G6, which **is** supported — and Google's own EmbeddingGemma benchmark has a
Pixel 11 Pro row on TPU (§5.1). The two target devices therefore have completely different NPU
answers.

### 3.4 AICore

AICore is the system service that hosts Gemini Nano. It is not a public inference API for
third-party apps; there is no documented `AICore` binding that accepts an arbitrary `.tflite` or
`.litertlm`. The app-adjacent public surface is **ML Kit**, and Google has said:

> "In the coming weeks, we will also make this model available as a service on Android, accessible
> through ML Kit, including using NPU acceleration to further optimize performance across a broad
> range of devices."
> — <https://developers.googleblog.com/google-ai-edge-with-embeddinggemma-2>

As of this document that ML Kit EmbeddingGemma 2 API is **announced, not shipped** (Unverified /
not yet available). It is the only realistic NPU route for a normal app on a Pixel, and it is
somebody else's release schedule.

### 3.5 NNAPI and EdgeTPU

Android's own docs now open with:

> "**Warning:** NNAPI is deprecated. While you can continue to use NNAPI, we expect the majority of
> devices in the future to use the CPU backend, and therefore for performance critical workloads, we
> recommend migrating to alternative solutions, for example the TF Lite GPU runtime."
> — <https://developer.android.com/ndk/guides/neuralnetworks>

"…deprecated in Android 15." ORT has not formally deprecated its NNAPI EP (no banner on
<https://onnxruntime.ai/docs/execution-providers/NNAPI-ExecutionProvider.html>), but its maintainers
have said the platform deprecation "limits our future plans for this EP"
(<https://github.com/microsoft/onnxruntime/issues/22346>). LiteRT 2.3's NNAPI symbol is an 8-byte stub
(probe §3.1), so there is no supported constructor in this stack at all.

Independent root-only research on Tensor G2/G3 found the EdgeTPU NNAPI accelerator *does* accept
custom models — with hard constraints:

> "Custom models run on it (demonstrated on G2): int8 weights, uint8 I/O, **per-tensor** quantization
> → loadable via the `google-edgetpu` NNAPI accelerator (per-channel weights get rejected)."
> — <https://github.com/qbnasasn/Google-Tensor-Chips>

and the same author's verdict on the workload class:

> "It's a compute accelerator, not a memory one. Great for vision/CNN (weights fit the on-chip SRAM).
> No help for LLM decode (bandwidth-bound, shares the LPDDR5 bus with the CPU)."

That requires root and Magisk, and targets the Camera process. **Not a shipping path.** But it is the
best available evidence that the TPU is genuinely good at exactly the workload we care about
(CNN/vision), and genuinely useless for the transformer decode that dominates LLM chat.

### 3.6 Verdict for Q3

| Path | Pixel 9 (G4) | Pixel 11 Pro (G6) | App-callable today? |
|---|---|---|---|
| LiteRT NPU accelerator + `litert-npu-runtime-google-tensor` (AOT) | **No — SoC unsupported** | **Yes, in principle** (beta, AOT, Play AI Pack) | Only after AOT compile + vendor lib + AI Pack. Days of work, no Android/Windows toolchain here. |
| LiteRT-LM `Backend.NPU()` | No | Possibly, with a G6-specific `.litertlm` | No public EmbeddingGemma artifact exists for it. |
| NNAPI HAL (`google-edgetpu`) directly | Present, unreachable | Present | No: LiteRT stub, ORT EP deprecated-in-practice, needs a hand-written client. |
| `libedgetpu_litert.so` as a LiteRT dispatch | Wrong ABI | — | No. |
| AICore | — | — | No public API. |
| ML Kit EmbeddingGemma 2 + NPU | Announced | Announced | Not yet. Watch this. |
| Root + DarwiNN direct | Works (G2/G3 proven) | — | Root only. Out of scope. |

**The honest sentence for the roadmap: "NPU is not available on the Pixel 9 and is a beta AOT
project on the Pixel 11 Pro."** Do not spend a sprint here.

---

## 4. MediaPipe and ONNX Runtime alternatives

### 4.1 MediaPipe Universal Embedder — the strongest alternative, and it takes our exact file

This is the finding that changes the shape of the decision. MediaPipe Tasks now has a retrieval task
that runs **the same `.litertlm` bundle the app already ships**:

> "The Universal Embedder supports the EmbeddingGemma V2 model … Text / Vision | 440M |
> `embeddinggemma-2-text-vision-440m.litertlm`"
> — <https://ai.google.dev/edge/mediapipe/solutions/retrieval/universal_embedder>

```kotlin
val baseOptions = BaseOptions.builder()
    .setModelAssetPath("embeddinggemma-2-text-vision-440m.litertlm")
    .build()
val options = UniversalEmbedderOptions.builder()
    .setBaseOptions(baseOptions)
    .setTextDelegate(Delegate.GPU)
    .setVisionDelegate(Delegate.GPU)
    .setL2Normalize(true)
    .build()
```

Android configuration options include exactly the knobs LiteRT-LM hides behind `AdvancedSettings`:

| Option | Range | Default (Android) |
|---|---|---|
| `baseOptions.delegate` | `CPU`, `GPU` | **`CPU`** |
| `textDelegate` / `visionDelegate` / `audioDelegate` | `CPU`, `GPU` | falls back to `baseOptions.delegate` |
| `activationDataType` | `FLOAT32`, `FLOAT16`, `INT16`, `INT8` | model default |
| `cacheDir` | writable dir | not set |
| `maxInputLength` | int | not set |
| `visionTokensPerImage` | int | not set |

Why this matters: it is a **stable task API** (not a runtime API), it has **per-modality delegates**,
a **cacheDir**, a **token budget**, and an **activation type** — i.e. every lever §1 and §2 said we
needed, behind one dependency (`com.google.mediapipe:tasks-retrieval`) that is a sibling of the
`tasks-vision` artifact already in the build. It also ships its own GPU stack: the probe found
`MlDriftOpenCl`, `MlDriftVulkan` and `TfLiteGpuDelegate` inside `libmediapipe_tasks_jni.so`
(probe §3.3), so it does not depend on the `litert-gpu` question of §1.1.

Caveats: Android's default delegate is **CPU**, so a naive port silently stays on CPU. And the task
owns the image preprocessing ("automatically handles image resizing, tensor normalization") — which
is good for parity, but means you cannot feed the app's pre-truncated 256-D pipeline assumptions
through it unchanged.

### 4.2 MediaPipe Image Embedder — the cautionary benchmark

Google's own table for the older `ImageEmbedder` task, Pixel 6:

| Model | CPU | GPU |
|---|---|---|
| MobileNet-V3 (small) | **3.94 ms** | **7.83 ms** |
| MobileNet-V3 (large) | 9.75 ms | 9.08 ms |

— <https://ai.google.dev/edge/mediapipe/solutions/vision/image_embedder/android>

GPU is **twice as slow** as CPU for the small model on a Pixel. This is the clearest published
evidence that "add the GPU delegate" is not a speedup strategy by itself; per-op dispatch and
synchronisation dominate small graphs. It is the same mechanism the Dia2 port hit at 3-layer
granularity (§6).

### 4.3 MediaPipe LLM Inference — superseded

The MediaPipe LLM Inference Android guide no longer exists as a separate page: fetching
`https://ai.google.dev/edge/mediapipe/solutions/genai/llm_inference/android` lands on the LiteRT-LM
landing page. Treat MediaPipe LLM Inference as **folded into LiteRT-LM**. Do not start a new
integration on it. (The MediaPipe *Tasks* — vision, retrieval, audio — are alive and are a different
product; §4.1 uses one.)

### 4.4 ONNX Runtime

| EP | Android | Accelerator | Verdict for this workload |
|---|---|---|---|
| XNNPACK | yes | CPU only | What the app already uses for faces/segmentation. Keep. |
| CPU | yes | CPU | Baseline. |
| NNAPI | yes | CPU/GPU/DSP via platform | Platform deprecated; no future op support (ORT #22346); the EdgeTPU HAL wants per-tensor int8. **Do not adopt.** |
| QNN | yes | Qualcomm Hexagon only | **Inapplicable** — Pixel is not Qualcomm. |
| WebGPU | buildable | GPU | ORT's own answer to "NNAPI is gone" is WebGPU, and it is explicitly immature on Android: "In theory all of this should work on android but the gpu's on mobile have limitations and might require more optimizations to get decent performance. That part we have not looked at (yet)." (<https://github.com/microsoft/onnxruntime/issues/24165>) |

The NNAPI EP's op list is also the wrong shape for a ViT: it supports `MatMul`, `Gemm`, `Softmax`,
`ReduceMean`, `Slice`, `Transpose` — but **not `LayerNormalization`**, not `Erf`, not `ArgMax`, not
`ReduceSum`, not `MatMulInteger` (ORT #22346). A transformer would partition on every norm.

**Verdict for Q4:** do not move vision/embedding work from LiteRT to ORT. ORT on this hardware is
CPU-only (XNNPACK) or deprecated (NNAPI). The interesting alternative is **MediaPipe Universal
Embedder**, not ORT.

---

## 5. Practical playbook for a gallery indexer

### 5.1 First: measure where the 3.2 s goes

Google's published EmbeddingGemma 2 Android numbers (HF model card,
<https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm>), 70 image
soft tokens, average of 5 iterations:

| Device | Backend | Text | Text + Vision | Text+Vision CPU memory |
|---|---|---|---|---|
| Google Pixel 11 Pro | **TPU** | 8.3 ms | **49 ms** | 125 MB |
| S26 Ultra | CPU | 27.1 ms | 175 ms | 694 MB |
| S26 Ultra | GPU | 25.9 ms | **119 ms** | **427 MB** |

Subtracting text gives vision-only ≈ **41 ms (Pixel 11 Pro TPU)**, **93 ms (S26 Ultra GPU)**,
**148 ms (S26 Ultra CPU)**. The GPU/CPU ratio on the same device is **1.6×**, not 10×. The NPU/CPU
ratio is **3.6×**.

Now put that beside the app: 3.2 s/photo on a Pixel 9. Even granting the Pixel 9 CPU is 3× slower
than an S26 Ultra CPU, vision encode should be ~450 ms. **~2.7 s of the 3.2 s is not the vision
encoder.** Candidates, all plausible and all cheaper to fix than a delegate:

- per-invoke engine open/close or state reset (the slot is meant to prevent this — verify);
- decode of full-resolution JPEG/HEIC before resize (`ImageSource.encodedForEmbedding`);
- the text encoder running per image;
- the 11.8 KB adapter plus `computeEmbedding` overhead;
- CPU thread count = default on a nice-10 lane (see 5.9 — `Backend.CPU(threadCount)` exists).

There is a suspicious coincidence worth recording: the app's cost model declares
`IMAGE_CPU = 175 ms` (`AndroidTaskExecutor.Priors`), which is *exactly* the S26 Ultra CPU
Text+Vision figure above. **Inference, unproven:** the prior was taken from a publisher table for a
different phone, which would explain the probe's "~18× optimistic" finding (probe §5.1). If so, the
same table's `IMAGE_GPU = 120 ms` is the S26 Ultra GPU number, i.e. a **1.46×** assumption, not a
5× one — and the NPU prior of 90 ms is between the S26 GPU and the Pixel TPU figures.

**Action:** before any delegate work, instrument one asset end-to-end with
`lastNativeInferenceDurationNanoseconds` plus explicit decode/preprocess/adapter timings. The
delegate can only remove the encoder's share, and today that share appears to be a minority.

### 5.2 Order of operations

1. **Split the 3.2 s** (§5.1). No delegate work until the breakdown exists.
2. **Fix the plumbing** (§5.3): manifest lines, `litert-gpu`, runtime bump, `cacheDir`.
3. **Warm up properly** (§5.4).
4. **Cache compiled kernels** (§5.5) and prove the cache files appear.
5. **Then** measure CPU vs GPU on the frozen 20-asset corpus (probe §8), including parity.
6. **Then** consider batching (§5.6) and the token budget.
7. **Then** consider MediaPipe UniversalEmbedder (§4.1) if LiteRT-LM is still awkward.
8. NPU: only on Tensor G5/G6, only after everything above.

### 5.3 The plumbing changes (each one line)

```xml
<!-- app/src/main/AndroidManifest.xml, inside <application> -->
<uses-native-library android:name="libvndksupport.so" android:required="false"/>
<uses-native-library android:name="libOpenCL.so" android:required="false"/>
```

```kotlin
// gradle/libs.versions.toml
litertlm = "0.18.1"          // or 0.19.1; 0.18.0 predates PR #3982
litert-gpu = { module = "com.google.ai.edge.litert:litert-gpu", version.ref = "litert" }
```

```kotlin
// Slots.kt openEngine(), plus a directory that is created before use
EmbeddingEngineConfig(
    modelPath = file().absolutePath,
    backend = backends.lmBackend(plan.text),
    visionBackend = backends.lmBackend(plan.vision),
    cacheDir = File(context.noBackupFilesDir, "ml/gpu-cache").apply { mkdirs() }.path,
)
```

Do **not** flip the default to `Auto`/`Gpu` in the same change. `gpu-embedding` §2.3 is right: the
default follows the parity gate, not the plumbing.

### 5.4 Warm-up

- 3 invokes before timing; each must **read the output** (`readFloat`), not just `run`.
- Keep the existing 20 s first-invoke watchdog (`Slots.kt` companion) — issue #4315 shows engine init
  alone can be 5.9 s cold.
- Report `cpuInitMs` / `gpuInitMs` separately from per-photo time (the bake-off already does).
- Treat the first *warm-cache* load as the steady state; the first cold load is a different number.

### 5.5 Compile-cache

For LiteRT: `GpuOptions(serializationDir = codeCacheDir.path, modelCacheKey = modelSha,
serializeProgramCache = true)`.
For LiteRT-LM: `cacheDir`.
Verification: list the directory before and after the first two loads. A cold→warm drop in
`gpuInitMs` with a stable cache directory is the only acceptable proof.

### 5.6 Batching

`computeEmbeddingBatch(contentsBatch)` exists (§2.3) and the model publishes multi-signature support.
Two reasons to be careful:

- Google's own memory table says GPU Text+Vision is **427 MB** versus 694 MB on CPU — but that is
  *lower* only because the weights live on the GPU; add batch buffers and the slot's `hotBytes =
  700 MB` becomes tight against the probe's 718 MB free.
- GPU and NPU delegates prefer static shapes (`ml-runtime.md` §5), and this model has fixed
  signatures (70/140 tokens). Batching changes the signature, not the batch dimension, unless the
  file carries batch-N signatures. Verify before designing around it.

### 5.7 Keeping the delegate alive, and thermals

- One engine for the whole batch. `gpu-embedding` §2.4 already guarantees "never more than one
  EmbeddingGemma engine"; keep it.
- Do not close/reopen per asset. Issue #4315's 2.4–2.9 s init is per *open*.
- Thermal: `dumpsys thermalservice` status 0 at start, abort at 2 (probe §8.8). The GPU is the
  renderer's while visible (`ml-runtime.md` §2.4), and a 580 ms frame freeze is an I1 violation —
  run GPU bulk only in Background/ScreenOff, never while visible.
- The cached-app freezer will freeze `:ml` mid-invoke (features/ml.md, 11 Nov). GPU or CPU, this
  makes background indexing look like a hang. Fix the execution context before blaming the delegate.

### 5.8 How to verify the delegate is actually used

| Check | What good looks like | What failure looks like |
|---|---|---|
| Accelerator registry | `Dynamically loaded GPU accelerator(libLiteRtGpuAccelerator.so) registered` | `Attempting to load …` with no `Dynamically loaded` |
| OpenCL loader | `Loaded OpenCL library with dlopen` | `dlopen failed: library "libvndksupport.so" not found` |
| Backend choice | `LITERT_CL` / `LiteRT-LM` GPU logs | `OpenCL not supported on this platform. Using WebGPU instead.` |
| Delegation | `Replacing 2068 out of 2068 node(s) with delegate (LITERT_CL) node, yielding 1 partitions for subgraph 0 (decode)` | `op code #N cannot be handled by this delegate`, or many partitions |
| Kernel init | `Initializing OpenCL-based API from serialized data.` | repeated `Initializing OpenCL-based API` from scratch on every load |
| Cache | files appear under `codeCacheDir` / `cacheDir` | empty directory |
| Memory | GPU memory grows in `/proc/self/maps` / dma-buf, PSS delta recorded | no accelerator memory at all |
| Timing | `lastNativeInferenceDurationNanoseconds` moves independently of wall clock | both flat → CPU fallback |
| Process state | a GPU/OpenCL thread exists; `dumpsys gpu` shows the app | only `luma-ml-cpu-*` threads (probe §5) |

The `Replacing N out of M` and `Initializing OpenCL-based API from serialized data` lines are
verbatim from issue #4315's logcat — they are the two most useful single lines in this whole
document.

### 5.9 CPU-side levers that may beat the GPU (do these first — they are cheap)

| Lever | Where | Expected |
|---|---|---|
| `Backend.CPU(threadCount = N)` | `EmbeddingEngineConfig.backend` | The probe found `luma-ml-cpu-lit` at nice 10 doing all the work; default thread count may be 1. Unknown, cheap to test. |
| `visionTokensPerImage = 70` (not 140) | `EmbeddingEngineConfig` / `EmbeddingOptions` | Linear in vision compute: ~2× on the encoder share. |
| `maxInputLength` = smallest workable text signature | `EmbeddingEngineConfig` | Text is small per image but not zero. |
| XNNPACK weight cache | already warm (probe §4) | Keep it; do not invalidate on every run. |
| Stop re-decoding full-resolution images | `ImageSource.encodedForEmbedding` | Potentially the largest single item in the 3.2 s. |

---

## 6. What people actually report (third-party anecdotes)

All of this is **Third-party**: real devices, real logs, not reproducible from here. Failures are
over-represented in issue trackers, so treat this as a map of failure modes, not a base rate.

| Source | Device / stack | Report |
|---|---|---|
| flutter_gemma #324 | Pixel 7a, Mali-G710, LiteRT-LM native v0.13.1 | OpenCL fails (`libvndksupport.so` not found) → WebGPU → **hard freeze** compiling the 2245-op vision encoder, reboot required. Same app on Pixel 6 Pro (Mali-G78) compiles the same WebGPU path in ~0.6 s. |
| flutter_gemma #324 | Pixel 7a, 0.15.3 | Vision encoder "runs fine via OpenCL". Confirms the hardware is capable and the loader was the bug. |
| LiteRT-LM #4315 | Galaxy S25 Ultra, Adreno 830, Android 17, 0.18.0 & 0.19.0 | `initialize()` on GPU: **574–584 ms** frame freeze, 68–71 frames missed at 120 Hz. Init 2.4–2.9 s warm cache, 5.5–5.9 s cold. Cause isolated to GPU weight conversion. |
| LiteRT-LM #4315 | same | `gpu_context_low_priority=true` → freeze 48 ms but load 6.9–7.4 s; `convert_weights_on_gpu=false` → freeze 13–52 ms but load **26–32 s**. Neither is reachable from the Kotlin API. |
| LiteRT-LM #2211 / #2227 | Pixel 10 Pro, **Tensor G6, PowerVR DXT-72**, Gemma 4 E2B GPU | GPU sampler `dlopen` fails (missing `DT_NEEDED`); after patching, decode **8.70 t/s** vs **3.03 t/s** with MTP on. Also: `Weights preparation on Gpu is disabled for PowerVR GPU` → MTP-on is 2.9× *slower* than MTP-off. |
| LiteRT-LM #1850 | Pixel 8, 0.10.0 | GPU decode fails: `Failed to clEnqueueNDRangeKernel - Invalid command queue` / `Node number 2068 (LITERT_CL) failed to invoke`. Fixed in a self-built runtime with `external_tensor_mode=false`, `hint_waiting_for_completion=true`. |
| mlboydaisuke/Dia2-1B-LiteRT | Pixel 8a, Mali, LiteRT 2.1.5 | ML Drift rejects rank-5 tensors ("maximum tensor rank is 4"); known BMM + broadcast-`ADD` miscompute; GPU **no faster** than CPU (78.3 s vs 76.4 s over 3906 calls); "`CompiledModel.run()` only enqueues; the GPU work is paid inside the first `readFloat()` (17.1 s enqueue + 61.2 s readback), so timing `run()` alone suggests a 4.4x win that does not exist." |
| LiteRtLmSharp releases | Adreno 650 / RTX 3080 | `ActivationDataType=F16` corrupts structured output on the GPUs they measured; F32 is ~5% slower on Adreno 650 with ~150 MB more RAM and 2× time-to-first-token. GPU caches rebuild after a runtime bump. A non-existent `cacheDir` **fails engine creation** on 0.18.0. |
| pocketpal-ai #516 | Galaxy Tab S8, Adreno 730 | "No faster when choosing GPU": 1.60 tok/s on CPU, GPU no faster, and "It would be nice if the chat made it clear what it was using." |
| r/LocalLLaMA (May 2026) | Galaxy S25 Ultra | LiteRT-LM Gemma 4 E2B GPU/CPU: 1.5–2 GB memory, 2–4 s per inference; llama.cpp "couldn't make GPU work for some reason" at 4–5 GB. |
| tflite_beam (Hex package) | desktop | "a compiled model on the GPU was no faster than an interpreter with the same plugin attached as an external delegate, and in three runs it was slower: 1076 to 1394 µs against 772 to 943." |
| qbnasasn/Google-Tensor-Chips | Pixel 7 (G2), Pixel 8 (G3), rooted | TPU no faster than CPU for transformer blocks: ~1.81 ms/block NPU vs ~1.57 ms CPU on G2; ~2.01 vs ~1.66 on G3. TPU good for CNN/vision where weights fit on-chip. Requires root + Camera-process access. |
| MediaPipe docs | Pixel 6 | Image Embedder GPU **7.83 ms** vs CPU **3.94 ms** for MobileNetV3-small. |

**Patterns worth believing:**

1. **Loader/manifest failures are the most common GPU failure**, and they present as a silent CPU
   fallback or a WebGPU detour, not as an exception.
2. **GPU init is seconds, not milliseconds**, and it freezes the UI on Android unless the app hides it.
3. **Small or shallow graphs do not benefit from the GPU.** 3-layer depformer steps and MobileNetV3-small
   are both *slower* on GPU. A 32-block ViT is the other regime — it should benefit — but only if the
   whole graph delegates.
4. **Vendor matters enormously.** Adreno gets the optimized path; PowerVR (Pixel 10/11) explicitly
   gets "weights preparation on Gpu is disabled"; Mali (Pixel 6–9) has the OpenCL-vs-WebGPU hazard.
   **Pixel 9 results will not transfer to the Pixel 11 Pro.**

---

## 7. Decision table

Availability: **Verified** = read in a binary/doc; **Inferred** = consistent evidence, not executed;
**Absent** = not available to this app.

| # | Path | Exact setup | Expected gain | Evidence quality | Risk |
|---|---|---|---|---|---|
| **A** | LiteRT-LM `Backend.GPU()` for vision | Manifest `libOpenCL.so` + `libvndksupport.so`; litertlm ≥ 0.18.1; `cacheDir`; `visionBackend=GPU`, `backend=CPU`; keep adapter CPU; watchdog | **Unknown, ceiling ~1.5–2×** on total time; ~1.6× on the encoder share per Google's own GPU/CPU ratio. **0× if the 3.2 s is not the encoder** (§5.1). | Google-doc + Local-RE + Third-party (S25U, Pixel 7a, Pixel 8) | **Highest**: composite-arena OOM on 0.18.0; silent CPU fallback; WebGPU/Mali freeze; 580 ms UI stall; 718 MB free |
| **B** | LiteRT-LM `Backend.GPU()` for text only | `backend=GPU`, `visionBackend=CPU` | ~0 for indexing; helps query latency | Google-doc + Local-RE | Low. Not worth a batch. |
| **C** | Extract vision encoder → `CompiledModel(Accelerator.GPU)` | Repack sec4 graph + sec9 weights into one `.tflite`; add `litert-gpu`; `GpuOptions(precision, serializationDir, modelCacheKey)` | Same ceiling as A | Inferred; needs model surgery | Days of work; 216 MB external weights; same graph limits; loses LiteRT-LM's section routing |
| **D** | MediaPipe `UniversalEmbedder` GPU | `com.google.mediapipe:tasks-retrieval`; **same `.litertlm` file**; `setVisionDelegate(Delegate.GPU)`; `cacheDir`; `visionTokensPerImage` | Same ceiling as A, with less plumbing | **Google-doc** (explicit EmbeddingGemma 2 support) + Local-RE (MediaPipe ships ML Drift OpenCL) | New dependency; Android default delegate is CPU; task owns preprocessing; no batch control |
| **E** | LiteRT NPU accelerator (Tensor TPU) | AOT compile for `Tensor_G5`/`G6`; `litert-npu-runtime-google-tensor`; Play AI Pack; minSdk 31 | 3.6× on vision (Pixel 11 Pro TPU 41 ms vs S26 CPU 148 ms) | Google-doc (SoC list) + Google-bench | **Pixel 9: impossible (G4 unsupported)**. Pixel 11 Pro: beta, AOT-only, no toolchain here |
| **F** | NNAPI / EdgeTPU HAL | Hand-written `ANeuralNetworks` client | Unknown | Local-RE (HAL running, feature level 7) + root research | Platform deprecated; LiteRT symbol is a stub; empty allowlists; per-tensor int8 only |
| **G** | Vulkan compute | — | — | Google-doc (Android = OpenCL+GL) + PR #4327 + Local-RE | Reject. No runtime consumes it. |
| **H** | MediaPipe `ImageEmbedder` GPU | `tasks-vision`, `BaseOptions.delegate = GPU` | **Negative** for small CNNs (Pixel 6: 7.83 vs 3.94 ms) | Google-bench | Ignores the shipped `.litertlm`; needs a different graph |
| **I** | ORT GPU/NNAPI | `addNnapi()` | ~0 | Google-doc (NNAPI deprecated) + ORT issue #22346 | Op gaps (`LayerNormalization`, `Erf`, …); QNN is Qualcomm-only; WebGPU immature on Android |
| **J** | CPU tuning (not acceleration) | `Backend.CPU(threadCount)`; `visionTokensPerImage=70`; `maxInputLength`; keep XNNPACK cache | **Potentially the best ratio of gain to risk.** Unknown, plausibly 1.5–3× if thread count is currently 1 and the token budget is 140. | Google-source (fields exist) + Local-RE (nice 10, one busy lane) | Touches scheduling, not the model; masks the real problem if the 3.2 s is decode |
| **K** | Fix the 3.2 s first (decode/preprocess/engine churn) | Instrument, then remove work | Could dwarf A–J | Inferred from arithmetic (§5.1) | None — this is measurement |

**Recommendation:** **K, then J, then A**, with D as the fallback if A's plumbing is still fighting
back after a day. E is a Pixel-11-only, post-v1 project. F, G, H, I: do not start.

The reason for putting J ahead of A is not that CPU is better — it is that J is two enum values and
one integer, has no correctness risk to embeddings, and tells us how much of the 3.2 s is really the
encoder. If J moves the number more than A does, the GPU was never the problem.

---

## 8. Do this next on the Pixel 9

Ordered, smallest reversible step first. Nothing here needs root, a system app, or an unreleased SDK
except where marked.

```powershell
$adb = "C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
$S   = "51031VDAQ0008S"
```

**0. Record the starting state (5 min, no code).**

```powershell
& $adb -s $S shell dumpsys thermalservice | Select-String "Thermal Status"
& $adb -s $S shell "top -H -b -n 1 -p $( & $adb -s $S shell pidof app.luma.gallery.debug:ml )"
& $adb -s $S exec-out run-as app.luma.gallery.debug sh -c 'ls -la files/models/search/'
```

Expect: `Thermal Status: 0`, one `luma-ml-cpu-lit` thread with most of the CPU time, three
`*.xnnpack_cache` files and no ML Drift/OpenCL cache. That is the "before" picture (probe §4–5).

**1. Prove the 3.2 s breakdown (no GPU).** Add temporary timing around decode / preprocess /
`computeEmbedding` / truncate+commit for one asset, and log
`lastNativeInferenceDurationNanoseconds` where a `CompiledModel` is involved. This is the step that
decides whether A is worth doing at all. Kill criterion: if the encoder share is < 40% of 3.2 s,
stop and fix the rest first.

**2. Settle the `litert-gpu` question (10 min).**

```powershell
& $adb -s $S shell "unzip -l $( & $adb -s $S shell pm path app.luma.gallery.debug | ForEach-Object { $_.Split(':')[1] } ) | Select-String -Pattern 'GpuAccelerator|ClGl|Dispatch'"
& $adb -s $S logcat -c
& $adb -s $S logcat -s litert:V tflite:V | Select-String -Pattern "gpu_registry|accelerator|OpenCL|LITERT_CL|Replacing"
```

Expect either `Dynamically loaded GPU accelerator(...)` or nothing. If nothing, add
`litert-gpu:2.3.0` and repeat. Do not proceed until this is answered — every later GPU number depends
on it.

**3. Add the two manifest lines.** This is the change most likely to turn a hang into a result.
Then repeat step 2 and look specifically for:

```
Loaded OpenCL library with dlopen
Initializing OpenCL-based API from serialized data.
Replacing N out of M node(s) with delegate (LITERT_CL) node, yielding 1 partitions
```

If you instead see `OpenCL not supported on this platform. Using WebGPU instead.`, the manifest line
did not take effect (check the merged manifest, not the source one) — **and stop**, because on Mali
that path is the hard-freeze path from §6.

**4. Bump LiteRT-LM to ≥ 0.18.1 (prefer 0.19.1) and pass `cacheDir`.** 0.18.0 predates PR #3982, and
that PR is specifically about GPU vision-load memory on this model family. Create the directory
before use; 0.18.0 fails engine creation on a missing one.

**5. Run the existing bake-off, unchanged.**

```powershell
& $adb -s $S shell am broadcast -a app.luma.debug.SET_EMBEDDING_BACKEND --es backend gpu -p app.luma.gallery.debug
& $adb -s $S shell am force-stop app.luma.gallery.debug
& $adb -s $S shell am broadcast -a app.luma.debug.EMBED_BAKEOFF -p app.luma.gallery.debug --ela ids 1001,...,1020
& $adb -s $S logcat -s LumaIndex:I LumaBackend:W
```

Accept only on the probe's gate: per-asset cosine ≥ 0.995, mean ≥ 0.999, min ≥ 0.99, no watchdog
timeout, thermal status ≤ 1, p95 better than CPU. Watch peak PSS against the 700 MB slot budget and
718 MB free.

**6. Then, and only then, try the cheap CPU knobs in isolation** (`threadCount`,
`visionTokensPerImage = 70`, smallest `maxInputLength`). Same corpus, same gate. If one of these
beats the GPU, ship it and keep the GPU off.

**7. If LiteRT-LM GPU still fights back, spend one day on MediaPipe `UniversalEmbedder`.** Same model
file, `setVisionDelegate(Delegate.GPU)`, `cacheDir`, `visionTokensPerImage`. It sidesteps the
`litert-gpu` artifact question entirely because MediaPipe carries its own ML Drift.

**8. Do not attempt NPU on the Pixel 9.** If the Pixel 11 Pro matters, the only supported route is
AOT compile for `Tensor_G6` + `litert-npu-runtime-google-tensor` + Play AI Pack — a separate project
with a Linux/Bazel toolchain, and beta.

---

## 9. Claims I could not verify

1. **Whether `Accelerator.GPU` works in this APK without `litert-gpu`.** The docs say add it; the
   probe found a static `LiteRtStaticLinkedAcceleratorGpuDef`. Unresolved (§1.1). Step 2 of §8
   settles it.
2. **Whether the manifest lines are the actual cause of the Pixel 11 Pro "no progress on GPU".** It
   is the leading hypothesis (it reproduces exactly on a Pixel 7a in a public issue), but the Pixel 11
   Pro is PowerVR, not Mali, and has its own documented GPU-path problems (#2211/#2227). It could be
   either, or both.
3. **Whether the composite-arena fix is in 0.18.1 or only 0.19.x.** PR #3982 merged 14 Oct; 0.18.1
   shipped 20 Oct with a release note that mentions only an EmbeddingGemma ABI fix. The fix is in
   `main`; which release first contains it is not stated. 0.19.1 is the safe choice.
4. **The exact fields of `EmbeddingEngineConfig` in 0.18.0.** The field list in §2.3 is from `main`
   on 11 Nov 2026. `cacheDir`, `backend`, `visionBackend` are certainly present (the app compiles
   against them). `visionTokensPerImage`, `activationDataType`, `maxInputLength` and
   `computeEmbeddingBatch` may be newer. Check the resolved AAR before designing around them.
5. **Any Pixel 9 GPU number for EmbeddingGemma.** None published. Google's Android rows are Pixel 11
   Pro (TPU) and S26 Ultra (CPU/GPU). Every Pixel-9 GPU figure in this document is arithmetic, not
   measurement.
6. **Whether the 3.2 s is the encoder.** The arithmetic in §5.1 says it is not; only step 1 of §8
   proves it.
7. **Whether ML Drift pre-expands the attention mask** in this shipped `.litertlm`, i.e. whether the
   BMM+broadcast-`ADD` miscompute affects our embeddings. Only the parity gate answers it.
8. **Whether 0.18.0's GPU vision path can even fit in 718 MB free.** PR #3982's numbers are Windows
   PrivateUsage, not Android PSS. The Android equivalent may be lower (mmap'd weights) or higher
   (driver pools). Unmeasured.
9. **Whether `gpu_context_low_priority` / `convert_weights_on_gpu` are settable from Kotlin.** Issue
   #4315 says no, as of 0.19.0; it required a C API setter and a custom build. Treat as
   "requires an unreleased API".
10. **ML Kit EmbeddingGemma 2 availability.** Announced for "the coming weeks" in the 6 Oct 2026 blog;
    no artifact, no API reference, no NPU support statement for Tensor G4. Do not plan on it.
11. **MediaPipe `UniversalEmbedder` performance on a Pixel.** No published latency table for that task
    with EmbeddingGemma 2. The only EmbeddingGemma numbers are the LiteRT-LM ones in §5.1.
12. **The `Priors` provenance.** The 175 ms figure matching the S26 Ultra CPU number exactly is
    suggestive, not evidence. Someone should check the commit that introduced it.
13. **Reddit and X.** Reddit's JSON search endpoint returned 403 from this host; the two Reddit items
    in §6 came through a search index, not a live read. X/Twitter was not retrievable. Treat the
    forum evidence in §6 as the weakest tier in the document.
14. **Whether `Backend.CPU(threadCount)` is honoured on the `:ml` lane thread**, or whether it
    overrides the nice-10 lane's affinity. Source shows the value is passed to native; behaviour is
    untested.

---

## 10. Sources

**Google documentation**
- LiteRT GPU (CompiledModel): <https://ai.google.dev/edge/litert/next/gpu>
- LiteRT GPU (Interpreter, legacy): <https://ai.google.dev/edge/litert/android/gpu>
- LiteRT GPU delegate best practices / serialization: <https://ai.google.dev/edge/litert/performance/gpu>
- LiteRT Kotlin getting started: <https://ai.google.dev/edge/litert/next/android_kotlin>
- LiteRT NPU: <https://ai.google.dev/edge/litert/next/npu>
- Google Tensor SDK (supported SoCs): <https://ai.google.dev/edge/litert/next/tensor-sdk>
- LiteRT-LM on NPU: <https://ai.google.dev/edge/litert/next/litert_lm_npu>
- LiteRT-LM Kotlin (manifest, Backend.GPU, cacheDir): <https://ai.google.dev/edge/litert-lm/android>
- LiteRT-LM embedding models (EmbeddingGemma 2 sample): <https://ai.google.dev/edge/litert-lm/embedding_models>
- MediaPipe Universal Embedder: <https://ai.google.dev/edge/mediapipe/solutions/retrieval/universal_embedder>
- MediaPipe Image Embedder (Pixel 6 CPU/GPU table): <https://ai.google.dev/edge/mediapipe/solutions/vision/image_embedder/android>
- Android NNAPI deprecation: <https://developer.android.com/ndk/guides/neuralnetworks>
- ONNX Runtime NNAPI EP: <https://onnxruntime.ai/docs/execution-providers/NNAPI-ExecutionProvider.html>

**Google source and releases**
- `CompiledModel.kt` / `GpuOptions` / `Options`: <https://github.com/google-ai-edge/LiteRT/blob/main/litert/kotlin/src/main/kotlin/com/google/ai/edge/litert/Model.kt>
- `EmbeddingEngine.kt` / `EmbeddingEngineConfig`: <https://github.com/google-ai-edge/LiteRT-LM/blob/main/kotlin/java/com/google/ai/edge/litertlm/EmbeddingEngine.kt>
- PR #3982 — embedding encoders fully GPU-delegated; composite-arena memory: <https://github.com/google-ai-edge/LiteRT-LM/pull/3982>
- PR #4327 — Android GPU accelerator defaults to OpenCL/OpenGL, WebGPU opt-in: <https://github.com/google-ai-edge/LiteRT-LM/pull/4327>
- PR #4342 — per-vendor GPU memory reporting (Mali = VmRSS − smaps Rss): <https://github.com/google-ai-edge/LiteRT-LM/pull/4342>
- Releases (0.18.0 → 0.19.1 dates): <https://github.com/google-ai-edge/LiteRT-LM/releases>
- EmbeddingGemma 2 blog: <https://developers.googleblog.com/google-ai-edge-with-embeddinggemma-2>

**Benchmarks**
- EmbeddingGemma 2 440M model card (Android table): <https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm>
- EmbeddingGemma 2 740M model card (same table + audio): <https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm>

**Third-party reports**
- flutter_gemma #324 — Mali-G710 WebGPU vision-encoder freeze, `libvndksupport.so`: <https://github.com/DenisovAV/flutter_gemma/issues/324>
- LiteRT-LM #4315 — GPU `initialize()` frame freeze, S25 Ultra: <https://github.com/google-ai-edge/LiteRT-LM/issues/4315>
- LiteRT-LM #2211 — GPU sampler `dlopen`, Pixel 10 Pro: <https://github.com/google-ai-edge/LiteRT-LM/issues/2211>
- LiteRT-LM #2227 — MTP regression on PowerVR: <https://github.com/google-ai-edge/LiteRT-LM/issues/2227>
- LiteRT-LM #1850 — Pixel 8 `clEnqueueNDRangeKernel` failure: <https://github.com/google-ai-edge/LiteRT-LM/issues/1850>
- LiteRT-LM #4007 — 70/140 soft-token cap: <https://github.com/google-ai-edge/LiteRT-LM/issues/4007>
- Dia2-1B-LiteRT — rank-4 limit, BMM bug, GPU no-faster on Pixel 8a: <https://huggingface.co/mlboydaisuke/Dia2-1B-LiteRT>
- LiteRtLmSharp releases — fp16/fp32, cacheDir, cache rebuilds: <https://github.com/OrihuelaConde/LiteRtLmSharp/releases>
- pocketpal-ai #516 — GPU no faster, Tab S8: <https://github.com/a-ghorbani/pocketpal-ai/issues/516>
- ORT #22346 — NNAPI op gaps and deprecation: <https://github.com/microsoft/onnxruntime/issues/22346>
- ORT #24165 — WebGPU on Android not optimized: <https://github.com/microsoft/onnxruntime/issues/24165>
- Google Tensor NPU reverse engineering (root): <https://github.com/qbnasasn/Google-Tensor-Chips>
