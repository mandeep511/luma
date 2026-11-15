# Embedding runtime internals and NPU preflight — 15 November 2026

**Scope:** static source/binary inspection and host prerequisite probes. No device or Gradle work was performed by this investigation. New latency, memory, retrieval quality, exact-model NPU compilation and NPU execution are **UNMEASURED** here. Device results belong in the qualification record, not this source analysis.

## Reproduce the inspected runtime

The app pins LiteRT-LM Android **0.19.1**. The host Python packages are **0.19.2**, so Python capabilities do not establish the packaged Android API. The inspected cached arm64 `liblitertlm_jni.so` is **22,692,856 bytes**, SHA-256 `1b2a020e948136e5560703ab85600d0b6bc39e34223f6c0fa6fb30d454316bd5`. Source references below use the official `v0.19.1` tag; web main can differ.

Instruments: RE-lab JDK `javap`, Python `pyelftools` for ELF tables, Capstone for the exported JNI create routine's ARM64 call sites, and official upstream source. The ELF has 358 dynamic symbols and no full symbol table. `nativeCreateEmbeddingEngine` is exported at `0x692a94`, size 2964; `nativeComputeEmbeddingBatch` at `0x693c24`, size 756. This was targeted triage, not a complete native decompilation or proof that every tagged optimization executes on device.

The real AAR exposes nullable vision backend, `maxInputLength`, `visionTokensPerImage`, activation dtype and batch APIs. It does not expose native lazy-multimodal loading. `ModelInfo.Embedding.signatureSelection()` and `.dimension()` are methods, not base `ModelInfo` properties. [Pinned Kotlin configuration](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/kotlin/java/com/google/ai/edge/litertlm/EmbeddingConfig.kt).

## Correct execution model: an image uses both stages

An image is preprocessed and encoded into soft tokens, then those tokens pass through the main embedding transformer. `ProcessAndCombineContents()` invokes the vision executor; `ComputeEmbeddingInternal()` then invokes the main embedding executor, whose `RunEncoderForTokens()` executes the compiled encoder. Pinning the indexing role's main backend to CPU does not remove an unused sibling: it moves a real stage of image embedding to CPU. The relative cost of the two stages on this device is **UNMEASURED** in this investigation. Compare CPU/GPU and GPU/GPU using identical image bytes and selected signatures before choosing. [Engine execution](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/core/embedding_engine_impl.cc), [embedding executor](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/executor/embedding_litert_compiled_model_executor.cc).

A query-only engine can omit the vision executor through the public API:

```kotlin
EmbeddingEngineConfig(
    modelPath = modelPath,
    backend = Backend.GPU(),
    visionBackend = null,
    visionTokensPerImage = null,
    maxInputLength = 128,
    cacheDir = separatelyKeyedCache,
)
```

The JNI bridge translates the empty vision name into an absent optional. `EmbeddingEngineSettings.CreateDefault()` creates vision settings only when that optional is present. Both nulls are required: specifying vision tokens without vision settings fails initialization. Whether this improves open memory or latency, and whether vectors agree with a combined engine, remains **UNMEASURED** here. [JNI bridge](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/kotlin/java/com/google/ai/edge/litertlm/jni/litertlm.cc), [settings construction](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/engine/embedding_engine_settings.cc).

## Signature budgets, batching and memory

`maxInputLength` chooses static signatures. Selection includes shorter signatures through the first signature whose capacity is at least the requested budget. Thus 32/64/128 can select the same graph set; record available capacities before interpreting a sweep. The main encoder chooses the smallest selected signature fitting the actual token sequence. Image soft tokens and special tokens consume that capacity too. A text-only budget is not automatically safe for images. Metadata-based selected capacities are an inference from the algorithm, not a compile trace. [Signature selection](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/executor/model_signature_utils.cc).

The native `ComputeEmbeddingBatch()` processes inputs in a loop. It does not establish parallel hardware batching. Ledger batches can still amortize claim queries, transactions and fsyncs, and decoding can overlap inference, but the batch method alone is not evidence of a throughput multiplier. [Batch implementation](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/core/embedding_engine_impl.cc).

Tagged GPU compilation requests full delegation to avoid unused CPU arenas for composite decomposition subgraphs. The utility layer enables constant sharing and program/weight serialization. These are concrete source mechanisms to inspect, not a measured explanation of the historic multi-GB transient. Confirm the actual selected signatures, cache bytes, external stage-labeled PSS and repeat opens. Output truncation to 256 dimensions happens after encoder execution, so it is not evidence of reduced encoder compute. [Compiler](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/executor/embedding_litert_compiled_model_executor.cc), [GPU/cache utilities](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/executor/litert_compiled_model_executor_utils.cc).

## Dedicated debug probe and limits

`core/ml/src/debug/.../EmbeddingProbeService.kt` runs one engine on a dedicated thread in `:embedding_probe`, without opening the production runtime, databases or index. The application must skip its DI graph for that process. The service verifies the existing model's size and `.ok` identity, serializes requests, records stage markers and battery/thermal/PSS snapshots, rejects subsequent work above thermal 2 or below 15% battery, and closes on its owning thread. It does not bound an individual hung native call; a process restart remains the recovery boundary.

