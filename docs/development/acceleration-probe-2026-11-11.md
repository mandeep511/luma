# Acceleration probe - Pixel 9 (tokay), 11 November 2026

> **Historical probe.** Current embedding state/config is in
> [`research/embedding-acceleration/`](../research/embedding-acceleration/README.md). This file is
> the read-only binary/device evidence from 11 November.

Scope: which on-device accelerators for the image-embedding path (EmbeddingGemma 2 440M via
LiteRT-LM) **actually exist and work on this phone**, as opposed to which are advertised. Read-only
probe of `app.luma.gallery.debug` on serial `51031VDAQ0008S`; no code, Gradle or git writes.

Method: `adb shell` read-only probes (`getprop`, `dumpsys`, `service list`, `cmd gpu`, `ls`, `cat`),
`run-as` reads of the app's private model/ledger files, and static analysis of the pulled ELF
objects with a hand-written ELF64/AArch64 reader and a TFLite flatbuffer reader (no binutils or NDK
on this host). Symbol sizes, `DT_NEEDED` lists and flatbuffer field values below are read from the
binaries, not from documentation.

**What is and is not measured here.** The only latency evidence on this device is indirect: five
`embed.image` ledger completions 9.3 s and 10.6 s apart, plus the live CPU thread state. The
**3.2 s/photo steady-state figure is the operator's, not mine** — I could not run inference without
changing the app. No GPU number in this document is measured. Section 8 defines the experiment that
would produce one.

---

## 1. Verdict in five lines

1. **The device has a working OpenCL stack** — `/vendor/lib64/libOpenCL.so` (Khronos ICD loader),
   ICD `/vendor/etc/Khronos/OpenCL/vendors/ARM.icd` → `/vendor/lib64/egl/libGLES_mali.so`, which
   exports `clGetPlatformIDs`. Both loaders are in `/vendor/etc/public.libraries.txt`, so an app may
   `dlopen` them.
2. **The app already ships a GPU implementation and never uses it.** `libLiteRt.so` statically links
   `LiteRtStaticLinkedAcceleratorGpuDef`; `liblitertlm_jni.so` statically links
   `litert::tensor::MlDriftClBackend::InitEnvironment`. Both `dlopen("libOpenCL.so")`.
3. **The blocker is model metadata plus one function, not missing hardware.** The container marks
   `tf_lite_vision_adapter` as `backend_constraint = cpu`, and `EmbeddingBackendResolver` collapses
   every vision section into that one value — so **vision is CPU by construction** for this file.
   There is also **no writer** for the `embedding_backend` preference anywhere in the source: no
   setting can turn GPU on.
4. **NNAPI is present but unreachable from this runtime.** The EdgeTPU NNAPI HAL is real and running
   (`android.hardware.neuralnetworks.IDevice/google-edgetpu`, AIDL v4), but LiteRT 2.3 exposes no
   NNAPI accelerator: the only NNAPI-named dynamic symbol is an 8-byte stub.
5. **The vendor TPU dispatch library exists but is the wrong ABI for the app to load.**
   `/vendor/lib64/libedgetpu_litert.so` exports `thr*`/`EdgeTpuCompiler*`, **not** the
   `LiteRtDispatch*` symbols LiteRT looks up, and the model declares no NPU constraint.

---

## 2. Device and firmware

| Fact | Value | Source |
|---|---|---|
| Product / device | `Pixel_9` / `tokay` | `adb devices -l` |
| OS | API 37, Android 16 | `getprop ro.build.version.sdk` |
| SoC | `ro.board.platform=zumapro`, `ro.soc.model=Tensor G4`, `ro.soc.manufacturer=Google` | `getprop` |
| ABI | `arm64-v8a` only | `ro.product.cpu.abilist` |
| RAM | 11,848,804 kB total, **718,736 kB available** at probe time | `/proc/meminfo` |
| Thermal | `Thermal Status: 0`, `soc_therm=36.9 °C`, `battery=38.9 °C` | `dumpsys thermalservice` |
| GLES | `GLES: ARM, Mali-G715, OpenGL ES 3.2 v1.r54p3-00eac0.03d8d836cbf5c9f29d765e58a6bdfb98` | `dumpsys SurfaceFlinger` |
| `ro.opengles.version` | `196610` (`0x30002` = 3.2) | `getprop` |
| EGL / Vulkan driver | `ro.hardware.egl=mali`, `ro.hardware.vulkan=mali` | `getprop` |

Vulkan (`cmd gpu vkjson`, the only compute-relevant subcommand — `cmd gpu` exposes just `vkjson`,
`vkprofiles`, `featureOverrides`):

