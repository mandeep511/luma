# EmbeddingGemma 2 in the wild — artifacts, quantisation, dimensions, use cases

**Date:** 15 November 2026
**Scope:** external ecosystem research (Hugging Face API, GitHub source and issues, arXiv, published
sample apps, one public blog) plus a read of this tree. **No device, no Gradle, no new measurements.**
The two model cards are treated as already read; this document does not re-summarise them.

**Conventions used below:** *published* = a vendor number in a card, paper or benchmark table.
*community* = a repo/report/blog by someone who is not the model owner — useful, not a benchmark.
*inferred* = my reasoning from the two, labelled wherever it matters.

**Why this document exists.** We ship one artifact, store one dimension, and have one unexplained
13× latency gap. The questions that decide the next month are: is there a smaller or faster artifact
we can actually load, is 256-D the right cut, and what else could this model do for the product.
This is the ecosystem evidence for all three.

**Relationship to neighbouring documents.** [`litert-throughput-official-2026-11-15.md`](litert-throughput-official-2026-11-15.md)
interrogates what the *runtime authors* intended (source + vendor docs); the
[`embedding-acceleration-ledger-2026-11-15.md`](embedding-acceleration-ledger-2026-11-15.md) records
what we *measured*. This document is the third axis: what **everyone else actually ships** — their
configs, their quantised artifacts, their dimension choices, and the published quality tables those
choices imply. It resolves the artifact question the other two leave open and adds the quantisation
data that neither had.

---

## 0. Verdict in eight lines

1. **Only `.litertlm` runs in our app.** GGUF needs llama.cpp, ONNX needs ORT Mobile, MLX and CoreML
   are Apple-only. Each is a second runtime, a second toolchain, and a second vector space.