Outputs are app-private `files/embedding-probe/<runName>.json`, updated atomically after each stage. The exact query text and vectors are private raw evidence; do not commit them. Native invoke timings exclude image prep and report persistence. Stage PSS is post-stage evidence and cannot replace external sampling of an open transient. Test images use production `ImageSource.encodedForEmbedding` at max side 512 and JPEG90, without a thumbnail; MediaStore width, height, MIME type, orientation, size and modified time are read. `ImageDecoder` applies EXIF orientation, so the orientation field must not trigger a second rotation. Probe refs have no catalog revision and never write catalog state.

The enhanced probe inspects `ModelInfo` before `open_begin` and closes its metadata handle before creating the engine. It records reported text/vision signature choices and explicitly labels inferred selected capacities. These source enhancements require their own rebuilt APK; they do not retroactively describe an earlier installed artifact.

```powershell
& $adb -s $serial shell am startservice -n app.luma.gallery.debug/app.luma.core.ml.service.EmbeddingProbeService --es runName query128 --es textBackend gpu --es visionBackend none --ei maxText 128 --es queries 'aadhaar~black tshirt' --ei holdMs 2000
# Existing frozen image IDs: pass --ela ids ..., --es visionBackend gpu, --ei tokens 140.
```

This is a direct native probe. A successful probe does not prove the production search admission path or permit a mixed-basis index.

## NPU: measured prerequisites, not an impossible-hardware claim

Current official support tables and EmbeddingGemma V2 precompiled bundles target G5/G6. A Google maintainer separately recommended experimenting with `target=Tensor_G4` and described upcoming limited Model Garden support. These statements justify a compiler probe; neither qualifies this 440M model on G4. The official 740M G5/G6 bundles are a different artifact and cannot substitute for an exact G4 graph. [Support table](https://developers.google.com/edge/litert/next/tensor-sdk), [SLM bundles](https://developers.google.com/edge/tensor-sdk/slm-compilation), [maintainer response](https://github.com/google-ai-edge/LiteRT/issues/10740).

**MEASURED host preflight:** installed Windows `ai-edge-litert` 2.3.0 contains the Google Tensor Python backend and a G3/G4/G5/G6 target enum, but the native vendors directory contains only Intel compiler/dispatch DLLs. No `ai_edge_litert_sdk_google_tensor` module was installed. Existing Ubuntu-22.04 WSL is x86_64; its system Python has neither LiteRT nor the Tensor SDK. No existing 440M model was found in the checked main `ml/models`, audit `ml` or prior audit temp directories. This was a bounded search, not a claim about every disk location. No model was downloaded.

The official PyPI stable SDK installer **2.3.0** is a 13,533-byte source archive (SHA-256 `88f514c9dc8afa76671fe82b442b581768cb72a52d9ba3274bae76a19d09a18c`); nightly **2.4.0.dev20261114** is 13,668 bytes. Inspection in memory, without executing setup, found that both default to this public compiler URL and accept a beta tarball override:

```
https://redirector.gvt1.com/edgedl/tensor-ml-sdk/sdk/releases/6.1.0/litert_plugin_compiler.tar.gz
```

**MEASURED access failure:** that URL returned **HTTP404** for both HEAD and a GET requesting only byte 0. Public installer availability therefore does not establish accessible compiler binaries. The installer runs its native setup only on Linux x86_64. [Stable installer package](https://pypi.org/project/ai-edge-litert-sdk-google-tensor/), [nightly package](https://pypi.org/project/ai-edge-litert-sdk-google-tensor-nightly/). Machine-readable evidence is [the preflight report](../../../../ml/acceleration/npu_probe/preflight-2026-11-15.json).

Next executable checks, once a valid official SDK archive and existing model copy are available:

```sh
# Existing Linux environment; do not install an OS or change global packages.
python3 -c 'import ai_edge_litert_sdk_google_tensor as s; print(s.path_to_sdk_libs())'
python3 -c 'from ai_edge_litert.aot.vendors.google_tensor.target import SocModel; print(SocModel.TENSOR_G4)'
```

Use an isolated Python environment with matched LiteRT/compiler versions. The installed AOT API accepts:

```python
from ai_edge_litert.aot import aot_compile as aot_lib
from ai_edge_litert.aot.vendors.google_tensor import google_tensor_backend  # registers backend
from ai_edge_litert.aot.vendors.google_tensor.target import Target, SocModel
result = aot_lib.aot_compile(
    "verified-extracted-section.tflite",
    output_dir="g4-eligibility",
    target=[Target(SocModel.TENSOR_G4)],
    keep_going=False,
)
```

This command was **NOT RUN**. Before it is valid, extract the intended graph and preserve/resolve any external-weight buffers from the existing `.litertlm` bundle; do not hand the container itself to the TFLite AOT compiler. The installed `litert_lm_builder` supplies container schemas and header inspection, but no exact model section was available to inspect here. Start with a bounded signature/section eligibility check and retain the literal compiler failure if it fails. An enum, partitioning percentage, or successfully emitted file is not NPU execution or retrieval qualification. Record on-device delegated coverage, runtime compatibility, latency, memory and ranking before activation.

## Remaining decisions

The first candidate comparison is true text-only GPU versus combined GPU, then CPU/GPU versus GPU/GPU image execution at 140 tokens with the same bytes. Only after those facts are stable should a 70-token candidate be judged by retrieval, or a role-switch lifecycle be wired. The public compiler archive access failure and absent checked host model prevent an exact G4 compilation result in this checkpoint. Neither GPU nor NPU defaults were changed by this investigation.