```
"deviceName" : "Mali-G715"
"apiVersion" : 4211031.0            # 1.4.x
"driverVersion" : 226504704.0
"driverInfo" : "v1.r54p3-00eac0.03d8d836cbf5c9f29d765e58a6bdfb98"
"maxComputeSharedMemorySize" : 32768.0
"maxComputeWorkGroupInvocations" : 1024.0
VK_ARM_shader_core_builtins: shaderCoreCount = 7, shaderWarpsPerCore = 64
```

`dumpsys gpu` reports `Stable Game Driver: unsupported`, `Pre-release Game Driver: unsupported`,
`vulkanVersion = 4210688` (1.4.0), `glesVersion = 196610`, `vkLoadingFailureCount = 0`.

### 2.1 OpenCL — present and app-visible

```
$ ls -la /vendor/lib64/libOpenCL*
-rw-r--r-- 1 root root 51384 libOpenCL-pixel.so
-rw-r--r-- 1 root root 103360 libOpenCL.so

$ cat /vendor/etc/Khronos/OpenCL/vendors/ARM.icd
/vendor/lib64/egl/libGLES_mali.so
```

Note the path: **`/vendor/etc/Khronos/OpenCL/vendors/`**, not the legacy `/vendor/etc/OpenCL/vendors`
(which does not exist here). `libOpenCL.so` is the genuine Khronos loader — its strings include
`Khronos OpenCL ICD Loader`, `external/OpenCL-ICD-Loader/loader/icd.c`, `clIcdGetPlatformIDsKHR`,
`OCL_ICD_VENDORS`, `OCL_ICD_FILENAMES`, and it exports `clGetPlatformIDs` (252 bytes) and imports
`dlopen`. The Mali driver is the ICD: `libGLES_mali.so` (52,975,152 B) exports
`clGetPlatformIDs` (56 B), `clCreateContext` (404 B), `clCreateContextFromType` (288 B).

Both loaders are declared app-linkable:

```
$ cat /vendor/etc/public.libraries.txt
libOpenCL.so
libOpenCL-pixel.so
libedgetpu_client.google.so
libedgetpu_util.so
lib_aion_buffer.so
lib_jpg_encoder.so
libgxp.so
libedgetpu_tachyon.google.so
libedgetpu_litert.so
```

This is the mechanism by which an app may `dlopen("/vendor/lib64/libOpenCL.so")`; it is what Google
Photos-class apps use for `libedgetpu_client`. It is *not* proof of a successful `clGetPlatformIDs`
call — I could not execute code on the device (see §9).

### 2.2 NNAPI / EdgeTPU — present, but not through LiteRT

```
$ service list | grep neural
53  android.hardware.neuralnetworks.IDevice/google-edgetpu: [android.hardware.neuralnetworks.IDevice]

$ cat /vendor/etc/vintf/manifest/android.hardware.neuralnetworks@service-darwinn-aidl.xml
<!-- Input: vendor/google_devices/zumapro/proprietary/gchips/tpu/nnapi_stable_aidl/... -->
<hal format="aidl">
    <name>android.hardware.neuralnetworks</name>
    <version>4</version>
    <fqname>IDevice/google-edgetpu</fqname>
</hal>

$ getprop | grep -E 'nnapi|darwinn|edgetpu'
[init.svc.hal_neuralnetworks_darwinn]: [running]
[init.svc.edgetpu_app_service]: [running]
[init.svc.edgetpu_vendor_service]: [stopped]
[persist.device_config.nnapi_native.current_feature_level]: [7]
[persist.device_config.aconfig_flags.edgetpu_native.allowlist_app4…app12]: []   # 9 keys, all empty; abbreviated
```

The HAL binary is `/vendor/bin/hw/android.hardware.neuralnetworks@service-darwinn-aidl`. The NNAPI
NDK shim is in an APEX, not `/system/lib64`:
`/apex/com.android.neuralnetworks/lib64/libneuralnetworks.so` (4,823,472 B).

No introspection surface exists for it on this build:

```
$ dumpsys neuralnetworks
Can't find service: neuralnetworks
$ cmd neuralnetworks
cmd: Can't find service: neuralnetworks
$ dumpsys android.hardware.neuralnetworks.IDevice/google-edgetpu
Error with service ... while dumping: FAILED_TRANSACTION
```

So the *only* verified facts are: the HAL is registered, its service is running, and the platform
reports NNAPI feature level 7. Whether it will accept this model's ops is **untested and untestable
without writing an NNAPI client**.

---

## 3. What the installed APK actually ships