2. **Vision outside the official LiteRT bundle exists, but only in GGUF `mmproj` or split ONNX
   graphs** — a 168 MB Q4 text file plus a 124 MB vision-only `mmproj`, ≈300 MB total, with published
   XM3600 retrieval that matches the 865 MB Q8_0 pair
   ([lufficcv](https://huggingface.co/lufficcv/embeddinggemma-2-vision-GGUF)). It is smaller than our
   388 MB and still not adoptable: new runtime, and a different space.
3. **Within the official runtime there is a smaller vision artifact**: a 309.56 MB repackaging of *our
   exact source revision*, with **bitwise-identical** text and image embeddings on CPU and GPU
   ([spawnlau compact](https://huggingface.co/spawnlau/embeddinggemma-2-text-vision-440m-compact)).
   That is a delivery win, not a quality win, and it forecloses 140 vision tokens.
4. **No published artifact combines int4 weights with a Matryoshka evaluation.** The paper measures
   quantisation at 768-D only (`MIEB 65.67 → 61.95`, −5.7 %); the cards measure truncation at bf16 only.
   Nobody has published the joint number. Anyone quoting one is inventing it.
5. **512-D is the cut to make, not 256 and certainly not 128.** MMEB 58.38 vs 59.01 (−1.1 %) at 512
   against 56.24 (−4.7 %) at 256 and 45.65 (−22.6 %) at 128. Image retrieval 65.4 vs 65.8 at 512,
   54.7 at 128.
6. **Our 70-token budget is the largest quality defect we have for text-in-image content.**
   VisDoc 51.61 @70 vs 63.60 @140 (−19 % relative), and a community test reproduces the same failure
   on ordinary scenes.
7. **Every shipping product we could read stores 768-D and truncates at read time**, and the two
   Google ones run vision *and* text on the same accelerator. We do the opposite of both. (The single
   256-D choice in the sample is a blogged experiment, not a shipped app.)
8. **A GGUF/ONNX query path is not worth touching.** Query encode is 188 ms; the replacement would be
   in a different space from a 4.5 %-built corpus, which converts a small latency win into a full
   re-embed of 23,534 assets.

---

## 1. Artifact inventory

141 public repos declare `base_model:quantized:google/embeddinggemma-2`. They collapse into six
families; the table keeps every artifact that is either official or plausibly usable by us, and
collapses the rest.

| Artifact | Params / modalities | Precision | Size | Runtime | Vision? | Android-viable **in our app** | Source |
|---|---|---|---:|---|---|---|---|
| `litert-community/…text-270m-litert-lm` | 270M, text | int4 weights (QAT) | **157 MB** | LiteRT-LM | **no** | yes (text only) | [HF](https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm) |
| ↳ `_Google_Tensor_G5` / `_G6` | 270M, text | W4AFP32 / W8A8 | 158 / 190 MB | LiteRT-LM + Tensor TPU | no | only on Pixel 10/11 | [HF tree](https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/tree/main) |
| **`…text-vision-440m-litert-lm` (ours)** | **440M, text+image** | **int4 T + int4 emb + int8 vision** | **387.71 MB** | **LiteRT-LM** | **yes** | **yes — current** | [HF](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm) |
| ↳ `_Google_Tensor_G5` / `_G6` | 440M | Dynamic W4AFP32 or W8A8 | **559.4 / 513.2 MB** | LiteRT-LM + TPU | yes | Pixel 10/11 only | [HF tree](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm/tree/main), [Tensor SDK](https://developers.google.com/edge/tensor-sdk/slm-compilation) |
| ↳ `_Qualcomm_SM8750 / SM8650 / SM8550 / QCS8275` | 440M | per-SoC NPU | 446.6 / 465.7 / 466.0 / 466.0 MB | LiteRT-LM + Hexagon | yes | not G4 | same tree |
| ↳ `_MediaTek_MT6991 / MT6993`, `_Intel_PTL` | 440M | per-SoC NPU | 798.1 / 767.8 / 752.1 MB | LiteRT-LM + NPU | yes | not G4 | same tree |
| `…740m-litert-lm` | 740M, text+image+video+audio | int4/int4/int8 + mixed int2/4/8 audio | **484.6 MB** | LiteRT-LM | yes (+audio) | yes, if we add audio | [HF](https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm) |
| ↳ 740M `_G5` / `_G6` | 740M | W4AFP32/W8A8 | 657.7 / 615.7 MB | LiteRT-LM + TPU | yes | Pixel 10/11 only | [HF tree](https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm/tree/main) |
| `spawnlau/…440m-compact` | 440M, text+image | **identical** int4/int8, graphs pruned | **309.56 MB** | LiteRT-LM | yes | **yes — drop-in** | [HF](https://huggingface.co/spawnlau/embeddinggemma-2-text-vision-440m-compact) |
| `metehancaliskan/…tv-en-int4-litertlm` | 440M claimed, text+vision | int4, English | 177.1 / 203.9 MB | LiteRT-LM | claimed | untested, no README | [HF](https://huggingface.co/metehancaliskan/embeddinggemma-2-tv-en-int4-litertlm) |
| `PurpleSoft/…300m-seq2048` | 300M, text | mixed int4/int8 | 191.3 MB | LiteRT-LM | no | yes (text only) | [HF](https://huggingface.co/PurpleSoft/embeddinggemma-300m-seq2048-litertlm) |
| `ggml-org/…GGUF` | 270M text + 470M vision/audio | Q8_0 / BF16 | 296 / 532 MB **+** mmproj 529 / 937 MB | llama.cpp | **yes, via mmproj** | no (new runtime) | [HF](https://huggingface.co/ggml-org/embeddinggemma-2-GGUF) |
| `unsloth/…GGUF` | same | UD-Q4_K_XL → Q8_0 | **168 / 200 / 237 / 296 MB** + mmproj 529 / 935 / 937 MB | llama.cpp | yes | no | [HF](https://huggingface.co/unsloth/embeddinggemma-2-GGUF) |
| `lufficcv/…vision-GGUF` | vision encoder only | Q5_0 | **124.4 MB** (+168 MB text = **≈300 MB**) | llama.cpp | **yes** | no | [HF](https://huggingface.co/lufficcv/embeddinggemma-2-vision-GGUF) |
| `prithivMLmods`, `AtomicChat`, `empyrealworks` GGUF | mostly text | Q3_K_L → Q6_K | 142–296 MB; `empyrealworks` has a **512-D** variant | llama.cpp | prithiv/Atomic **yes**, empyreal **no mmproj** | no | [prithiv](https://huggingface.co/prithivMLmods/EmbeddingGemma-2-GGUF), [AtomicChat](https://huggingface.co/AtomicChat/embeddinggemma-2-GGUF), [empyreal](https://huggingface.co/empyrealworks/EmbeddingGemma-2-GGUF) |
| `onnx-community/…ONNX` | 740M, all modalities | fp32 / fp16 / int8 / q4 / q4f16 | text q4 **174 MB**, **vision q4 109 MB**, audio q4 189 MB | ORT / transformers.js | **yes, separate graphs** | no (new runtime) | [HF](https://huggingface.co/onnx-community/embeddinggemma-2-ONNX) |
| `mlx-community`, `nativ-community` 8/6/5/4-bit, mxfp4/8, nvfp4 | 740M | affine / MXFP / NVFP4 | 41 repos | MLX | yes (Apple GPUs) | **no — Apple silicon** | [HF](https://huggingface.co/mlx-community/embeddinggemma-2-4bit) |
| `shirochenkov90`, `FluidInference`, `OpenInfinity` coreml / coreml-int8 | 440M/740M | fp16 / int8 | 12 repos | CoreML | yes | **no — Apple only** | [HF](https://huggingface.co/shirochenkov90/embeddinggemma-2-coreml) |
| `lethalbeats/*0.8bpw*` | 740M, all modalities | 0.79 bit/weight, PyTorch | **73.8 MB** | PyTorch (CPU) | yes | no | [HF](https://huggingface.co/lethalbeats/embeddinggemma-2-0.8bpw-multimodal) |
| `ThakiCloud/eg2-text-q4`, `eg2-w6-text-w4-media` | 270M / 440M | int4 text; 6-bit text + 4-bit media | 146 MB; 490 MB | transformers / sentence-transformers | yes (`media` variant) | no (no mobile runtime) | [HF](https://huggingface.co/ThakiCloud/eg2-text-q4) |

**Files are public.** All three `litert-community` repos report `gated: false`, including the
`_Google_Tensor_G5/G6` files, which are directly downloadable ([API](https://huggingface.co/api/models/litert-community/embeddinggemma-2-text-vision-440m-litert-lm)).
The beta *compiler* for fine-tuned checkpoints is gated; the precompiled per-SoC bundles are not.

**Note the counter-intuitive sizes.** The TPU bundles are *larger* than the CPU/GPU base file
(513–559 MB vs 388 MB) even though their precision scheme reads as "more quantised". Per-SoC
precompilation adds layout and constant data, so NPU adoption trades size for speed, not the reverse.
[inferred from the file sizes + [Tensor SDK](https://developers.google.com/edge/tensor-sdk/slm-compilation)]

---

## 2. Runtime compatibility — what can Android in our app load?

| Runtime | Our app today | What adoption costs | Can it give us image vectors? |
|---|---|---|---|
| **LiteRT-LM** (`.litertlm`) | shipped, pinned 0.19.1 | nothing | **yes** |
| llama.cpp (GGUF + `mmproj`) | absent | vendor prebuilt `libllama`/`libmtmd` for arm64, a JNI/Kotlin bridge, a second model download, a second cache policy; no published Android in-app multimodal-embedding report found | yes in principle; **no Android evidence found** |
| ONNX Runtime Mobile | absent | separate text, vision and audio graphs composed by hand (`vision_encoder.onnx` + `model.onnx`), `onnxruntime-android` AAR, custom preprocessing | yes in principle; **no Android evidence found** |
| MLX / CoreML / Core AI | absent | nothing to do — not Android | no |
| PyTorch / transformers | host only | not a phone runtime | n/a |

**Evidence check.** A bounded search of llama.cpp and ecosystem issues found the vision path in
*server* use (`--mmproj`, `--image-min-tokens`) and a token-budget bug
([#30195](https://github.com/ggml-org/llama.cpp/issues/30195), still open), a flash-attention
CPU-fallback bug for non-multiple-of-256 lengths
([#30398](https://github.com/ggml-org/llama.cpp/issues/30398)), and a closed issue stating that
`/embedding` silently ignored `image_data` before the multimodal plumbing landed
([#30082](https://github.com/ggml-org/llama.cpp/issues/30082)). I found **no** issue, PR or discussion
showing EmbeddingGemma 2 image embedding running inside an Android app via llama.cpp or ORT. Absence
of evidence is not proof of impossibility — it is a reason not to budget for it.

---

## 3. The quantisation question

### 3.1 Published quality deltas

The arXiv paper's Table 1 is the only vendor measurement of int4 on this checkpoint:

| Precision | MTEB multi (Task) | MTEB eng (Task) | MTEB code | MIEB-lite (Type) | MSEB (Overall) |
|---|---:|---:|---:|---:|---:|
| bfloat16 | 61.36 | 68.46 | 78.68 | **65.67** | 69.54 |
| int4 Q4_0 (per-block) | 60.96 | 68.48 | 76.85 | **61.95** | 64.99 |
| int4 Q4_C (per-channel) | 60.84 | 68.49 | 76.70 | **62.26** | 63.92 |

([arXiv 2610.37364v2, Table 1](https://arxiv.org/html/2610.37364v2))

Read it as: **int4 costs ~0.7 % on text, ~2.3 % on code, and ~5.5 % on image.** Text survives
quantisation almost untouched; the multimodal benchmarks do not. That asymmetry is the single most
decision-relevant number in the paper, and it is *not* in the model card (whose benchmark table is
explicitly full precision).

A community extreme quant gives the other end of the curve: 0.79 bit/weight keeps
Recall@10 within 18.5 % of the base on FiQA, while ONNX **int8** matched the base exactly
([lethalbeats](https://huggingface.co/lethalbeats/embeddinggemma-2-0.8bpw-multimodal)) — *community,
single text benchmark, reduced corpus.*

### 3.2 Does int4 interact badly with Matryoshka?

**Nobody has published the joint measurement.** The paper varies precision at 768-D; the cards vary
dimension at bf16. The nearest evidence:

- **`pastel-labs/embeddinggemma-2-photo-anchor`** measured the *q4 ONNX* model at 768 and 256 dims
  with 1/4-bit vector storage on COCO. At 256 dims, 4-bit codes scored 0.985 of full-precision
  search on 10k photos but **0.964 on 100k** — the truncation penalty grows with corpus size, and
  they recommend 256 only below ~10,000 photos ([HF](https://huggingface.co/pastel-labs/embeddinggemma-2-photo-anchor)).
  We have 23,534 — past their recommendation, [inferred].
- **Google's developer guide** states 256-D keeps "about 95 % on image, video, and speech retrieval"
  ([blog](https://developers.googleblog.com/en/embeddinggemma-2-the-developer-guide/)), which
  matches the card's −4.7 % MMEB exactly.
- **No source anywhere** reports quantisation × truncation as multiplicative. Treat the two losses as
  separate and additive-until-measured.

### 3.3 The headline finding on vision availability

> **Our image search has exactly one Android-viable artifact family: LiteRT-LM `.litertlm`.**
> Outside it, vision exists only in GGUF `mmproj` (llama.cpp) and in separate ONNX graphs — both
> new runtimes on Android with no in-app evidence, and both producing a *different vector space*
> from the corpus we have already built.

But the sharper correction to the premise: **the alternatives are not all text-only, and one of them
is genuinely worth having.**

- Every GGUF text file is the **270M backbone** (Q8_0 = 296 MB ≈ 270M × 8 bit). The vision and audio
  towers live in the **`mmproj`**, which is 529 MB at Q8_0 because it carries 470M parameters.
- So "GGUF EmbeddingGemma 2 with vision" is **text + mmproj**, never the text file alone.
- The smallest such pair is `unsloth UD-Q4_K_XL` (168 MB) + `lufficcv` vision-only Q5_0 mmproj
  (124.4 MB) = **≈292 MB**, with published XM3600 text→image R@1 of 69.3 / 59.6 (zh / en) against
  69.6 / 59.7 for the 865 MB Q8_0 pair — i.e. no measurable loss at 140 image tokens.
- That is *smaller than our 388 MB*, and it is still the wrong move: it needs llama.cpp on Android
  (unproven in-app), and image vectors "pass through the text model", so the space is defined by the
  GGUF text file, not by our LiteRT int4-QAT weights.

**Practical answers.**

1. *Any way to get image/video embedding on Android from a quantised artifact that is not the
   official LiteRT bundle?* **Technically yes (GGUF + mmproj, ≈292 MB, quality-parity published).
   Practically no**: no Android runtime in our app, no Android evidence it works, and a space that
   cannot be mixed with our 1,051 existing vectors.
2. *Best text-only quantised path if we wanted one?* **`…text-270m-litert-lm`, 157 MB**, already the
   same runtime — no new dependency, but it is a *different model* with a different space, so it can
   only serve a text-only index, never our image corpus. A GGUF/ONNX text encoder at 146–168 MB saves
   ~10 MB against that and costs a whole runtime.
3. *Would switching the query encoder to llama.cpp/GGUF buy anything?* **No — and it would be fatal.**
   Query encoding is 188 ms on GPU (299 ms p50 on CPU), one of three terms in a ~2.2 s search
   alongside the engine lease and the scan; the best case for a swap is a fraction of that term. The
   cost is fatal: a text vector from a different runtime and different quantisation is not comparable
   to an image vector produced by int4-QAT LiteRT. Our own forensics show that a **0.9965 cosine —
   across two backends of the same runtime — already reorders results** (recall@5 0.950), and the
   paper's Table 1 shows int4 versus bf16 is a **3.4-point MIEB gap**, an order of magnitude larger
   than that drift. Mixing them would silently rank garbage, and our space guard would correctly
   refuse it — so the price of the swap is a full re-embed of 23,534 assets (~25 h) just to reach
   parity with what we have. Not worth a fraction of 188 ms.

### 3.4 Recommendation on artifacts

| Option | Verdict |
|---|---|
| Stay on `…440m-litert-lm` @ `e301f74d` | **Yes — baseline.** |
| Swap to `spawnlau/…compact` (309.56 MB) | **Pilot it.** Bitwise-identical embeddings on CPU ×2 and GPU ×1 (93 embeddings, 20 images, Galaxy S25 + Windows), −20 % file, −15 % PSS, −16 % init. **But** it retains only `encoder_1x128`, `encoder_1x256`, `vision_70` — it forbids 140 tokens and 512/1024 text, so adopt it only after the 140-token experiment concludes, or keep both. |
| Adopt llama.cpp/GGUF for vision | **No.** New runtime, unproven on Android, space-incompatible, no size win over the compact bundle for our needs. |
| Adopt ONNX for vision | **No.** Same objections, plus three graphs to compose. |
| Text-only 270M for query encoding | **No.** Different space; 188 ms is already fast enough; saves nothing that matters. |
| `_Google_Tensor_G5/G6` | **Not on this device.** Re-index required if a Pixel 10/11 appears (different quantisation). |

---

## 4. Dimensions in practice

### 4.1 What real deployments choose

| Deployment | Dimension | Notes |
|---|---|---|
| [Google AI Edge Gallery, Smart Album](https://github.com/google-ai-edge/gallery/blob/main/Android/src/app/src/main/java/com/google/ai/edge/gallery/services/semanticretrieval/GemmaEmbeddingModelStore.kt) | **768** (`DEFAULT_EMBEDDING_DIMENSION`) | no truncation anywhere in the path |
| [LiteRT-LM Flutter sample](https://github.com/google-ai-edge/litert-samples/blob/main/samples/litert/flutter/lib/config/model_catalog.dart#L209-L216) | **768** | index profile id embeds the model revision *and* the dimension |
| [Gemma Gallery (Android/iOS photo search)](https://github.com/leconio/gemma-gallery) | **768** | compact bundle, 256 text / 70 vision tokens |
| [Tuttodì note-app experiment (Galaxy S22)](https://www.davideagostini.com/android/2026-10-09-on-device-multimodal-search-embeddinggemma-2-android) | **256** for text | "At 256 dimensions the answers were the same or better"; a text-only note corpus |
| [pastel-labs photo anchors](https://huggingface.co/pastel-labs/embeddinggemma-2-photo-anchor) | **768** default, 256 "only up to ~10k photos" | 4-bit vector storage; 0.964 at 100k for 256-D |
| [anyproto/any indexer](https://github.com/anyproto/any/pull/338) | **768**, refuses other widths at load | "the index records its embedder"; same space-guard instinct as ours |
| [openclaw managed memory](https://github.com/openclaw/openclaw/issues/194634) | **768** ("keep … 768-dimensional vectors") | Q8_0 GGUF text path |

Pattern: **768 wherever images or a mixed corpus are involved; 256 only for text-only note/RAG
corpora, and only by people who measured their own corpus.** Nobody in this sample chose 128 for
anything. `empyrealworks` publishes a *512-D GGUF* variant, and llama.cpp's server still has no
`dimensions` parameter ([#25210](https://github.com/ggml-org/llama.cpp/issues/25210), open), so the
GGUF ecosystem truncates outside the model if at all.

### 4.2 The trade, quantified

Published quality (bf16; MMEB and image-RET from [arXiv Table 8](https://arxiv.org/html/2610.37364v2),
MMEB overall from the [card table](https://huggingface.co/onnx-community/embeddinggemma-2-ONNX)),
storage for **23,534 assets**:

| Dim | MMEB overall | vs 768 | Image RET (Hit@1) | VisDoc VDRv1 | MIEB (Type) | fp32/asset | fp32 total | **int8/asset** | **int8 total** |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 768 | 59.01 | — | 65.8 | 70.6 | 65.67 | 3,072 B | 72.3 MB | 768 B | **18.1 MB** |
| **512** | **58.38** | **−1.1 %** | **65.4** | **69.2** | 65.3† | 2,048 B | 48.2 MB | 512 B | **12.0 MB** |
| 256 | 56.24 | −4.7 % | 63.6 | 64.9 | 64.16 | 1,024 B | 24.1 MB | 256 B | 6.0 MB |
| 128 | 45.65 | **−22.6 %** | **54.7** | **51.9** | 59.97 | 512 B | 12.0 MB | 128 B | 3.0 MB |

† 512-D MIEB is only in the arXiv table; the HF mirror lists 768/256/128 only, at **64.64 / 63.13 /
59.06** — about a point lower at every dimension. Ordering and the −23 % at 128 are unchanged; the
numbers in this table follow the arXiv table, which is also what the model card quotes for Mean(Type).
MB = 10⁶ bytes.

**128-D is a multimodal trap.** MMEB 45.65 is a 22.6 % relative collapse; image retrieval falls from
65.8 to 54.7 and VisDoc from 70.6 to 51.9. In the MIEB breakdown the damage is concentrated exactly
where photo search lives: multi-modal retrieval 65.4 → **50.7**, A2A retrieval 38.3 → 33.0.
128-D is defensible for **text-only** work (MTEB multi 61.36 → 57.89, −5.7 %) and for nothing that
compares a sentence to a picture.

**512-D is nearly free.** −1.1 % MMEB, −0.5 % MIEB, −0.6 % image retrieval, for 2× the bytes.
At int8 that is **12.0 MB for the whole library — half of what our current 256-D fp32 needs
(24.1 MB) and 2.1 MMEB points better than 256-D.** [inferred from the storage columns]

**Recommendation: store 768, score at 512.** Keep the native vector on disk (72.3 MB fp32, or 18.1 MB
at int8 — 0.02 % of the model file) and truncate + renormalise at read. That is arithmetically the same
as MRL truncation, it needs no re-embed, and it turns the dimension into a per-query knob instead of a
migration. Then: 512 for text→image and image→image search, 128 tolerated only for clustering (Image
Clus. 81.3 → 79.3 at 128, versus retrieval 65.4 → 50.7). Storing 256 and living with it is not a
disaster; storing 128 is.

### 4.3 Query time at our scale

Brute force over 23,534 rows costs ∝ rows × dims. The only measured community datapoint is
1,302 vectors (text, 256-D, fp32, Kotlin) compared in **3–8 ms** — 2.3–6.1 µs per row
([blog](https://www.davideagostini.com/android/2026-10-09-on-device-multimodal-search-embeddinggemma-2-android)).
Linear extrapolation to our corpus:

| Dim | rows × dims | fp32 bytes | extrapolated scan (fp32 arithmetic) | vs 188 ms query encode |
|---:|---:|---:|---:|---:|
| 512 | 12.0 M | 48.2 MB | **108–289 ms** | 57–154 % |
| 256 | 6.0 M | 24.1 MB | **54–145 ms** | 29–77 % |
| 128 | 3.0 M | 12.0 MB | **27–72 ms** | 14–38 % |

[extrapolated from one community measurement on a different device — not a benchmark of our app].
Two caveats pull in opposite directions: the memory-bound floor for 12 MB is ~1 ms at 10 GB/s, so the
blog's numbers are compute-bound JVM floats, not the hardware limit; and int8 storage halves the bytes
but needs a packed-dot kernel to convert that into time. The honest conclusion is **not** "scan is
free" — it is that **the scan is a constant you can buy back with int8, SIMD or an ANN index, while
the dimension is a quality choice you cannot.** MediaPipe's Semantic Retriever advertises
single-digit-millisecond ANN lookup over the on-device store, which is the vendor saying the same
thing. Do not pick 128 to save 100 ms; pick 512 and fix the scan.

---

## 5. Use cases, judged

Per-item on-device cost uses our measured numbers: **1.6–1.9 s GPU invoke, ~3.8 s end-to-end per
asset, 23,534 assets ≈ 25 h**.

| Use case | Published evidence | Dimension | Per-item cost here | Verdict |
|---|---|---|---|---|
| **On-device photo search** (today) | MIEB 65.67; MMEB image 57.28 | **512** | 3.8 s; 25 h/library | **ship** (fix config first) |
| **Visual documents** — receipts, IDs, boarding passes | MMEB **VisDoc 67.84** — the best multimodal sub-score; but **51.61 @70 tokens vs 63.60 @140** | **512, at 140 tokens** | 3.8 s; only the document subset (~3k → 3.2 h) | **ship next** |
| **Wardrobe / outfit similarity** | image-image retrieval: CUB200 I2I 78.8 but CIRR composite retrieval only **22.1** (MIEB per-task); shipped as "search by photo" in [Gemma Gallery](https://github.com/leconio/gemma-gallery) | **512**, image→image, **no prefix** | 3.8 s/asset, no query encode | **ship** the plain photo→photo half; compositional ("this shirt but longer") is weak |
| **Near-duplicate / "similar shots"** | same image-image signal; nothing published about exact duplicates | **512** for semantic, dHash for exact | ~0 marginal inference | **ship hybrid** — dHash catches exact dups for free; embeddings do the semantic tier |
| **Screenshot search** | screenshots are text-dense → VisDoc path; VisDoc 70.6 @768 vs 51.9 @128 | **512, at 140 tokens** | 3.8 s each; screenshots are a large share of a phone library | **later** (same config work as documents) |
| **Trip / scene clustering** | MIEB "Image Clus." **81.3 @768 → 79.3 @128** — clustering is the one task that survives truncation | **128 would do**, 512 if sharing the store | no extra inference over indexing | **ship** — pure downstream of vectors we already have |
| **Video moment search** (740M) | MMEB video 50.67, video RET 47.2; 1 fps, 32-frame cap | 512 per frame | 32 frames × 3.8 s ≈ **2 min/clip**; 1,000 clips ≈ 34 h | **later** — throughput-gated |
| **Audio-memo search** (740M) | MSEB 69.54 (near text-level); 0.39–0.46 s per 4–5 s clip *community, S22* | 512 | **~0.4 s/clip** — cheap | **promising, but** needs the 740M + a space decision |

**Two caveats the sources are explicit about.** (a) Text and media scores are not comparable —
matching text lands at 0.85–0.88, a matching photo at 0.73–0.81, so thresholds must be per modality
([blog](https://www.davideagostini.com/android/2026-10-09-on-device-multimodal-search-embeddinggemma-2-android)).
(b) The 128-D numbers above are bf16; our int4 artifact starts ~5.5 % lower on MIEB, so the real
floor is worse than the table, not better. [inferred]

---

## 6. What other Android apps do differently from us

| | **Google AI Edge Gallery — Smart Album** | **LiteRT-LM Flutter sample** | **Gemma Gallery (KMP)** | **Tuttodì experiment** | **Us** |
|---|---|---|---|---|---|
| Runtime | MediaPipe Universal Embedder → LiteRT-LM | LiteRT-LM (flutter_edge_ai) | LiteRT-LM | LiteRT-LM | LiteRT-LM |
| Backend | **GPU text + GPU vision**, CPU fallback on init failure, one CPU retry per inference failure | **CPU** (explicit `PreferredBackend.cpu`) | GPU (S25 bench: both backends GPU) | CPU — GPU measured and dropped | **text=CPU, vision=GPU** (index role) |
| Vision tokens | **70** | **70** | **70** | 140, then 70 | 70 |
| Max input | **256** | **1024** | 256 | 128 / 256 swept | 128 |
| Dimension | **768** | **768** | **768** | 256 (text) | **256, truncated at write** |
| Prefixes | **none** — `embedText(text)` is called with raw text | `retrievalQuery`/`retrievalDocument` for the KB, **`TaskType.none` for image queries** ("a text query over images works best without a prefix") | query prefix only | toggleable; author could not confirm v2 needs them | `task: search result \| query:` |
| Shared engine | one `UniversalEmbedder` for text+vision+audio | one engine, media widened lazily | one | one | one |
| Compile cache | `ContextWrapper` overriding `getCacheDir()` to `cache_v{visionTokens}_t{maxInput}` — **per signature config** | package-managed weight cache | standard `cacheDir` | `cacheDir` | per-backend cache, keyed by fingerprint |
| Background | WorkManager + foreground service + progress notification | — | — | plain worker; **12–17 s/photo in background** (4–5× slowdown) | foreground dataSync service |

Sources: [Gallery `SmartAlbumViewModel`](https://github.com/google-ai-edge/gallery/blob/main/Android/src/app/src/main/java/com/google/ai/edge/gallery/customtasks/smartalbum/SmartAlbumViewModel.kt#L1055-L1056),
[`OnDeviceEmbedder`](https://github.com/google-ai-edge/gallery/blob/main/Android/src/app/src/main/java/com/google/ai/edge/gallery/services/semanticretrieval/OnDeviceEmbedder.kt),
[Flutter `model_catalog.dart`](https://github.com/google-ai-edge/litert-samples/blob/main/samples/litert/flutter/lib/config/model_catalog.dart#L199-L216),
[`knowledge_config.dart`](https://github.com/google-ai-edge/litert-samples/blob/main/samples/litert/flutter/lib/config/knowledge_config.dart#L49-L53),
[`embedder_service.dart`](https://github.com/google-ai-edge/litert-samples/blob/main/samples/litert/flutter/lib/data/services/knowledge/embedder_service.dart),
[Gemma Gallery](https://github.com/leconio/gemma-gallery), [blog](https://www.davideagostini.com/android/2026-10-09-on-device-multimodal-search-embeddinggemma-2-android).

**Three differences that matter, in order of expected payoff.**

1. **They run both stages on the same accelerator; we do not.** Our index role pins the 130M
   transformer to CPU while only the vision tower runs on GPU. A community bench of the *same class
   of bundle* with **both on GPU** reports **147.75 ms/image p50 on a Galaxy S25**
   ([spawnlau](https://huggingface.co/spawnlau/embeddinggemma-2-text-vision-440m-compact)) — our GPU
   role measures 1,600–1,900 ms, roughly 12× that. Some of the gap is G4 versus Snapdragon 8 Elite;
   the pairing difference is the part we control.
2. **They store 768 and truncate at read; we truncate at write.** Every shipping product in the table
   keeps the full vector. Ours throws away 512 of 768 floats at ingest, which makes the dimension a
   migration instead of a query-time knob — and we cannot test 512 on the 1,051 vectors we already have.
3. **They size the text signature at 256, not 128.** Gallery's 256 is what makes a 70-token image
   plus a prefix fit comfortably; the Flutter sample goes to 1024. Our 128 blocks the 140-token
   experiment before it starts: 140 image tokens cannot fit a 128-token signature at all.

**One difference that is cheap to copy and possibly wrong to copy:** Google's own Android app passes
**no task prefix** to the text encoder, and the Flutter sample deliberately omits it for image
queries. Our query prefix matches the model card, so we are "correct" and they are not — but nobody
has published an A/B, and they are shipping. Worth 30 minutes of measurement, not a rewrite.

**Per-SoC variants are shipped, and they break.** AI Edge Gallery ships GPU (≈500 MB) and NPU
(≈880 MB) variants of this feature; on an Oppo Find X9 Pro (Dimensity 9500) the NPU variant crashes
on launch while the GPU one works ([issue #1284](https://github.com/google-ai-edge/gallery/issues/1284)).
That is a caution for any future G5/G6 plan, not evidence about G4.

---

## 7. Three experiments worth running next

| # | Experiment | Method | Expected payoff | Risk if skipped |
|---|---|---|---|---|
| **1** | **Stage attribution: GPU/GPU vs CPU/GPU, FP32** | Same 20 images, same bytes, two role configurations. LiteRT-LM ships a benchmark binary that prints **`vision_exec_ms` separately from total** ([DDP notebook](https://github.com/google-ai-edge/litert-samples/blob/main/benchmark/developer_device_platform/embedding_gemma_ddp_benchmark.ipynb)), so the split is observable without our own instrumentation. | If the CPU transformer is the gap, per-image drops from 1.6–1.9 s toward the ~150 ms class seen on current flagship silicon; 25 h → single-digit hours. If it does not move, G4 is the limit and we stop optimising configuration. | The next month is spent tuning a knob that was never the problem, and a 25 h drain runs on the wrong space. |
| **2** | **Read-time 512 vs 256 vs 128 on the existing corpus** | Stop truncating at write; store 768. Re-rank 24 fixed queries + a labelled set against the 1,051 vectors we already have at three truncations. No re-embed needed. Free ride: A/B the query prefix in the same harness. | Confirms or refutes −1.1 % (512) and −22.6 % (128) on *our* corpus; if 512 holds, we gain ~2.1 MMEB points for 12 MB. Fixes the write-time truncation that currently blocks the test. | We either over-pay quality at 256 forever, or "optimise" to 128 and quietly break image search. |
| **3** | **Document partition at 140 vision tokens** | `maxInputLength=256`, `visionTokensPerImage=140`, separate space tag, on ~200 receipts/IDs/boarding passes. Measure recall@10 for `aadhaar`, `receipt`, `boarding pass`, `menu`. | Published VisDoc gain is +12.0 points (51.61 → 63.60), i.e. the difference between "does not work" and "works" on the query class our own test set already contains. Cost is bounded: 200 images ≈ 13 min. | We keep shipping text-in-image search that structurally cannot see the text. |
| *bonus* | Swap in the 309.56 MB compact bundle | Bitwise-identical embeddings on the same revision; −20 % file, −15 % PSS, −16 % init | Free size and memory. Do it **after** experiment 3, because the compact bundle ships only `vision_70`. | — |

---

## 8. What this research could not establish

- **No published Pixel 9 / Tensor G4 latency** for any EmbeddingGemma 2 artifact. The card's Android
  rows are Pixel 11 Pro (TPU) and S26 Ultra (CPU/GPU). Our 1.6–1.9 s has no external comparator on
  the same SoC.
- **No joint int4 × MRL evaluation.** Two axes, two papers, one gap.
- **No Android evidence** that llama.cpp or ONNX Runtime can embed an *image* with this model inside
  an app. Searched, not found; not disproved.
- **No prefix A/B** from anyone, including Google, despite two shipping products omitting the prefix
  for image queries.
- **No int8 *vector* recall study** for EG2 at 512-D (only 1-bit and 4-bit codebooks from pastel-labs).
  The "int8 halves the bytes at no measurable cost" claim in §4.2 is [inferred] from general
  embedding-quantisation behaviour, not from an EG2 measurement.

---

## 9. Source index

**Official artifacts** — [440M text+vision](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm),
[270M text](https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm),
[740M omnimodal](https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm),
[file trees via API](https://huggingface.co/api/models/litert-community/embeddinggemma-2-text-vision-440m-litert-lm/tree/main),
[Tensor SDK precompiled list](https://developers.google.com/edge/tensor-sdk/slm-compilation).

**Quantised families** — [ggml-org](https://huggingface.co/ggml-org/embeddinggemma-2-GGUF),
[unsloth](https://huggingface.co/unsloth/embeddinggemma-2-GGUF),
[lufficcv vision mmproj](https://huggingface.co/lufficcv/embeddinggemma-2-vision-GGUF),
[prithivMLmods](https://huggingface.co/prithivMLmods/EmbeddingGemma-2-GGUF),
[AtomicChat](https://huggingface.co/AtomicChat/embeddinggemma-2-GGUF),
[empyrealworks](https://huggingface.co/empyrealworks/EmbeddingGemma-2-GGUF),
[onnx-community](https://huggingface.co/onnx-community/embeddinggemma-2-ONNX),
[mlx-community 4-bit](https://huggingface.co/mlx-community/embeddinggemma-2-4bit),
[shirochenkov90 CoreML](https://huggingface.co/shirochenkov90/embeddinggemma-2-coreml),
[lethalbeats 0.8bpw](https://huggingface.co/lethalbeats/embeddinggemma-2-0.8bpw-multimodal),
[ThakiCloud eg2-text-q4](https://huggingface.co/ThakiCloud/eg2-text-q4),
[spawnlau compact](https://huggingface.co/spawnlau/embeddinggemma-2-text-vision-440m-compact),
[PurpleSoft seq2048](https://huggingface.co/PurpleSoft/embeddinggemma-300m-seq2048-litertlm),
[metehancaliskan int4](https://huggingface.co/metehancaliskan/embeddinggemma-2-tv-en-int4-litertlm),
[quantised-model filter (141 repos)](https://huggingface.co/models?other=base_model:quantized:google/embeddinggemma-2).

**Benchmarks and quality** — [arXiv 2610.37364v2](https://arxiv.org/html/2610.37364v2) (Table 1 quantisation,
Table 5 vision budgets, Tables 8–9 dimensions), [ONNX mirror of the card tables](https://huggingface.co/onnx-community/embeddinggemma-2-ONNX),
[developer guide blog](https://developers.googleblog.com/en/embeddinggemma-2-the-developer-guide/),
[pastel-labs photo anchors](https://huggingface.co/pastel-labs/embeddinggemma-2-photo-anchor).

**Sample code read** — [Gallery SmartAlbumViewModel](https://github.com/google-ai-edge/gallery/blob/main/Android/src/app/src/main/java/com/google/ai/edge/gallery/customtasks/smartalbum/SmartAlbumViewModel.kt),
[Gallery OnDeviceEmbedder](https://github.com/google-ai-edge/gallery/blob/main/Android/src/app/src/main/java/com/google/ai/edge/gallery/services/semanticretrieval/OnDeviceEmbedder.kt),
[Gallery GemmaEmbeddingModelStore](https://github.com/google-ai-edge/gallery/blob/main/Android/src/app/src/main/java/com/google/ai/edge/gallery/services/semanticretrieval/GemmaEmbeddingModelStore.kt),
[Flutter model catalog](https://github.com/google-ai-edge/litert-samples/blob/main/samples/litert/flutter/lib/config/model_catalog.dart),
[Flutter knowledge config](https://github.com/google-ai-edge/litert-samples/blob/main/samples/litert/flutter/lib/config/knowledge_config.dart),
[Flutter embedder service](https://github.com/google-ai-edge/litert-samples/blob/main/samples/litert/flutter/lib/data/services/knowledge/embedder_service.dart),
[MediaPipe Universal Embedder docs](https://ai.google.dev/edge/mediapipe/solutions/retrieval/universal_embedder/android),
[LiteRT-LM web demo config](https://github.com/google-ai-edge/LiteRT-LM/blob/main/js/apps/embedding_search/src/app_config.ts).

**Community reports** — [Gemma Gallery (KMP app)](https://github.com/leconio/gemma-gallery),
[Tuttodì on-device experiment, Galaxy S22](https://www.davideagostini.com/android/2026-10-09-on-device-multimodal-search-embeddinggemma-2-android),
[anyproto indexer](https://github.com/anyproto/any/pull/338),
[openclaw upgrade issue](https://github.com/openclaw/openclaw/issues/194634).

**Issues used as evidence** — [LiteRT-LM #3929 prefixes disagree](https://github.com/google-ai-edge/LiteRT-LM/issues/3929),
[LiteRT-LM #4007 request for 280/1120 signatures](https://github.com/google-ai-edge/LiteRT-LM/issues/4007),
[LiteRT-LM #3982 GPU full-delegation hint (multi-GB transient)](https://github.com/google-ai-edge/LiteRT-LM/pull/3982),
[Gallery #1284 NPU variant crash](https://github.com/google-ai-edge/gallery/issues/1284),
[llama.cpp #30398 flash-attn CPU fallback](https://github.com/ggml-org/llama.cpp/issues/30398),
[llama.cpp #30195 vision token count](https://github.com/ggml-org/llama.cpp/issues/30195),
[llama.cpp #30082 `/embedding` ignored `image_data`](https://github.com/ggml-org/llama.cpp/issues/30082),
[llama.cpp #25210 no `dimensions` parameter](https://github.com/ggml-org/llama.cpp/issues/25210).
