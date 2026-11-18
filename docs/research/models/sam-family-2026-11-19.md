# SAM-family sweep: smallest / quantized / distilled "SAM" for the cutout path (19 Nov 2026)

The owner's question: *"can we get something like SAM (latest one, quantized, smallest, or some
model distilled from SAM?) what do you think?"*

**Context this answers.** The installed cutout stack is EdgeTAM-family ONNX
([onnx-community/EdgeTAM-ONNX](https://huggingface.co/onnx-community/EdgeTAM-ONNX)) — SAM-2-contract
image encoder + point/box decoder — running **CPU ONNX Runtime on Pixel 9 (Tensor G4, no usable NPU)**,
one model resident at a time inside a measured **305–392 MB** residency band. A bigger agent is
in flight fixing our adapter (the decoder graph requires `input_boxes`, `input_points`, `input_labels`
and `image_embeddings.0/1/2` even for point-only inference). This pass informs the **next** decision —
keep vs. swap — not that fix. Nothing was downloaded or run; every number below is cited. Prior art:
[segmentation.md](../segmentation.md) (Oct 2026, chose EdgeTAM for the interactive lane) and
[segmentation-2026-11-16.md](segmentation-2026-11-16.md) (the ormbg matte for the automatic lane —
orthogonal to this sweep, which is about the *prompted* path).

**Method / the task pages, honestly.** HF's promptable-segmentation models live under
**`pipeline_tag=mask-generation`** (the owner's correction, confirmed): `image-segmentation` is
dominated by *semantic* models (BiRefNet, SegFormer, Mask2Former) and is the wrong listing for a
point-prompt contract; `zero-shot-image-segmentation` returned zero entries for this family. I ran the
`mask-generation` listing by downloads and by trending, plus `filter=onnx` and `filter=tflite` passes
(the JSON API silently ignores `library=` — a trap worth recording), family searches
(`edgetam`, `efficienttam`, `mobilesam`, `fastsam`, `sam-hq`, `sam3`, …), and read the whole card +
files tree for every candidate that mattered, including the quantized siblings via file inspection.
Tag caveat: several family members are mis-tagged or untagged (MobileSAM sits under
`image-segmentation`/none; FastSAM repos are mostly untagged) — absence from a task page proves
nothing; the searches above are the coverage.

**The one-line answer.** Yes, "SAM-like, small, distilled" already describes what is installed:
EdgeTAM *is* a distilled-from-SAM-2 on-device derivative (RepViT encoder + SAM-2 decoder contract),
and it remains the only family member with our contract, our artefact, an Apache-2.0 licence **and**
any on-device evidence. The quantized siblings exist but two independent measurements say they are a
quality trap, and they would shave ≤ 27 MB off a 305–392 MB residency that is dominated by
activations, not weights. No 2025–26 distilled successor (EfficientTAM, EfficientSAM3, SAM3-LiteText)
has an Android artefact. **Keep the current model; swap nothing until the in-flight fix lands and the
Pixel 9 measurement names a failure.**

## 1. Recording table

Evidence classes: `DOCUMENTED` (card/paper, quoted), `MEASURED` (a named party ran it, device + stage
named), `INFERRED` (reasoned, from what named), `UNVERIFIED` (plausible, nobody checked).

| Candidate | Task | Params / size | Artefact | Runtime | Device evidence | Licence | Verdict |
|---|---|---|---|---|---|---|---|
| [EdgeTAM fp32 (installed)](https://huggingface.co/onnx-community/EdgeTAM-ONNX) | promptable seg, point+box, SAM-2 contract | enc 19.5 MB + dec 21.0 MB fp32; ~9–15M total (enc 8.3M RepViT, dec 6.2M per [Qualcomm card](https://huggingface.co/qualcomm/EdgeTAM)) | ONNX (fp32/fp16/int8/q4) | **ORT CPU (ours)**; LiteRT GPU / QNN ports exist | Pixel 8a GPU enc ~110–220 ms incl. compile, dec ~60 ms `MEASURED` ([LiteRT-Models](https://github.com/john-rocky/LiteRT-Models)); iPhone 15 Pro Max "16 FPS" is decoder-rate, excludes encoder ([issue #24](https://github.com/facebookresearch/EdgeTAM/issues/24)) `DOCUMENTED`; **no CPU-on-phone number published anywhere** `UNVERIFIED` — ours will be the first | Apache-2.0 | **use** (keep; adapter fix in flight) |
| [EdgeTAM ONNX fp16 pair](https://huggingface.co/onnx-community/EdgeTAM-ONNX/tree/main) | same | enc 9.74 + dec 10.45 MB | ONNX fp16 | ORT CPU | quality on our stack `UNVERIFIED`; ORT CPU has no fp16 fast path (weights upconvert) `INFERRED`; [ExecuTorch decoder fp16 measured exact](https://huggingface.co/mlboydaisuke/EdgeTAM-ExecuTorch) (corr 1.000000, 12.6 MB) `MEASURED` — but that is XNNPACK, not ORT | Apache-2.0 | no — no CPU win to buy |
| [EdgeTAM ONNX int8/uint8 pair](https://huggingface.co/onnx-community/EdgeTAM-ONNX/tree/main) | same | enc 4.91 + dec 8.66 MB | ONNX dynamic quant | ORT CPU | repo publishes **no quality eval** `UNVERIFIED`; sibling calibrated **static** int8 encoder broke masks: worst decoded click **0.0185 IoU** vs fp32 (median 0.887) over 37 clicks `MEASURED` ([ExecuTorch card](https://huggingface.co/mlboydaisuke/EdgeTAM-ExecuTorch)); Qualcomm w8a8 ran a **~2.0 s anomaly** on 8 Gen 1 `MEASURED` ([Qualcomm card](https://huggingface.co/qualcomm/EdgeTAM)) | Apache-2.0 | **no** — quality risk vs a ≤27 MB residency win |
| EdgeTAM `q4`/`bnb4` "quants" (same repo) | same | enc graph 0.19 MB + data **19.53 MB — byte-identical LFS oid to the fp32 blob**; dec q4 real at 7.13 MB | ONNX | — | **fake encoder quant**: the q4/bnb4 encoder files reference the fp32 data, q4f16 the fp16 data (file-tree inspection, 19 Nov 2026) `DOCUMENTED` | Apache-2.0 | no — red flag; only the *decoder* q4 files are real |
| [EdgeTAM ExecuTorch XNNPACK](https://huggingface.co/mlboydaisuke/EdgeTAM-ExecuTorch) | same | enc .pte 19.7 MB fp32; dec .pte fp32 24.7 / fp16 12.6 MB, corr 1.0 | `.pte` | ExecuTorch XNNPACK (CPU) | Mac arm64 single process: enc 32.3 ms / dec 23.7 ms — "a relative reference, not a device number" (card's own words) `MEASURED`; no Android number `UNVERIFIED` | Apache-2.0 | trial — as a **runtime swap for the same model** (gated lane), not a model swap |
| [SAM 2.1 Hiera-Tiny](https://huggingface.co/onnx-community/sam2.1-hiera-tiny-ONNX) ([PyTorch](https://huggingface.co/facebook/sam2.1-hiera-tiny)) | promptable seg, same SAM-2 contract; enc 33.5M / dec 6.2M | ONNX: enc fp32 **134.1 MB**, fp16 67.0, int8 52.6, q4f16 28.5; dec 21.0 (identical export sizes to EdgeTAM's dec) `DOCUMENTED` (file trees); [LiteRT pair](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Mask-Decoder): enc v2 fp16 80.3 MB + dec v2 fp16 17 MB | ONNX / LiteRT GPU / QNN NPU | SA-23 1-click **61.9–63.3 (83.5–83.8)** vs EdgeTAM 55.5 (81.7) `DOCUMENTED` (papers; SAM 2.1 figures are for B+ — the Hiera-T row itself unmeasured, see §3) | Pixel 8a GPU enc 577–710 ms / dec 30.9 ms (425/425 nodes); S26 GPU 178–208 / 10.55 ms; S26 NPU 8.04 ms; RPj5 **CPU** dec 156 ms; **no CPU enc number anywhere** `MEASURED` ([decoder card](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Mask-Decoder), [encoder card](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Image-Encoder), [Qualcomm](https://huggingface.co/qualcomm/Segment-Anything-Model-2)) | Apache-2.0 | **trial** — the quality tier behind the *same contract* (an encoder-file swap), but 3.4–6.8× the encoder size belongs in a future GPU/NPU lane, not CPU |
| [EfficientTAM](https://github.com/yformer/EfficientTAM) (Meta, distilled from SAM 2) ([paper](https://arxiv.org/abs/2411.18933)) | promptable seg (point/box/mask, separate prompt-encoder file, single-scale embedding — **contract differs from ours**) | ViT-Ti 18M / ViT-S 34M total; only ONNX = [third-party 512² bundle](https://huggingface.co/egordm/efficienttam-ti-512) fp16 ~40 MB in 5 sessions (card even mis-cites its own paper as arXiv 2403.08243) | `.pt` official; ONNX third-party, 512² | ORT / CoreML / TensorRT (Mac-first) | SA-23 EfficientTAM-S **60.7 (83.0)** — beats EdgeTAM's 1-click `DOCUMENTED` ([paper](https://arxiv.org/html/2411.18933)); iPhone 15 Pro Max **261–1011 ms per frame** full video pipeline `MEASURED` (paper; A100 85–109 FPS); **no Android evidence at all** — "no evidence of Android use" is the finding | Apache-2.0 | **no** for this lane (no phone-CPU evidence, 512²-only export, adapter rework); first revisit if a GPU lane opens or EdgeTAM quality disappoints |
| [MobileSAM](https://github.com/ChaoningZhang/MobileSAM) ([Arm int8 ExecuTorch](https://huggingface.co/Arm/mobile-sam-int8-xnnpack-executorch), [ONNX](https://huggingface.co/PulpCut/mobilesam-onnx)) | promptable seg, SAM-1 contract | TinyViT-5M; ONNX enc 28.2 / dec 16.5 (8.8 quant) MB; int8 .pte 21.7 MB | ONNX / TFLite / .pte / GGUF | ORT CPU / XNNPACK | **the only measured CPU-only full-pipeline number in the family**: Raspberry Pi 5 (Cortex-A76) int8 XNNPACK+KleidiAI p50 **1892.9 ms** @1024², peak mem **320.8 MB**, COCO box-prompt mIoU 73.11 (= fp32 ±0.02) `MEASURED` (Arm card); Qualcomm NPU 173–401 ms enc `MEASURED` | Apache-2.0 | **no** — measured CPU misses the ~360 ms class by ~5×; MagicTouch already owns the small-CPU-fallback slot |
| [SlimSAM-uniform-77](https://huggingface.co/Xenova/slimsam-77-uniform) | promptable seg, SAM-1 contract | pruned SAM ViT-B encoder (77 % pruned) | ONNX (transformers.js, browser) | browser (HF [space](https://huggingface.co/spaces/Xenova/segment-anything-web) feasibility only) | 89k dl/mo, zero phone data `UNVERIFIED`; no Android port found | Apache-2.0 | no — no device evidence, older contract, quality below the SAM-2 class `INFERRED` |
| [SAM 3 / 3.1](https://huggingface.co/facebook/sam3) ([3.1](https://huggingface.co/facebook/sam3.1), [Meta blog](https://ai.meta.com/blog/segment-anything-model-3/)) | promptable *concept* seg (text+point+box) | 848M-class; gated (card returns 401); community quant exports exist ([unsloth](https://huggingface.co/unsloth/sam3.1) bf16/fp8/int8, [sam3-ONNX](https://huggingface.co/tepirale/sam3-ONNX)) — still GB-class working sets | `.pt` gated | desktop | HN launch thread: "too heavy for real time, valued as a teacher" ([45982073](https://news.ycombinator.com/item?id=45982073)) `DOCUMENTED` | **SAM License (`license:other`), gated** | **no** — size + gated + non-Apache terms; stays the desktop-side evaluator |
| [EfficientSAM3](https://huggingface.co/Simon7108528/EfficientSAM3) ([paper](https://arxiv.org/abs/2511.15833)) | promptable concept seg (PHD distillation SAM1→2→3; geometry + text prompts) | encoders ES-RV/TV/EV 0.68–22.4M; SAM3-style decoder ~21M; EV-M total **89.2M** | Stage-1 `.pt` only (distilled on **1 % SA-1B**); ONNX/TensorRT export scripts exist in-repo, no published mobile artefact | PyTorch CUDA | self-reported COCO mIoU 61.6–66.3 on a 4070 Ti `DOCUMENTED`; **no SA-23 / no comparison vs SAM 2.1 or EdgeTAM**; no phone latency `UNVERIFIED` | Apache-2.0 (HF card + repo) | **no — for now** (incomplete release: Stages 2–3 "Planned"; student trained on 1 % data; nothing device-shaped); **watch** — the credible next candidate if it finishes and publishes a geometry-prompt eval |
| [SAM3-LiteText](https://huggingface.co/vil-uob/sam3-litetext-s0) ([paper](https://huggingface.co/papers/2602.12173)) | text-prompted seg | **keeps the SAM3 ViT-H image encoder (353.7M vision params)**; only the 353M text tower is distilled to MobileCLIP 42.5M | safetensors | transformers | SA-Co/Gold CG_F1 53.6 vs SAM3's 54.1 (near-parity) `DOCUMENTED` | Apache-2.0 | **no** — it shrinks the *text* encoder, not the image tower we pay for |
| [EdgeSAM](https://github.com/chongzhou96/EdgeSAM) | promptable seg, SAM-1 contract | 9.6M | iOS Core ML only | Core ML | iPhone 14 ">30 FPS" (decoder-rate caveat) `DOCUMENTED` | **NTU S-Lab 1.0 — non-commercial** | **no** — licence is a ship blocker + no Android artefact |
| [FastSAM](https://huggingface.co/qualcomm/FastSam-S) ([X](https://huggingface.co/qualcomm/FastSam-X)) | everything-at-once YOLO seg; **no point-prompt contract** | YOLOv8s/x | TFLite/ONNX via Ultralytics | QNN | NPU numbers exist but the task is wrong: it segments *everything*, we need "the thing under the finger" `INFERRED` | **AGPL-3.0** | no — wrong task shape + AGPL |
| [SAM-HQ / HQ-SAM](https://huggingface.co/syscv-community/sam-hq-vit-base) | promptable seg, high-quality masks | ViT-B/L/H encoders (90M+) | safetensors; no mobile conversion found `UNVERIFIED` | PyTorch | SA-23 ViT-H 59.1 (79.8) `DOCUMENTED` (EfficientTAM paper's table) | Apache-2.0 | no — encoder class alone breaks the budget; no artefact |
| [EfficientViT-SAM](https://huggingface.co/mit-han-lab/efficientvit-sam) | promptable seg | L0 enc ONNX **123 MB** (xl1 enc 797 MB) | ONNX (repo files) | ONNX (desktop) | repo "no longer maintained" (Oct pass); no phone data `UNVERIFIED` | Apache-2.0 | no — 6× EdgeTAM's encoder for no device evidence |
| Long tail: [TinySAM](https://huggingface.co/xinghaochen/tinysam)/[Q-TinySAM](https://huggingface.co/xinghaochen/Q-TinySAM), [NanoSAM](https://huggingface.co/dragonSwing/nanosam), RepViT-SAM | promptable seg | 5–22M | ONNX for NanoSAM exists; others `.pt` | TensorRT (NanoSAM) / paper | paper claims only, no phone data `UNVERIFIED` | Apache-2.0 | no — no phone evidence; none beats the installed pick's evidence |

Community colour (X/HN, not evidence): a [ggml/vision.cpp port](https://x.com/el_PA_B/status/2041878732189679874)
claims SAM 3.1/3/2.1/2/EdgeTAM in pure C++ with **4-bit quants ("EdgeTAM in 15 MB")** — desktop
Metal/CUDA/CPU; zero Android evidence `UNVERIFIED`. Interesting for a future CPU lane; not decision-grade.
The [litert-community click-to-segment space](https://huggingface.co/spaces/litert-community/sam2-1-tiny-click-to-segment)
and [Xenova's browser demo](https://huggingface.co/spaces/Xenova/segment-anything-web) are feasibility
colour only. [samexporter](https://github.com/vietanhdev/samexporter) exists if we ever need a custom
ONNX export of any family member.

## 2. What actually fits: 305–392 MB, CPU ONNX, point prompts

The honest narrowing — everything above is disqualified except these, and they are all in the same
contract family:

| | Encoder on disk | Decoder on disk | Prompt support | Quantized evidence quality | Fits budget? |
|---|---|---|---|---|---|
| **EdgeTAM fp32 (installed)** | 19.5 MB fp32 | 21.0 MB fp32 | point + box, multi-point refine, 3-mask multimask + IoU (our `input_boxes` fix closes the contract) | int8/fp16 exist; int8 **measured broken** in the only calibrated attempt; fp16 exact on XNNPACK only | yes — the 305–392 MB band *is* this model's measured residency on our device |
| EdgeTAM fp16 | 9.7 MB | 10.5 MB | same | exact on XNNPACK (`MEASURED` corr 1.0), `UNVERIFIED` on ORT CPU | yes, but weights are not what the budget is made of (below) |
| EdgeTAM int8 | 4.9 MB | 8.7 MB | same | **quality UNVERIFIED; one measured failure** | yes on paper, no |
| SAM 2.1 Hiera-Tiny | 67–134 MB | 21.0 MB (same export) | same contract | int8 enc 52.6 MB `UNVERIFIED` | weights fit, but the encoder's 1024² activation working set at fp32 plus ~7 mIoU of quality is the wrong trade on **CPU**; the *quality tier* for a GPU/NPU lane |
| MobileSAM | 28.2 MB | 16.5 MB | point + box | int8 measured quality-clean (mIoU ±0.02) but **1893 ms CPU** | latency no |

**The residency arithmetic that answers "quantized, smallest".** Our 305–392 MB band is dominated by
runtime + 1024² activations, not weights: 3×1024×1024 fp32 input ≈ 12.6 MB, `feat_s0/s1` + embedding
≈ 17 MB more, ORT arena on top, against 40.5 MB of fp32 weights. The [Arm MobileSAM
card](https://huggingface.co/Arm/mobile-sam-int8-xnnpack-executorch) proves the point from outside:
**21.7 MB of int8 weights still peaks at 320.8 MB** at 1024². So the int8 EdgeTAM pair (13.6 MB
weights) would save ≤ 27 MB of a ~305–392 MB budget — a rounding error — while the only calibrated
encoder-quant attempt in the family lost whole masks on some clicks (`MEASURED`). Encoder embeddings
are precomputable per photo (we already cache them per asset+revision), which helps wall time but
not peak residency, since encoder + decoder are co-resident under one model pack.

## 3. Benchmarks and leaderboards — what exists, on what, and what's missing

**Quality, zero-shot interactive SA-23, 1-click (5-click) mIoU** — the one live leaderboard is
[sota2.com's SA-23 image task](https://sota2.com/research/sota/segment-anything-on-sa-23-image);
numbers below are from the papers ([SAM 2](https://arxiv.org/abs/2408.00714), [EdgeTAM](https://arxiv.org/abs/2501.07256), [EfficientTAM](https://arxiv.org/html/2411.18933)):

| Model | SA-23 1-click (5-click) | Class |
|---|---|---|
| SAM 2 / 2.1 (B+) | 61.9–63.3 (83.5–83.8) | `DOCUMENTED` |
| EfficientTAM-S | 60.7 (83.0) | `DOCUMENTED` |
| SAM (ViT-H) | 58.1 (81.3) | `DOCUMENTED` |
| HQ-SAM (ViT-H) | 59.1 (79.8) | `DOCUMENTED` |
| **EdgeTAM** | **55.5 (81.7)** — sota2 lists 56 (81.9) | `DOCUMENTED` |

Interactive 17-dataset video prompts, 1-click: SAM 2 64.3 / **EfficientTAM-S 63** / EdgeTAM n/a
(`DOCUMENTED`, EfficientTAM paper). Video: DAVIS J&F EdgeTAM 87.7 vs SAM 2.1-B+ 90.2; SA-V val 72.3
vs 76.8. **Known weakness, on record:** EdgeTAM 1-click is ~6–7 mIoU behind SAM 2.1 on ambiguous
objects; the paper closes most of it with positive+negative refine points (5-click 81.7 vs 83.5) —
which our UX already supports. **Gap:** the 61.9 SAM-2.1 figure is the *B+* checkpoint; the
Hiera-Tiny row nobody has published.

**Latency — every row carries its device; a laptop/desktop number is not a phone number:**

| Model / stage | Device | Number | Class |
|---|---|---|---|
| EdgeTAM enc / dec, w8a8, NPU | SD 8 Elite Gen 5 / 8 Elite / 8 Gen 3 | 2.6–8.1 / 1.4–3.4 ms | `MEASURED` (Qualcomm) |
| EdgeTAM w8a8, NPU | **SD 8 Gen 1** | **~2.0 s anomaly** — validate quantized builds per SoC | `MEASURED` |
| EdgeTAM enc / dec, LiteRT GPU | Pixel 8a | ~110–220 / ~60 ms | `MEASURED` (community port) |
| EdgeTAM enc / dec, XNNPACK CPU | **Mac arm64** (not a phone) | 32.3 / 23.7 ms — card's own "relative reference" | `MEASURED` |
| SAM 2.1-T enc / dec, LiteRT GPU | Pixel 8a | 577–710 / 30.9 ms (425/425 nodes) | `MEASURED` |
| SAM 2.1-T dec, CPU XNNPACK | Pixel 8a / RPj5 | 222.8 (CompiledModel) or 88 (benchmark_model) / 156 ms | `MEASURED` |
| SAM 2.1-T enc / dec | Galaxy S26 GPU / NPU | 178–208 / 8.0–10.6 ms | `MEASURED` |
| MobileSAM int8, full pipeline, CPU | RPj5 (Cortex-A76) | **1892.9 ms p50**, peak 320.8 MB | `MEASURED` (Arm) |
| EfficientTAM full video frame | iPhone 15 Pro Max | 261 (Ti/2) – 1011 ms (S) | `MEASURED` (paper; arXiv v1 says ~10 FPS, the ICCV 2025 abstract says 28 — conflicting, treat both as upper bounds) |
| MagicTouch (non-SAM fallback we ship) | Pixel 10 CPU | 208 ms whole pipeline | `DOCUMENTED` (Google) |

**The gaps, named.** (a) **No published CPU-on-smartphone encoder number exists for any SAM-family
model at 1024²** — the only CPU anchors are RPj5-class (MobileSAM 1.9 s; SAM 2.1-T decoder 156 ms)
and a Mac (EdgeTAM 32 ms, explicitly not a device number). (b) No SA-23 row for SAM 2.1-T, MobileSAM
or any 2025–26 distillation except EfficientTAM. (c) Quantized EdgeTAM has exactly one quality
measurement in the world and it failed. (d) **Pixel 9 CPU for EdgeTAM: nothing anywhere — the bigger
agent's in-flight measurement is the only source that will exist.** What we must measure on the
Pixel 9 (benchmark build) before any keep/swap call: encoder p50/p90 first-run vs steady with
readback; decoder per-tap; peak RSS against the 305–392 MB band next to the embedder; thermal drift
over ~10 consecutive taps; and mask quality on 100 of our photos (hair, straps, glass) at 1-click
vs 3-click vs box.

**Traps on record for the GPU/NPU lane that will eventually qualify this path:** the SAM 2.1-T
LiteRT v1 build was **fully GPU-delegated and silently wrong** on Pixel 8a (corr 0.265 — rank-3
attention; v2 fixes it, [card](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Mask-Decoder));
SAM 2.1-T needs the batch dim kept in attention; split GPU delegation is slower than CPU on
mid-range Mali. If we ever qualify GPU for this path, those are our first three bugs, pre-written.

## 4. Recommendation

**Keep EdgeTAM fp32 ONNX. Let the in-flight adapter fix land and be measured first.** The owner's
"something like SAM, quantized, smallest, or distilled" is, precisely: EdgeTAM is already the
distilled-from-SAM-2 mobile derivative; its int8/fp16 quants exist but are a quality trap with one
measured failure and a per-SoC anomaly on record, worth ≤ 27 MB of an activation-dominated budget;
and the newest distilled generation (EfficientTAM, EfficientSAM3, SAM3-LiteText) has no Android
artefact — EfficientTAM is the strongest of them on quality (SA-23 60.7 vs 55.5) and the first to
revisit, but only with the same device evidence we currently hold for no candidate but EdgeTAM.

The pack-swap cost (download + adapter + parity gate + version bump + requalification, under
one-download-per-version) is justified only if the **fixed** current model fails measurably, and in
this order of blame:

1. **It fails the interaction budget on our photos** — Pixel 9 CPU encoder+decoder wall time lands
   outside the ~360 ms class. First remedy is a **runtime swap, not a model swap**: the verified
   XNNPACK `.pte` pair (same weights, decoder fp16 12.6 MB, corr 1.0) exists before any pack change;
   a smaller input tile (512²) is the second lever; only then a model change, and then MobileSAM is
   *not* the answer (measured ~1.9 s CPU class) — EfficientTAM at 512² is the only smaller-latency
   candidate with any mobile evidence, and it costs an adapter rework.
2. **It fails residency** — measured RSS beyond ~392 MB next to the embedder. Then the int8 pair
   becomes a *parity-gated trial*, not a blind swap: 100-photo mask parity vs fp32 first, worst-click
   IoU reported, per the skill's rule that a suspiciously small quant may not do the full task.
3. **It fails quality** — 1-click masks on our photo mix (hair, straps, glass, layered clothes) that
   negative-point refinement can't rescue, on ≥100 labelled photos. Then SAM 2.1 Hiera-Tiny is the
   qualified upgrade: same contract, encoder-file swap, +6–7 mIoU 1-click — but on CPU it multiplies
   the encoder cost ×3.4–6.8, so it belongs to the **GPU/NPU qualification lane** (where its
   577–710 ms Pixel 8a GPU encoder is the known number to beat), not to this CPU path.

Nothing in this sweep changes the automatic-matte lane (ormbg) or the MagicTouch fallback; those are
settled in [segmentation-2026-11-16.md](segmentation-2026-11-16.md). Watch items, revisit at a
future pass: EfficientSAM3 Stage 3 + a geometry-prompt eval + a mobile artefact; the ggml vision.cpp
EdgeTAM 4-bit line if it ever shows Android numbers; a SA-23 row for SAM 2.1-T if Meta or the
community publishes one.

## 5. Links

- Installed family: [onnx-community/EdgeTAM-ONNX](https://huggingface.co/onnx-community/EdgeTAM-ONNX) · [files](https://huggingface.co/onnx-community/EdgeTAM-ONNX/tree/main) · [facebook/EdgeTAM](https://huggingface.co/facebook/EdgeTAM) · [yonigozlan/EdgeTAM-hf](https://huggingface.co/yonigozlan/EdgeTAM-hf) (transformers mirror) · [CVPR 2025 paper](https://arxiv.org/abs/2501.07256) · [repo](https://github.com/facebookresearch/EdgeTAM)
- EdgeTAM quant/runtime siblings: [ExecuTorch XNNPACK card](https://huggingface.co/mlboydaisuke/EdgeTAM-ExecuTorch) (int8 failure + fp16 decoder exactness measured) · [Qualcomm](https://huggingface.co/qualcomm/EdgeTAM) · [LiteRT-Models zoo](https://github.com/john-rocky/LiteRT-Models) · [Flutter ONNX app](https://github.com/IoT-gamer/flutter_segment_anything_app) (community mobile port)
- SAM 2.1 tier: [onnx-community/sam2.1-hiera-tiny-ONNX](https://huggingface.co/onnx-community/sam2.1-hiera-tiny-ONNX) · [litert-community decoder](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Mask-Decoder) (rank-3 trap + full device tables) · [encoder](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Image-Encoder) · [apple/coreml-sam2.1-tiny](https://huggingface.co/apple/coreml-sam2.1-tiny) · [Qualcomm SAM-2 card](https://huggingface.co/qualcomm/Segment-Anything-Model-2)
- Distilled successors: [EfficientTAM repo](https://github.com/yformer/EfficientTAM) · [paper](https://arxiv.org/abs/2411.18933) · [egordm 512² ONNX bundle](https://huggingface.co/egordm/efficienttam-ti-512) · [EfficientSAM3](https://huggingface.co/Simon7108528/EfficientSAM3) · [paper](https://arxiv.org/abs/2511.15833) · [SAM3-LiteText](https://huggingface.co/vil-uob/sam3-litetext-s0) · [paper](https://huggingface.co/papers/2602.12173)
- Smallest / oldest tier: [Arm MobileSAM int8 XNNPACK](https://huggingface.co/Arm/mobile-sam-int8-xnnpack-executorch) (the CPU anchor) · [MobileSAM](https://github.com/ChaoningZhang/MobileSAM) · [PulpCut mobilesam-onnx](https://huggingface.co/PulpCut/mobilesam-onnx) · [SlimSAM](https://huggingface.co/Xenova/slimsam-77-uniform) · [TinySAM](https://huggingface.co/xinghaochen/tinysam) · [NanoSAM ONNX](https://huggingface.co/dragonSwing/nanosam) · [EfficientViT-SAM](https://huggingface.co/mit-han-lab/efficientvit-sam) · [EdgeSAM](https://github.com/chongzhou96/EdgeSAM) · [FastSam-S](https://huggingface.co/qualcomm/FastSam-S) · [sam-hq](https://huggingface.co/syscv-community/sam-hq-vit-base)
- SAM 3 line: [facebook/sam3](https://huggingface.co/facebook/sam3) · [sam3.1](https://huggingface.co/facebook/sam3.1) (gated) · [Meta blog](https://ai.meta.com/blog/segment-anything-model-3/) · [unsloth/sam3.1](https://huggingface.co/unsloth/sam3.1) · [HN launch thread](https://news.ycombinator.com/item?id=45982073)
- Benchmarks: [sota2 SA-23 image leaderboard](https://sota2.com/research/sota/segment-anything-on-sa-23-image) · [sota2 SA-V val](https://sota2.com/research/sota/semi-supervised-video-object-segmentation-on-sa-v-val) · [EfficientTAM tables](https://arxiv.org/html/2411.18933) · [EdgeTAM paper](https://arxiv.org/abs/2501.07256)
- Tooling / community: [samexporter](https://github.com/vietanhdev/samexporter) (SAM/2.1/3 → ONNX) · [ggml vision.cpp SAM line](https://x.com/el_PA_B/status/2041878732189679874) · [litert-community browser demo](https://huggingface.co/spaces/litert-community/sam2-1-tiny-click-to-segment) · [john-rocky/edge-compat records](https://github.com/john-rocky/edge-compat)
- In-tree: [segmentation.md](../segmentation.md) · [segmentation-2026-11-16.md](segmentation-2026-11-16.md) · [features/cutout.md](../../features/cutout.md) · [features/model-packs.md](../../features/model-packs.md)