`pm path` → `/data/app/~~J02OdMutD6meJb_2qIq48Q==/app.luma.gallery.debug--V785o0-s5ExiSHf7HWbPg==/base.apk`
(355,420,184 B). `.../lib/arm64/` is **empty** — `extractNativeLibs=false`, so the libraries are
mapped from the APK.

| Library | Bytes | Relevance |
|---|---|---|
| `liblitert_jni.so` | 529,296 | LiteRT Java/Kotlin JNI (`Accelerator.GPU`) |
| `libLiteRt.so` | 5,629,696 | LiteRT runtime; accelerators statically linked |
| `liblitertlm_jni.so` | 22,155,680 | LiteRT-LM engine incl. ML Drift |
| `libmediapipe_tasks_jni.so` | 14,365,544 | MediaPipe Tasks (ML Drift + TFLite GPU) |
| `libonnxruntime.so` | 34,208,680 | ONNX (faces) |
| `libonnxruntime4j_jni.so` | 122,576 | ONNX JNI |

**Not present in the APK:** `libOpenCL.so`, `libOpenCL-pixel.so`, any `libLiteRtDispatch*.so`, any
`libtensorflowlite_gpu_delegate.so` / `libLiteRtGpuAccelerator.so`. The GPU path therefore relies on
the platform `libOpenCL.so` (§2.1), and the NPU path has no dispatch library at all.

### 3.1 `libLiteRt.so` — GPU is compiled in, over OpenCL

```
DT_NEEDED: libdl.so, libGLESv3.so, libEGL.so, libm.so, liblog.so, libc.so
DEF LiteRtStaticLinkedAcceleratorGpuDef        (type=1 size=8)
DEF LiteRtStaticLinkedAcceleratorCpuDef        (type=1 size=8)
DEF LiteRtRegisterNpuAccelerator               (size=708)
DEF TfLiteInterpreterOptionsSetUseNNAPI        (size=8)      <-- stub
DEF TfLiteXNNPackDelegateCreateWithThreadpool  (size=1248)
```

Strings in the same object: `clCreateProgramWithSource`, `clCreateBuffer`, `clEnqueueNDRangeKernel`,
`clCreateContext`, `libOpenCL.so`, `libOpenCL-pixel.so`. So the statically linked GPU accelerator is
**ML Drift over OpenCL**, and it resolves the loader at runtime rather than linking it.

`TfLiteInterpreterOptionsSetUseNNAPI` at 8 bytes is a return-only stub — consistent with LiteRT 2.x
dropping NNAPI from the new `Accelerator` enum (`CPU`/`GPU`/`NPU` only, per `Backends.kt`). The
object does still contain NNAPI delegate strings (`TfLiteNnapiDelegate`, `ANeuralNetworksCompilation_create`,
`libneuralnetworks.so`), but **no `TfLiteNnapiDelegateCreate` symbol is exported**, so there is no
supported way to construct it.

### 3.2 `liblitertlm_jni.so` — LiteRT-LM's GPU backend is ML Drift/OpenCL

```
DT_NEEDED: libandroid.so, libz.so, libGLESv2.so, libEGL.so, libGLESv3.so,
           liblog.so, libdl.so, libm.so, libc.so
```

Mangled/qualified symbols recovered from `.rodata`:

```
static absl::Status litert::tensor::MlDriftClBackend::InitEnvironment(Environment *)
litert::tensor::MlDriftClBackend::CreateInputBuffer(...)
litert::tensor::MlDriftClBackend::CopyTensorToBuffer(...)
litert::tensor::MlDriftMixinTag
litert::ml_drift::CreateMlDriftWebGpuDelegate(...)      # WebGPU variant, needs a Dawn adapter
Java_com_google_ai_edge_litertlm_LiteRtLmJni_nativeCreateEmbeddingEngine
```

and the loader strings `libOpenCL.so`, `libOpenCL-pixel.so`, `libOpenCL-car.so`.

Notably **`MlDriftVulkan` does not appear in this object** (it does appear in
`libmediapipe_tasks_jni.so`). LiteRT-LM's `Backend.GPU()` on this build is OpenCL, full stop.

### 3.3 `libmediapipe_tasks_jni.so` — a second, independent GPU stack

Contains `MlDriftOpenCl`, `MlDriftVulkan`, `MlDriftWebGpu`, the legacy `TfLiteGpuDelegate`
(`TfLiteGpuDelegate Prepare/Invoke`, `third_party/tensorflow/lite/delegates/gpu/gl/gl_shader.cc`),
plus `#pragma OPENCL EXTENSION ucl_wave_matrix` / `cl_qcom_inline_asm` kernel sources. MediaPipe
Tasks GPU is genuinely available in this build — it just has no embedder model to run (§8, path D).

---

## 4. The model payload, and why vision is CPU today

