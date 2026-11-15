# Embedding acceleration and face-grouping accuracy

> **Historical (13 November 2026).** The runtime now uses the merged GPU space; "CPU is the default"
> below was true at this snapshot and is not current. Configuration is owned by
> [`embedding-acceleration/02-config.md`](embedding-acceleration/02-config.md); current state is
> [`01-state.md`](embedding-acceleration/01-state.md). The face-quality findings remain this
> document's subject.

Research date: 13 November 2026. Requested by the user; face research delegated to a GPT-6.1 Terra subagent. This is a research deliverable and implementation recommendation, not a measured speedup or a completed runtime change.

Source inspection used the live working tree at HEAD `cf3a764d4e4fd631c30119f027198f800b455d29`. Many unrelated source changes were present and files were changing during research. Findings describe that snapshot; re-read affected code before implementation. No application source was edited by this research task.

## Recommendation

Use the existing LiteRT-LM integration, qualify GPU execution on Pixel 9, and add correctly targeted TPU bundles and runtime libraries for Pixel 10/11. Overlap image preparation, inference and persistence through bounded queues. Keep one embedding engine initially; investigate multiple engines only as a measured experiment. Improve face preprocessing, calibration and uncertainty handling before attributing errors entirely to model capacity.

Large improvements are plausible, but neither exponential speedup nor Google Photos accuracy is established. Total indexing time includes decoding, detection, OCR, face recognition, storage, governor pauses and Android process lifecycle, in addition to semantic embedding.

## What the app already does

| Evidence in current tree | Consequence |
|---|---|
| `gradle/libs.versions.toml`: LiteRT 2.3.0, LiteRT-LM 0.19.1 | The core runtime is already recent; this is not simply an old-library problem. |
| `core/ml/.../models/ModelPacks.kt`: pinned 440M text/vision bundle, revision `e301f74d...`, SHA verified | The app uses **EmbeddingGemma 2**, not the older Gemma 2 chat model or EmbeddingGemma 300M. |
| `core/ml/.../service/MlHost.kt`: missing `embedding_backend` preference returns CPU | Accelerator-selection code exists, but CPU is the default. |
| `core/ml/.../models/EmbeddingBackend.kt`: selects separate text/vision backends | GPU text selection alone does not prove accelerated image embeddings. |
| `core/ml/.../models/Slots.kt`: engine-wide lock; persistent cache; accelerated-invoke watchdog and CPU fallback | Removing a lock will not safely create concurrency. Preserve native-call ownership during fallback. |
| `core/ml/.../pipeline/BulkExecutors.kt`: per-item prepare, invoke, append loop; batch flush | A scheduler batch currently represents repeated individual invokes, not tensor batching. |
| `core/ml/.../pipeline/ImagePrep.kt`: use encoded thumbnail if present; otherwise decode to 512 and JPEG encode | Preparation can cost time and introduces quality variability; profile both thumbnail and original-file paths. |
| `core/ml/src/main/AndroidManifest.xml`: OpenCL and vndksupport declarations already present | Re-adding those declarations is not a new optimization. |
| `core/ml/.../service/MlHost.kt`: debug CPU/GPU bake-off already implemented | Extend existing diagnostics instead of creating another disconnected benchmark. |

The current NPU resolver looks for dispatch libraries and declared NPU support. Its inspected Tensor branch checks vendor brand but does not establish exact model SoC equality. Before enabling an NPU default, validate exact SoC, Android build, model revision and runtime compatibility. A Google Tensor G5 bundle must not be admitted simply because a G6 phone is also a Tensor device. The catalog currently specifies one generic CPU/GPU semantic bundle, not a device-targeted TPU selection policy.

## Official Google hardware guidance

### Pixel 10 and Pixel 11

Google's Tensor SDK v2.1 release notes, dated 14 October 2026, explicitly add precompiled Embedding Gemma v2 for Pixel 10 and Pixel 11. The compatibility table specifies Tensor G5/G6, LiteRT 2.3.0, and Android release identifiers 26Q3/26D1 respectively. Check the actual build, rather than relying only on the Android API level. [Tensor SDK release notes](https://developers.google.com/edge/tensor-sdk/release-notes).