`/data/data/app.luma.gallery.debug/files/models/search/embeddinggemma-2-text-vision-440m.litertlm`
(387,710,976 B). The XNNPACK weight caches beside it are the proof of the current execution path:

```
70,930,728  embeddinggemma-...litertlm_1793025414_387710976.text_encoder.xnnpack_cache
217,562,184 embeddinggemma-...litertlm_1793025414_387710976.vision_encoder.xnnpack_cache
1,575,160   embeddinggemma-...litertlm_1793025414_387710976.vision_adapter.xnnpack_cache
```

Three XNNPACK caches = three CPU graphs. No ML Drift/OpenCL cache file exists.

### 4.1 Container header (magic `LITERTLM`, major 1, headerEnd = 1552)

Eleven sections; `type=3` carries the TFLite graph + metadata, `type=7` carries the external weights:

| # | `model_type` | Byte range | Size | Declared constraint |
|---|---|---|---|---|
| 2 | `tf_lite_embedder` | 4,734,976 – 7,884,056 | 3,149,080 | — |
| 3 | `tf_lite_text_encoder` | 7,897,088 – 29,147,808 | 21,250,720 | *(none → CPU+GPU)* |
| 4 | `tf_lite_vision_encoder` | 29,163,520 – 34,368,344 | 5,204,824 | *(none → CPU+GPU)*, `prefer_activation_type=fp16` |
| 5 | `tf_lite_vision_adapter` | 34,373,632 – 34,385,400 | 11,768 | **`backend_constraint=cpu`** |
| 6 | `tf_lite_end_of_vision` | 34,390,016 – 34,392,756 | 2,740 | — |
| 9 | weights | 169,869,312 – 386,138,112 | 216,268,800 | — |
| 10 | weights | 386,138,112 – 387,710,976 | 1,572,864 | — |

The critical detail: **only the 11.8 KB adapter is pinned to CPU.** The 5.2 MB vision-encoder graph
and its 216 MB weight blob declare no constraint, and the encoder asks for `fp16` activations — i.e.
the file itself is written for a GPU run.

But `EmbeddingBackend.kt` (`LiteRtLmHeader.parse`) keeps one constraint per modality and lets the
**last** vision section win, with the comment "the adapter is usually last and carries the CPU
constraint". Adapter last ⇒ `vision = {CPU}` ⇒ `pairVision()` can never return `Gpu`. So the app
turns off the very path the model enables.

### 4.2 Vision-encoder graph, decompiled from the container

Extracted bytes `29,163,520 … 34,368,344` (`dd bs=4096 skip=7120 count=1271`) parse as a TFLite
flatbuffer (`TFL3`, schema v3, `description: "MLIR Converted."`):

```
subgraphs: 226      tensors (main): 1,729      ops (total): 4,298
buffers:   5,701 total, 146 with inline data (208,816 B)   -> weights are external

  MUL                  x1226      SOFTMAX              x32
  ADD                   x422      GELU                 x32
  SLICE                 x392      NOT_EQUAL            x12
  RESHAPE               x340      LOGICAL_AND           x8
  FULLY_CONNECTED       x230      ONE_HOT               x6
  <builtin 206>         x224      LESS / GREATER_EQUAL  x4
  DEQUANTIZE            x224      CAST / SIN / COS      x4
  MEAN                  x224      DIV / SIGN            x4
  RSQRT                 x224      SELECT_V2             x4
  CONCATENATION         x194      FLOOR_MOD             x4
  SUB                   x132      SUM / REDUCE_MAX      x2
  QUANTIZE              x128      EQUAL / REDUCE_ALL    x2
  TRANSPOSE             x128      LOGICAL_NOT           x2
  BATCH_MATMUL           x66
  CONV_2D                  0      DEPTHWISE_CONV_2D      0
```

Subgraphs 0 and 1 are two copies of the same 1,477-op main graph, so the histogram counts the main
graph twice; the 224 six-op subgraphs (2…225) are counted once each.

Findings that change the decision:

- **It is a 32-block transformer, not a CNN.** `SOFTMAX`×32 and `GELU`×32 fix the depth; tensor names
  are `[1, 1260, 768]` and `[1, 1260, 12, 64]` (sequence 1260, hidden 768, 12 heads × 64). There are
  **zero convolutions** — patch embedding and projections are `FULLY_CONNECTED`.
- **The 224 small subgraphs are RMSNorm**, six ops each, named
  `XlaCallModule_odml.rms_norm.impl_N` — e.g. subgraph 2 is `MUL → MEAN → ADD → RSQRT → MUL → MUL`
  over `[1,1260,768]`.
- **224 ops use builtin code 206**, whose last input is an `INT32[1]` tensor named
  `rms_norm/composite`. The graph is XLA-derived (`XlaCallModule_odml`) and the runtime binary
  contains `STABLEHLO_COMPOSITE`; code 206 is almost certainly that composite op. *Identity inferred
  from graph structure, not resolved from the enum* — the op-name literals in `libLiteRt.so` are not
  stored in enum order, so I could not index the table.
- **Mixed precision layout:** 128 `QUANTIZE` + 224 `DEQUANTIZE` around int8 weights, with
  `prefer_activation_type=fp16` requested. Any delegate must handle dequantize-fused matmul plus a
  composite op, in every block.

This is the single most important risk signal for every GPU path: a delegate that cannot take
`STABLEHLO_COMPOSITE` (or the 392 `SLICE` / 340 `RESHAPE` pattern) will partition the graph, and
CPU↔GPU ping-pong on a 32-block model is usually *slower* than pure CPU.

---

## 5. Current measured state (the baseline to beat)

Ledger `databases/luma-ml.db` (`ml_work_item`), pulled read-only, 23,518 assets:

| node | queued (0) | running (1) | done (2) | failed (3) | skipped (5) |
|---|---|---|---|---|---|
| `embed.image` | **23,091** | 2 | **5** | 0 | 0 |
| `detect.face` | 20,651 | 16 | 2,248 | 183 | 0 |
| `face.embed` | 8 | 8 | 1,438 | 0 | 794 |
| `detect.obj` | 0 | 0 | 0 | 0 | 20 (`model_absent`) |

`embed.image` has produced **five** vectors, at `12:20:07.378`, `12:20:16.640` (Δ 9.26 s),
`12:20:27.192` (Δ 10.55 s), `12:28:52.032`, `17:16:10.213`. Those first deltas are cold-start
(includes engine init), so they are an upper bound, not steady state.

Live process state (`top -H -p <ml pid>`), which is the strongest available evidence that nothing is
on the GPU:

```
43 threads total
TID 31346  PR 30 NI 10  TIME+ 8:44.14  luma-ml-cpu-lit   app.luma.gallery.debug:ml
TID 31345  PR 18 NI -2  TIME+ 0:00.00  luma-ml-cpu-big   app.luma.gallery.debug:ml
TID 18259  PR 20 NI  0  %CPU 40.6      DefaultDispatch   app.luma.gallery.debug:ml
... 10 x DefaultDispatch (XNNPACK/pthreadpool workers)
```

`luma-ml-cpu-lit` at nice 10 with 8 h 44 m of CPU time is the bulk embedding lane. `DefaultDispatch`
is pthreadpool's default worker name, i.e. XNNPACK.

`dumpsys gpu` does list the app, but only for rendering:

```
appPackageName = app.luma.gallery.debug
cpuVulkanInUse = 0
createdGlesContext = 0
createdVulkanDevice = 1
createdVulkanSwapchain = 0
vulkanApiVersion = 0x401000
```

That is HWUI/Compose on Vulkan (`ro.hwui.use_vulkan=true`), not ML compute: no swapchain, no CPU
Vulkan, and no GPU/NPU lane thread exists — the process only ever runs `luma-ml-cpu-lit`,
`luma-ml-cpu-big`, `luma-ml-decode` and `luma-ml-conduct`. There is no OpenCL or ML Drift cache file
beside the model either.

**No `embedding_backend` key exists** in `shared_prefs` or `files/datastore/luma_settings.preferences_pb`
(the datastore holds only `ai.understand_enabled`, `ai.faces`, `ai.model_downloads`), which matches
the code default of `EmbeddingBackend.Cpu`.

Arithmetic for planning, at the operator's 3.2 s/photo: 23,091 × 3.2 s = **20.5 h** of pure invoke
time. At a measured 1.5 s it would be 9.6 h. Everything in §8 is judged against that.

### 5.1 A cost-model bug worth fixing regardless

`AndroidTaskExecutor.Priors` declares `IMAGE_CPU = 175 ms`, `IMAGE_GPU = 120 ms`,
`IMAGE_NPU = 90 ms`. Against the observed 3.2 s that is **~18× optimistic**, so the conductor admits
image quanta it cannot finish inside `Q_mode`, and any GPU result will also be mis-predicted. The
comment above the NPU constants already says they "must not be read as a claim" — the same is true
of `IMAGE_GPU`.

---

## 6. Decision table

Availability is graded **Verified** (I read it in a binary or a `dumpsys`/`getprop`), **Inferred**
(consistent evidence, not executed), or **Absent**.