The official SLM compilation guide links **740M** G5/G6 bundles for Embedding Gemma V2. This differs from our 440M CPU/GPU bundle: it is an artifact/pack-selection change, not just an enum setting. Start with the published precompiled bundle; custom compiler access is a separate beta process. [Precompiled SLMs and compilation](https://developers.google.com/edge/tensor-sdk/slm-compilation).

The guide's published filenames are:

- `embeddinggemma-2-740m_Google_Tensor_G5.litertlm`
- `embeddinggemma-2-740m_Google_Tensor_G6.litertlm`

They are linked under the [740M LiteRT repository](https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm). The links were identified through Google's documentation; the large binaries were not downloaded or executed in this session. Pin the exact revision, size and hash during integration. Confirm unused audio loading and actual resident memory on the TPU artifact rather than assuming 440M characteristics carry across.

### Pixel 9 and older Tensor devices

The inspected Tensor SDK support tables establish G5/G6 support; they do not establish an equivalent supported G4 TPU route for this model. For Pixel 9, qualify GPU against CPU first. This is a statement about documented support, not proof that every possible experimental G4 route is impossible. Do not advertise TPU support for Pixel 9 based solely on the chip containing a TPU. [Tensor SDK support and deployment](https://developers.google.com/edge/tensor-sdk/slm-compilation).

### Other Android phones and runtime packaging

LiteRT's current NPU guide covers Google Tensor, Qualcomm, MediaTek and Samsung backends, but framework vendor support does not establish a compatible EmbeddingGemma 2 artifact for every phone. Google Tensor uses AOT compilation; on-device JIT is not supported by that beta path. Starting with LiteRT 2.3.0, vendor runtime libraries are available as Maven packages, including `com.google.ai.edge.litert:litert-npu-runtime-google-tensor:<VERSION>`. Prefer compatible packaged libraries over starting with a custom Bazel build. Inspect the final APK/splits and actual library loading. [NPU compilation and runtime delivery](https://developers.google.com/edge/litert/next/npu).

For raw LiteRT-LM NPU bring-up, Google's guide also documents vendor dispatch libraries and SoC-specific models. Its example LLM tables concern Gemma language models; do not treat those tables as an EmbeddingGemma compatibility list. [LiteRT-LM NPU guide](https://developers.google.com/edge/litert/next/litert_lm_npu).

For GPU, Google's Kotlin guide requires the OpenCL and vndksupport native-library declarations and supports `Backend.GPU()`. NPU configuration accepts the native-library directory. Our app already has the GPU declarations. [Kotlin runtime setup](https://github.com/google-ai-edge/LiteRT-LM/blob/main/docs/api/kotlin/getting_started.md).

Avoid a new NNAPI-based integration: Android officially deprecates NNAPI. [Android NNAPI documentation](https://developer.android.com/ndk/guides/neuralnetworks).

### Published speed evidence and its limits

The publisher's 440M model card reports:

| Device | Backend | Text | Text + vision |
|---|---|---:|---:|
| Pixel 11 Pro | TPU | 8.3 ms | 49 ms |
| S26 Ultra | CPU | 27.1 ms | 175 ms |
| S26 Ultra | GPU | 25.9 ms | 119 ms |

These are short publisher runs: 128 text signature, 70 vision signature and averages of five iterations. The S26 vision figures give about **1.47x** GPU versus CPU on that same device. Pixel-versus-Samsung ratios are not controlled accelerator speedups. They exclude our full indexing pipeline and do not establish sustained throughput. Publisher Android accelerator memory figures exclude accelerator memory itself. [Model benchmarks and methodology](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm).

## Parallel processing: what actually works

Google's Kotlin source at the app's pinned **v0.19.1** serializes engine operations with a lock. Its async API dispatches a call that still acquires that lock. The batch API accepts a list of independent multimodal requests; a flat list passed to `computeEmbedding` is content belonging to one request, not a photo batch. [Versioned Kotlin implementation](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/kotlin/java/com/google/ai/edge/litertlm/EmbeddingEngine.kt).

Crucially, the versioned C++ `ComputeEmbeddingBatch` implementation loops over requests, preprocesses each and calls `ComputeEmbeddingInternal` separately. Batch API availability is not evidence of parallel tensor inference. It can simplify submission, but benchmark any reduction in call overhead. [Versioned native batch implementation](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/core/embedding_engine_impl.cc).

Recommended implementation design:

1. **Preparation stage:** one worker initially, optionally two after measuring storage/decode contention. Produce encoded image bytes with a consistent quality contract into a bounded channel of two to four items.
2. **Inference stage:** one warm GPU/TPU engine, one owner thread, stable cache directory, separate text/vision settings. Accelerator kernels already execute model operations in parallel internally.
3. **Persistence stage:** ordered results into bounded append/commit batches. Preserve asset fingerprints, write-ahead log ordering, checkpoint/retry semantics and cancellation. Do not let a cancelled producer leave native engine teardown racing an invoke.
4. **Interactive priority:** allow queued search queries between image invokes; do not start a large uninterruptible photo batch that blocks search. Preserve frame/thermal governor admission on every stage.
5. **Adaptive operation:** decrease prefetch/concurrency under memory pressure, thermal throttling or UI activity. Preserve charger and consent policies.

Conceptually, sequential time per image is `prepare + infer + commit`; the steady-state lower bound with overlapping independent stages approaches `max(prepare, infer, commit)`, plus coordination and contention. This improves throughput, not the latency of an individual neural-network operation. If inference dominates, pipeline overlap alone has a limited gain.

Only after that baseline should we test two independent engines, or GPU plus CPU work sharing. Record whether each can use separate resources, duplicate weights, compete for bandwidth or make the UI slower. Our current lifecycle intentionally permits one semantic engine; a pool requires residency, watchdog and ownership redesign. True tensor batching would require model signatures and an execution path that support it, followed by output-equivalence and throughput validation.

## Correctness and efficiency settings

- **Vision budget:** explicitly benchmark 70 against 140 image tokens. Smaller budgets can reduce inference work but may reduce detail recognition. Avoid changing the budget mid-index without evaluating cross-setting compatibility and recording provenance.
- **Text budget:** benchmark a short-query configuration and a separate longer-document path; do not silently truncate OCR text to the query budget. Google exposes input-budget controls through the embedding runtime. [EmbeddingGemma runtime optimization](https://developers.googleblog.com/google-ai-edge-with-embeddinggemma-2/).
- **Precision:** Google's original-model guidance recommends BF16 or FP32 and warns against blanket FP16 conversion. That does not invalidate Google's supported quantized LiteRT bundles: keep their intended per-section quantization and settings. Test finite outputs, norms, repeatability and retrieval parity. Do not force global FP16 merely because it appears faster.
- **Vector size:** 768/512/256/128 are supported Matryoshka sizes; truncate both queries and corpus consistently and renormalize. This saves index work/storage, not proportionally the expensive encoder forward pass. [Original-model best practices](https://ai.google.dev/gemma/docs/embeddinggemma/model_card_2).
- **Prompts:** our current `task: search query | text:` and `task: search result | text:` match the LiteRT-LM guide. The original Transformers model card presents different prompt templates. Treat this as an interface/artifact-specific contract and verify against the exact deployed bundle; do not globally rewrite prefixes from another stack. Image-only inputs need no textual prefix. [LiteRT-LM embedding guide](https://developers.google.com/edge/litert-lm/embedding_models).
- **Cache and warmup:** existing compiled cache is useful. Warm up actual image inference as well as text: text warmup does not establish ready vision shaders/graphs. Cache keys should include runtime, artifact, SoC and relevant configuration.
- **Space isolation:** keep the artifact hash, preprocessing version, dimensions, instruction format, token budget and qualified backend compatibility attached to the index identity. Compare CPU/GPU/TPU spaces before deciding that old vectors can remain. A shared 768-dimensional shape is insufficient proof.

## New option: ML Kit / AICore embeddings

The official ML Kit guide now documents `com.google.mlkit:genai-embedding:1.0.0-alpha1`, using AICore-managed EmbeddingGemma 2 with text/image input. It requires Developer Preview enrollment and updated AICore/Private Compute Services. Most supported devices use NPU; some use CPU. The documented budget is 256 tokens, with 140 soft tokens per image. It has usage quotas and model lifecycle/deprecation requirements. This is a promising separate backend experiment, not a production replacement under the repository's stable-dependency policy. Test runtime availability and preserve a self-managed fallback. Model signature changes require reindexing; do not mix AICore outputs into the existing index without compatibility evidence. [ML Kit Embeddings API](https://developers.google.com/ml-kit/genai/embedding/android).

## Face grouping: Terra research results

Semantic EmbeddingGemma image vectors and face-identity vectors solve different tasks. Accelerating the semantic embedder does not directly improve identity grouping.

### Highest-value pipeline changes to evaluate

1. **Detector geometry:** inspected `AndroidTaskExecutor.kt` square-stretches detector input. Compare aspect-preserving letterbox with exact inverse box/landmark mapping, using golden crops and original-resolution labels. Existing five-point alignment should be validated rather than replaced blindly; recent geometry fixes invalidate old observations.
2. **Small faces:** inspect the 40-pixel filtering in `BulkExecutors.kt` relative to both source and decoded image size. Detection downsampling can discard faces that had adequate original pixels. Test a second high-resolution/tiled pass only where useful, with overlap deduplication.
3. **Face utility:** current output quality is based on detector confidence. Add separate measurements for blur, pose, occlusion, face size and alignment quality. Detection confidence alone is not a validated recognition-quality score.
4. **Thresholds:** live `ModelPacks.kt` had already moved to buffalo_l R50 while older notes and thresholds referenced buffalo_s. Recalibrate after RGB, alignment or model changes; do not reuse 0.57/0.66 as universal constants.
5. **Uncertainty contamination:** `OnlineFaceClusterer.kt` computes ambiguity and then calls `cluster.add` even for ambiguous matches. Evaluate quarantining uncertain faces from prototype updates until confirmed. This is a concrete mechanism for error propagation, not a measured claim that it dominates current failures.
6. **Clustering:** retain strong quality-filtered exemplars for different ages/poses; periodically reassess fragments using conservative mutual evidence. Preserve durable user must-link/cannot-link constraints across reindex. Avoid transitive weak-link chains that can merge multiple people.
7. **Same-photo constraints:** different actual people in one original frame provide useful negative evidence, but first handle detector duplicates, mirrors, collages and screenshots containing repeated images of one person.
8. **Context:** body appearance and time/event proximity can help propose fragment links, but relatives, uniforms and repeated clothing make automatic merging risky. Evaluate an optional contextual model separately.

Samsung's WACV 2026 paper studies face plus body appearance and graph/density clustering, including comparisons with commercial photo apps. Its curated 19-person evaluation offers useful methodology, not a general Google Photos parity claim. The reported Galaxy S24 timings are not Pixel performance evidence. [Beyond Faces: A Multimodal Person Clustering for Unconstrained Environments](https://openaccess.thecvf.com/content/WACV2026/papers/Yoo_Beyond_Faces_A_Multimodal_Person_Clustering_for_Unconstrained_Environments_WACV_2026_paper.pdf).

### Models worth comparing

| Candidate | Reason to evaluate | Main qualification |
|---|---|---|
| Current buffalo_l / ArcFace R50 | Stronger recognition candidate than the old small pack; already being integrated in the live tree | Reindex and recalibrate; CPU cost, alignment and artifact terms matter. |
| AuraFace-v1 | Publisher-declared Apache-2.0 alternative | R100 is heavier; exact artifact license, accuracy and phone runtime need verification. |
| EdgeFace | Mobile-oriented recognition research | A mobile architecture alone does not prove better gallery clustering; check weights and training-data terms. |
| YuNet 2026may dynamic detector | Newer detector artifact listed by OpenCV Zoo | Verify shapes, decoder/landmark contract and small-face recall before replacing the current detector. |

The InsightFace model zoo reports MR-ALL 71.87 for buffalo_s and 91.25 for buffalo_l in its own evaluation. Those numbers cannot be translated into our clustering accuracy. Its source code and pretrained weights have different terms: released model weights are limited to non-commercial research. Personal use does not automatically establish research authorization. [Model comparison](https://github.com/deepinsight/insightface/blob/master/model_zoo/README.md), [publisher weight terms](https://github.com/deepinsight/insightface/blob/master/server/docs/user-guide.md).

Other candidate sources: [AuraFace model card](https://huggingface.co/fal/AuraFace-v1), [EdgeFace repository](https://github.com/otroshi/edgeface), [OpenCV YuNet releases](https://github.com/opencv/opencv_zoo/blob/main/models/face_detection_yunet/README.md).

The Terra agent searched Reddit, X/Twitter, Hugging Face, GitHub and research sources. [An Immich community discussion](https://www.reddit.com/r/selfhosted/comments/1trhe3m/immich_may_2026_development_recap/) provides anecdotal support for evaluating buffalo_l, not controlled evidence. No useful verifiable X result established a superior new model. The agent found `C:\Projects\research-agent`, but could not establish that it was the user's intended “rea repo”; no REA-specific conclusion is claimed.

## Measurement and delivery plan

### Embeddings

First extend the existing CPU/GPU bake-off to include text-query and image-to-text ranking, the correct G5/G6 NPU artifact, actual-backend logs and both cold/warm operation. Existing per-image cosine gates are useful but do not establish ranking quality by themselves. Preserve the current thresholds as initial numeric checks; choose retrieval acceptance criteria from a fixed evaluation set.

Run on physical Pixel 9 and Pixel 11 Pro separately, using the benchmark build. Include a representative subset of screenshots, portraits, landscapes, low light, documents, panoramas and corrupted/unavailable assets. Record:

- Preparation, graph init/compile, preprocessing, forward pass, normalize, append, commit and queue-wait timings separately.
- Median/p95 per-image latency; completed images/sec and wall time for end-to-end indexing.
- At least 30 minutes foreground and screen-off/background throughput, with thermal, charging, OS build and process state recorded.
- Total resident CPU plus accelerator memory where measurable, peak memory, battery use, frame time/jank, errors and fallback counts.
- Same-input finite outputs, repeatability, cosine/ranking agreement, and held-out semantic retrieval recall/nDCG.
- Crash, cancellation, consent revocation, process restart, model replacement, failed download and native timeout recovery.

Compare CPU baseline; GPU; correct TPU bundle; token budgets; prefetch capacity; one/two preparation workers; then one/two engines if justified. Do not multiply independent microbenchmark gains and report the product as a measured end-to-end speedup.

### People

Use a consented, identity-labeled real-gallery set with calibration/test separation by person and duplicate removal across splits. Include children across years, relatives/lookalikes, profile views, occlusion, low light, small group faces and long time gaps. Label missed detections too; evaluating only detected faces hides a major error source.

Report detector precision/recall by original and decoded face size; crop/landmark parity; recognition TAR at low FAR; clustering pairwise precision/recall/F1, B-cubed, fragmentation, contamination and manual corrections per 1,000 faces. Freeze thresholds on calibration data before testing. Bootstrap by person rather than treating every near-duplicate pair as independent evidence. Measure sustained phone latency and memory for each candidate.

Recommended order is: baseline instrumentation → crop/geometry and quality audit → model-specific calibration → ambiguity quarantine → constrained multi-exemplar regrouping → optional context model. Each stage must improve held-out results at an acceptable false-merge rate.

## Scope of this research session

Completed: live-code inspection, official Google documentation and versioned runtime-source research, Terra face/model/community investigation, and this actionable plan. No device benchmark, model binary execution, app source change, Gradle verification or proven accuracy/speed improvement was performed. Existing unrelated working-tree edits were preserved.