| # | Path | Evidence | Available on this Pixel 9 | Expected gain | Risk | Exact next step |
|---|---|---|---|---|---|---|
| **A** | LiteRT-LM `Backend.GPU()` for **vision** | `MlDriftClBackend::InitEnvironment` in `liblitertlm_jni.so`; `libOpenCL.so` + Mali ICD present; vision encoder declares no constraint and `prefer_activation_type=fp16` | **Inferred yes**, blocked by app logic: adapter pins `vision=CPU`; no pref writer | Unknown; plausibly 2–5× if the 216 MB encoder delegates fully, **0× if it hangs** | Highest: a real image batch "made no progress on GPU" on Pixel 11 Pro (`MlHost.kt`); 224 composite ops invite partitioning; 718 MB free vs 427 MB GPU class | Allow `Gpu` for `vision` when the *encoder* section declares it (keep adapter on CPU), add a 30 s per-invoke watchdog, then run §8 |
| **B** | LiteRT-LM `Backend.GPU()` for **text** | Same symbols; text encoder declares no constraint | **Verified reachable** (only `embedding_backend` pref missing) | ~0 for indexing — text is one short sequence per image; helps query latency only | Low; already known not to fix image throughput | Not worth a batch; useful only for search-as-you-type |
| **C** | Extract vision encoder → `CompiledModel(Accelerator.GPU)` | Graph is a self-contained `TFL3` at a known offset; `LiteRtRunner(path, gpu=true)` already exists in `Backends.kt`; `LiteRtStaticLinkedAcceleratorGpuDef` linked | **Inferred yes**, but needs re-packing: 216 MB weights are a separate section (146/5,701 buffers inline) | Same ceiling as A, without LiteRT-LM's scheduler | Model surgery (weight re-pack + tokenizer/soft-token contract) is days, and still hits the composite-op problem | Spike: fuse sec4 graph + sec9 weights into one `.tflite`, load on GPU, compare one image's hidden state against CPU |
| **D** | MediaPipe `ImageEmbedder` GPU | `libmediapipe_tasks_jni.so` contains `MlDriftOpenCl`, `MlDriftVulkan`, `TfLiteGpuDelegate` | **Verified present**, no embedder `.tflite` in the APK | Same ceiling | Needs a graph with MediaPipe's expected signature; ignores the shipped `.litertlm` | Only if C fails and a SigLIP→embedder export is cheap |
| **E** | NNAPI (`google-edgetpu`) | HAL AIDL v4 registered + running, feature level 7, NDK shim in APEX | **Absent for this runtime**: `TfLiteInterpreterOptionsSetUseNNAPI` is an 8-byte stub; no `TfLiteNnapiDelegateCreate`; NNAPI deprecated in 15+ | Unknown, likely large *if* it accepted the graph | Needs a hand-written `ANeuralNetworks` client + on-device compile; empty `allowlist_app*`; `edgetpu_vendor_service` is stopped | Do not start. Revisit only if Google publishes an NNAPI path for LiteRT again |
| **F** | Vendor TPU via `libedgetpu_litert.so` | Real DarwiNN LiteRT dispatch build (`//third_party/darwinn/litert/dispatch`), exports `thrContextCreate`, `thrGraphAddEdge`, `EdgeTpuCompilerCompileFlatbuffer` | **Absent as an app-loadable dispatch**: exports **no `LiteRtDispatch*`** symbol, so `LiteRtRegisterNpuAccelerator` cannot use it; model declares no NPU constraint | Potentially the largest (TPU), and it is the only path with a compiler on device | Vendor allowlist, model AOT recompile, `LiteRtDispatch` ABI mismatch, `edgetpu_vendor_service` stopped | Out of scope without vendor cooperation; record as a lead only |
| **G** | Vulkan compute | Vulkan 1.4, 7 shader cores, 1024 invocations, 32 KB shared | **Absent as a runtime**: LiteRT has no Vulkan accelerator; `MlDriftVulkan` exists only inside the MediaPipe binary and is not exposed | — | Writing a 32-block ViT in Vulkan is a project, not a probe | Reject |
| **H** | CPU-path tuning (not acceleration) | `luma-ml-cpu-lit` runs at nice 10; 10 XNNPACK workers exist; XNNPACK weight cache is warm (217 MB) | **Verified** | Unknown, possibly 1.3–2× from lane/thread placement | Touches the scheduler, not the model; masks the real problem | Check whether `EmbeddingEngineConfig` exposes a thread count at all; if not, this needs a runtime change |

**Recommendation:** A first (cheapest, reversible, and it is the path the model was written for),
with C as the fallback if A stalls. Everything else is either blocked by an ABI/vendor boundary (E,
F), missing from the runtime (G), or a rewrite (C, D).

---

## 7. Advertising-only, and other red herrings

- **`graphics.gpu.profiler.support.*` = true** — profiling counters for Perfetto, not compute access.
- **`persist.device_config.aconfig_flags.edgetpu_native.allowlist_app4…12` are all empty.** The
  presence of these keys is often read as "TPU is open to apps"; the values say no app is allowlisted.
- **`init.svc.edgetpu_app_service: running` vs `init.svc.edgetpu_vendor_service: stopped`** — the
  app-facing service is up, the vendor service that would arbitrate direct TPU use is not.
- **`dumpsys neuralnetworks` / `cmd neuralnetworks` do not exist.** Any doc claiming to enumerate
  NNAPI devices with those commands is wrong for Android 16.
- **Vulkan 1.4 on a Mali-G715** is real but irrelevant: no shipped runtime consumes it for this model.
- **"LiteRT GPU delegate" is not a separate download here.** It is statically linked into
  `libLiteRt.so`; there is no `libtensorflowlite_gpu_delegate.so` to add.
- **`libedgetpu_litert.so` is not a drop-in dispatch library** for the public LiteRT NPU API (§1,
  item 5), despite the name and despite being in `public.libraries.txt`.

---

## 8. Parity gate (do not ship a delegate that is fast but wrong)

The existing contract in `docs/architecture/ml-runtime.md` §4.6 already requires cosine ≥ 0.995
against a CPU reference on golden inputs. Concretely, for this path:

1. **Corpus.** 20 fixed assets, chosen by `asset_id` and frozen in the experiment record, covering
   the library's real spread — `ml_asset` is 20,105 JPEG / 1,316 PNG / 258 HEIC / 29 WebP, 2,608
   screenshots, 3,349 rotated, width 0…8,266. Include at least one HEIC, one PNG, one screenshot,
   one rotated, one very small and one very large asset.
2. **Reference.** CPU run with `EmbeddingBackend.Cpu`, 256-D truncated vectors captured to a file
   keyed by `asset_id` + model sha. This is the *only* thing the accelerated run is compared to.
3. **Candidate.** The same 20 assets through the accelerated path, same truncation, same model file.
4. **Accept:** per-asset `cosine ≥ 0.995`, **and** mean ≥ 0.999, **and** no asset below 0.99.
   Embeddings are not detection boxes: a wrong vector silently degrades every search result, and it
   is unrecoverable once 23k rows are written.
5. **Latency.** Report p50/p95/p99 over ≥ 20 invokes after 3 warm-ups, plus cold start
   (engine init) separately. `benchmark` build type only, per the project's performance rule.
6. **Stability.** A 30 s per-invoke watchdog. A hang is a **fail**, not a retry: `MlHost.kt` records
   that a real image batch made no progress on GPU, and `compute()` holds a lock, so one hung invoke
   stalls the whole embedding stream.
7. **Resources.** Peak PSS delta and `dumpsys gpu` graphics memory delta; the slot declares
   `hotBytes = 700 MB` and the device had 718 MB available.
8. **Thermal.** Start at `Thermal Status: 0`; abort the run if it reaches 2, and record it.
9. **Kill criteria.** Any of: hang, cosine fail, p95 worse than CPU, or LMK. On kill, the delegate is
   disabled for this `(model sha, runtime version, Build.FINGERPRINT)` and CPU is restored — the
   existing `noteFallback()` path already does exactly this.

Only after 1–9 pass may a speedup be stated, and it must be stated as
`p95(GPU) / p95(CPU)` on those 20 assets at that thermal state.

---

## 9. What cannot be done without root or app changes

- **Cannot flip the backend from outside.** `embedding_backend` has a reader
  (`MlHost.kt:458`) and **no writer**. Writing `shared_prefs/luma_ml_runtime.xml` via `run-as` would
  modify app state, which this probe was not authorised to do — and it would still resolve
  `vision=CPU` (§4.1), so it would prove nothing.
- **Cannot execute a test binary.** There is no NDK on this host, no compiler on the device, and
  `/data/local/tmp` writes are device modifications. So `clGetPlatformIDs` returning a platform is
  **inferred** from the ICD + loader + driver exports, not observed.
- **Cannot enumerate NNAPI device capabilities.** The HAL does not implement `dump`
  (`FAILED_TRANSACTION`) and `ANeuralNetworksModel_getSupportedOperationsForDevices` needs a client.
- **Cannot load the vendor TPU dispatch library** — wrong symbol namespace, no NPU constraint in the
  model, and no `libLiteRtDispatch*.so` in `nativeLibraryDir` (`findNpuLibraryDir` would return null,
  producing the existing `"no libLiteRtDispatch*.so packaged"` rejection).
- **Cannot re-export the model** (fusing the 216 MB external weights into a standalone `.tflite`)
  without touching the app's model pipeline.
- **Cannot measure steady-state CPU latency** without either app logging or a benchmark run; the
  256 KiB logcat ring had already rotated (`logcat -g`: 253/256 KiB consumed), so no `LumaIndex`
  timings survived.

---

## 10. Open questions

1. Does ML Drift/OpenCL accept `STABLEHLO_COMPOSITE` (code 206)? If not, path A partitions at every
   RMSNorm and is likely a loss. Answer by loading the extracted graph on GPU and reading the
   delegate's partition report.
2. Was the Pixel 11 Pro "no progress" a hang or a silent CPU fallback? `MlHost.kt` says "made no
   progress"; the distinction decides whether A needs a watchdog or just a correctness check.
3. Does `EmbeddingEngineConfig` in litertlm 0.18.0 expose thread count or fp16/activation options?
   The app only sets `modelPath`, `backend`, `visionBackend`. The AAR was not resolvable on this host
   (no `litertlm` entry in `~/.gradle/caches/modules-2`), so this is unverified.
4. Would re-exporting the container with `backend_constraint=gpu` on the *adapter* be enough to let
   the existing resolver pick GPU — or does the adapter genuinely need CPU (fp32-only ops)? The
   11.8 KB adapter is cheap either way; the 216 MB encoder is what matters.

---

## 11. Appendix — exact commands

```powershell
$adb = "C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
$S   = "51031VDAQ0008S"

# hardware / firmware
& $adb -s $S shell getprop | Select-String -Pattern 'nnapi|neural|tpu|edgetpu|gpu|opencl|vulkan'
& $adb -s $S shell dumpsys SurfaceFlinger          # GLES: ARM, Mali-G715, OpenGL ES 3.2 v1.r54p3-...
& $adb -s $S shell dumpsys gpu
& $adb -s $S shell cmd gpu vkjson                  # deviceName Mali-G715, apiVersion 1.4.x
& $adb -s $S shell service list | Select-String neural

# OpenCL
& $adb -s $S shell ls -la /vendor/lib64/libOpenCL*
& $adb -s $S shell cat /vendor/etc/Khronos/OpenCL/vendors/ARM.icd
& $adb -s $S shell cat /vendor/etc/public.libraries.txt
& $adb -s $S pull /vendor/lib64/libOpenCL.so .
& $adb -s $S pull /vendor/lib64/egl/libGLES_mali.so .      # 52 MB; exports clGetPlatformIDs

# NNAPI / TPU
& $adb -s $S shell cat /vendor/etc/vintf/manifest/android.hardware.neuralnetworks@service-darwinn-aidl.xml
& $adb -s $S shell ls -la /apex/com.android.neuralnetworks/lib64/libneuralnetworks.so
& $adb -s $S shell dumpsys android.hardware.neuralnetworks.IDevice/google-edgetpu   # FAILED_TRANSACTION

# app payload
& $adb -s $S shell pm path app.luma.gallery.debug
& $adb -s $S shell "unzip -l /data/app/.../base.apk | grep 'lib/arm64-v8a'"
& $adb -s $S shell run-as app.luma.gallery.debug sh -c 'find . -name "*.litertlm" -o -name "*.xnnpack_cache"'

# model header + vision graph (read-only, streamed to host; nothing written on device)
& $adb -s $S exec-out run-as app.luma.gallery.debug `
    dd if=files/models/search/embeddinggemma-2-text-vision-440m.litertlm bs=4096 count=300 > eg2_header.bin
& $adb -s $S exec-out run-as app.luma.gallery.debug `
    dd if=files/models/search/embeddinggemma-2-text-vision-440m.litertlm bs=4096 skip=7120 count=1271 > vision_encoder.tflite

# live baseline
& $adb -s $S shell ps -A | Select-String luma
& $adb -s $S shell "top -H -b -n 1 -p <ml-pid>"
& $adb -s $S exec-out run-as app.luma.gallery.debug cat databases/luma-ml.db > luma-ml.db
& $adb -s $S exec-out run-as app.luma.gallery.debug cat databases/luma-ml.db-wal > luma-ml.db-wal
```

Host-side parsers used (throwaway, in the temp dir, not committed): an ELF64 reader for
`DT_NEEDED`/`.dynsym`/`.rodata` strings, a LiteRT-LM container-header reader, and a TFLite
flatbuffer reader for `operator_codes`/subgraphs/tensors.

Nothing on the device was modified: no root, no unlock, no package install, no preference write, no
file written outside the host temp directory.
