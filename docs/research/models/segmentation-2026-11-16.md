# On-device subject segmentation / matting — model decision (16 Nov 2026)

Target: Pixel 9 (Tensor G4, Mali-G715, no usable NPU), LiteRT, viewer-only, one photo at a time.
Need a soft subject mask **and** a signal we can threshold to decide whether a "long-press to cut out"
glow is honest. Every row carries `DOCUMENTED` (quoted from card/docs), `MEASURED` (someone ran it, with
device + stage named), `INFERRED`, or `UNVERIFIED`. No latency below is ours; nothing was downloaded.
Prior art: [segmentation.md](../segmentation.md) (Oct 2026, same conclusion on quality, no Android artefact for BiRefNet).

## Candidate table (HF task pages, `library=litert|tflite`, org searches, 16 Nov 2026)

| Candidate | Task | Size / params | Artefact | Runtime | Device evidence | Licence | Verdict |
|---|---|---|---|---|---|---|---|
| [ormbg](https://huggingface.co/litert-community/ormbg-LiteRT) | subject alpha matte | 176 MB, ~44M ISNet | `ormbg.tflite` fp32 | LiteRT GPU 246/246 nodes | **246 ms** p50 + readback, Pixel 8a GPU; +pre/post 361 ms; load 2.6 s; CPU 5 263 ms `MEASURED` | Apache-2.0 | **use** |
| [DIS IS-Net general-use](https://huggingface.co/litert-community/DIS-ISNet-LiteRT) | high-detail cutout | 176 MB, ISNet | `dis.tflite` fp32 | LiteRT GPU 247/247 | 240.5 ms benchmark_model, Pixel 8a GPU `MEASURED`; 72.4 ms S26 GPU `MEASURED` | Apache-2.0 | trial (quality escape hatch) |
| [MODNet](https://huggingface.co/litert-community/MODNet-LiteRT) | portrait matte | 26 MB, 6.5M | `modnet.tflite` | LiteRT GPU 551/551 | 79 ms LiteRT_CL / 59.6 ms delegate, Pixel 8a `MEASURED` | Apache-2.0 | trial (people only) |
| [U²-Net](https://huggingface.co/litert-community/U-2-Net) | saliency cutout | 88 MB fp16, 44M | `u2net_fp16.tflite` | LiteRT GPU 374/374 | 147 ms LiteRT_CL / 117.7 ms delegate, Pixel 8a `MEASURED` | Apache-2.0 | trial (320² edges) |
| [Lumen Cutout](https://huggingface.co/subhashhhhhh/lumen-cutout) | 1024² subject mask | 63.6 MB all-int8 | `lumen_cutout_1024_int8.tflite` + 42 AOT NPU files | LiteRT NPU (Qualcomm) | NPU only: 23.7 ms S26, 182 ms 7 Gen 1 `MEASURED`; **CPU path degrades, median IoU 0.96 vs 0.993** `DOCUMENTED` | MIT | **no** — NPU-only arithmetic, G4 has no usable NPU |
| Lumen v2 `cutout_512.tflite` | 512² float cutout "for GPUs" | 134 MB | `cutout_512.tflite` | LiteRT GPU (unstated) | **no device latency, no GPU-residency claim** `UNVERIFIED` | MIT | trial (see §4) |
| [BiRefNet-Lite](https://huggingface.co/litert-community/BiRefNet-Lite) | dichotomous seg | 184 MB fp32 | `BiRefNet-Lite-fp32.tflite` | CPU snippet only; **no GPU claim** | 8-day-old single-contributor conversion, 36 dl/mo, 0 discussions `DOCUMENTED`; graph has deformable conv / `roll` / >4D, absent from the [GPU op list](https://ai.google.dev/edge/litert/performance/gpu) `INFERRED` | MIT | **no** — no GPU residency; partial delegation is slower than CPU |
| [ML Kit Subject Segmentation](https://developers.google.com/ml-kit/vision/subject-segmentation/android) | foreground + per-subject masks | ~200 KB SDK, model via Play services | GMS module `subject_segment` | Play services, opaque | **no latency published anywhere** `UNVERIFIED`; beta, no SLA; requires ≥512² input | Google terms | trial (parity baseline) |
| [MediaPipe Interactive Segmenter (MagicTouch)](https://ai.google.dev/edge/mediapipe/solutions/vision/interactive_segmenter) | point/scribble mask | 30.5 MB int8 `.task`, 768² | MediaPipe Task | CPU/GPU delegate | 208.2 ms CPU / 580.6 ms GPU **Pixel 10**, whole pipeline `DOCUMENTED` | Apache-2.0 (model card terms) | trial (fallback when no auto subject) |
| [MediaPipe Image Segmenter](https://ai.google.dev/edge/mediapipe/solutions/vision/image_segmenter) | 21-class semantic | DeepLab-v3 257² / selfie 256² | `.tflite` via Task | CPU/GPU delegate | 123.9 / 103.3 ms Pixel 6 (DeepLab) `DOCUMENTED` | Apache-2.0 | **no** — fixed 21 classes ≠ subject lift |
| [RMBG-2.0](https://huggingface.co/briaai/RMBG-2.0) | alpha matte | 0.2B, BiRefNet arch | safetensors only | PyTorch/ONNX | no TFLite, no Android port `UNVERIFIED` | **CC BY-NC 4.0** (gated) | no — non-commercial + no artefact |
| SAM 3 / 3.1, MobileSAM, EdgeTAM | promptable seg | 0.9B / 6.9M / 9.1M | `.tflite`/QNN | LiteRT GPU | Prompted masks, binary; EdgeTAM max 1024² encoder ~110-220 ms Pixel 8a `MEASURED` (prior doc) | Apache-2.0 / SAM License | no — prompt-first, no matte, more moving parts |

## 1. Ranked shortlist

| # | Model | Size / format | Runtime | Licence | Native confidence signal | Published device latency | Evidence |
|---|---|---|---|---|---|---|---|
| 1 | **ormbg** (ISNet) | 176 MB **fp32** `.tflite`, fixed 1024² | LiteRT `CompiledModel` GPU, 246/246 nodes, 1 partition | Apache-2.0 | none (soft alpha only) | 246 ms + readback, Pixel 8a GPU, thermal 0; 361 ms with pre/post | `MEASURED` (card) |
| 2 | **DIS IS-Net** | 176 MB fp32, 1024² | same | Apache-2.0 | none | 240.5 ms Pixel 8a GPU; 72.4 ms S26 GPU | `MEASURED` (card) |
| 3 | **MODNet** | 26 MB, 512² | same, 551/551 nodes | Apache-2.0 | none | 79 ms LiteRT_CL Pixel 8a | `MEASURED` (card) |
| 4 | **U²-Net fp16** | 88 MB, 320² | same, 374/374 | Apache-2.0 | none | 147 ms LiteRT_CL Pixel 8a | `MEASURED` (card) |
| 5 | **ML Kit Subject Segmentation** | ~200 KB SDK, model unbundled | Play services | Google terms, beta | foreground confidence mask | **none published** | `UNVERIFIED` |
| — | MagicTouch | 30.5 MB int8, 768² | MediaPipe Task | Apache-2.0 | float32 confidence mask (per stroke) | 208 ms CPU Pixel 10 | `DOCUMENTED` |

All five write a per-pixel probability in [0,1]; none has a quality/IoU head. Verified on-device residency
for #1-#4 is on **Pixel 8a (Tensor G3, same Mali-G715 family as the G4)**; Pixel 9 is `INFERRED` equal
within ±20 %, not measured.

## 2. The confidence question

| Model | What can actually be thresholded |
|---|---|
| ormbg, DIS, U²-Net, MODNet, BiRefNet | **Nothing native.** Sigmoid alpha only. Four derived statistics are honest, and all are cheap (one pass over the 1 MP mask, <3 ms): **(a) ambiguous fraction** — share of pixels with 0.2 < p < 0.8 (measures exactly what a matte is unsure about); **(b) area fraction** — mask area / frame; **(c) border contact** — share of the mask perimeter lying on the frame edge; **(d) largest-component share** — 1 − (2nd..nth components / total). |
| ML Kit | `foregroundConfidenceMask` is a per-pixel probability, **not a quality score** (`DOCUMENTED`). Same four derivations apply. Multi-subject mode gives per-subject masks, so (d) becomes free. |
| MagicTouch | Returns a float32 confidence mask for the prompted object (`DOCUMENTED`); same derivations, but the prompt supplies the subject, so (b)/(c) lose meaning. |
| MediaPipe Image Segmenter | `qualityScores: float[]` exists in `ImageSegmenterResult` (`DOCUMENTED`) but is **optional and model-dependent**; which stock model populates it is `UNVERIFIED`. Not a cutout model anyway. |

**Verdict: no shortlisted model gives an honest *quality* signal.** (a)-(d) are honest as a **reject**
gate — they reliably catch "background grabbed", "multi-subject mush", "no enclosed subject" — and
dishonest as a **promise**. Proposed gate (a **proposal**, `UNVERIFIED`, to be calibrated, not a finding):

| Reject when | Why | Threshold |
|---|---|---|
| ambiguous fraction high | model is guessing at the boundary | > 0.06 of pixels in (0.2, 0.8) |
| area degenerate | screenshot / document / wall / nothing | area < 0.03 or > 0.90 |
| border contact high | it lifted the background, not a subject | > 0.35 of mask perimeter on the frame edge |
| fragmented | scattered prediction across the frame | largest component < 0.70 of mask |

Consequence for the glow: it ships only after this gate reaches **precision ≥ 0.9 at ≥ 50 % recall on
≥ 200 of our own labelled photos** (`aspiration`, nothing measured). Until then the affordance must be
the honest one: long-press → visible `Finding subject` → terminal `No clear subject`, no pre-emptive glow.

## 3. Cost on our device (Pixel 9, GPU, in the viewer)

| Item | Value | Class |
|---|---|---|
| ormbg 1024² invoke + readback | 246 ms (Pixel 8a, same Mali generation); **~220-300 ms on G4** | `MEASURED` / `INFERRED` |
| + pre/post (resize 1024², NCHW write, mask upscale, component pass) | ~115 ms → **~360 ms wall** | `INFERRED` from card's 361 ms figure |
| first load (GPU compile + warm-up) | ~2.6 s, must be off the gesture path | `MEASURED` (card) |
| peak memory | 941 MB on RPi **CPU**; GPU residency not published; next to our embedding working set of 1.03 GB | `INFERRED`, needs measuring |
| our embedding baseline | one invoke ≈ 1.0 s GPU `FLOAT32`; drain 32-50 images/min (1.2-1.9 s/image) | `MEASURED` ([README](../embedding-acceleration/README.md)) |

One cutout is **~⅓ of one embedding invoke**, so the cost is fine per gesture and unacceptable per photo
of the library (23k × 0.36 s ≈ 2.3 h of GPU). It **does** compete with the drain: same GPU, same
`Environment`, and the drain already fights queries. Rule: masks go through the same preemption lane as
queries, one model resident at a time, mask released on viewer exit; never on the grid.

## 4. Recommendation

**ormbg, fp32 `.tflite`, 1024², LiteRT `CompiledModel` GPU, Apache-2.0** — the only cutout model on
Android with a documented fully-delegated GPU graph, a permissively licensed ISNet that matches the
apache-2.0 alternative to RMBG's non-commercial terms, and a pixel-level soft alpha we can gate on.
Compute on viewer open (debounced ~150 ms), cache the alpha beside the thumbnail, glow only when the gate
passes.

Runners-up and their disqualifiers: **DIS** — same licence, marginally better fine structure, but GPU
slower here and the card's "~11 ms" is an async `run()` number the card itself retracts; keep it as the
quality escape hatch, not the default. **MODNet** — 26 MB and 79 ms but portrait-only; fails pets, food,
documents, screenshots, which is most of the library. **U²-Net** — 320² loses hair/fur/stems. **ML Kit** —
zero integration and a confidence mask, but beta, unbundled, opaque, and *no latency published anywhere*,
so we cannot promise a gesture. **BiRefNet-Lite** — the quality leader has no GPU-resident artefact; its
graph (deformable conv, `roll`, >4D tensors) is absent from the [supported GPU ops](https://ai.google.dev/edge/litert/performance/gpu),
and Google's own note says split delegation is slower than CPU. **Lumen Cutout** — the one model built
for exactly this gesture in exactly this app category, but its speed lives on Qualcomm NPUs and its CPU
fallback loses accuracy by design; on a G4 it is a 63 MB int8 model running the wrong arithmetic.

What would change the answer:
- **`cutout_512.tflite`** (134 MB float, "v2, for GPUs") proves **fully GPU-resident on Mali at < 200 ms**
  and beats ormbg on 100 of our photos → switch: half the resolution, same MIT licence, no NPU dependency.
- ormbg measures **> 600 ms or > 700 MB** on the Pixel 9 → drop to U²-Net 320² for objects and MODNet for
  people rather than accept a stutter.
- **ML Kit** measures **< 150 ms** and its confidence mask gates cleanly → use it; zero model work, no
  download size, and the subject decision becomes Google's problem.
- the gate cannot reach **precision 0.9** on 200 labelled photos → **do not ship the glow**; ship
  long-press → attempt → terminal state. A glow that lies is worse than no glow.

## 5. Links

- ormbg: [card](https://huggingface.co/litert-community/ormbg-LiteRT) · [source weights](https://huggingface.co/schirrmacher/ormbg) · [Android recipe + `BgRemover.kt`](https://github.com/john-rocky/LiteRT-Models/tree/main/ormbg) · [MODELS.md row](https://github.com/john-rocky/LiteRT-Models/blob/main/MODELS.md)
- DIS: [card](https://huggingface.co/litert-community/DIS-ISNet-LiteRT) · [upstream](https://github.com/xuebinqin/DIS)
- MODNet: [card](https://huggingface.co/litert-community/MODNet-LiteRT) · [paper 2011.11961](https://arxiv.org/abs/2011.11961)
- U²-Net: [card](https://huggingface.co/litert-community/U-2-Net) · [upstream](https://github.com/xuebinqin/U-2-Net)
- Lumen Cutout: [card](https://huggingface.co/subhashhhhhh/lumen-cutout) · [files](https://huggingface.co/subhashhhhhh/lumen-cutout/tree/main) · [code](https://github.com/subhashhhhhh/lumen-cutout) · [paper, Zenodo](https://doi.org/10.5281/zenodo.24152780)
- BiRefNet-Lite: [card](https://huggingface.co/litert-community/BiRefNet-Lite) · [files](https://huggingface.co/litert-community/BiRefNet-Lite/tree/main) · [upstream](https://github.com/ZhengPeng7/BiRefNet) · [deform-conv ONNX issue #229](https://github.com/ZhengPeng7/BiRefNet/issues/229)
- ML Kit: [Android guide](https://developers.google.com/ml-kit/vision/subject-segmentation/android) · [sample](https://github.com/googlesamples/mlkit/tree/master/android/vision-quickstart)
- MediaPipe: [Interactive Segmenter](https://ai.google.dev/edge/mediapipe/solutions/vision/interactive_segmenter) · [Image Segmenter](https://ai.google.dev/edge/mediapipe/solutions/vision/image_segmenter) · [Android sample](https://github.com/google-ai-edge/mediapipe-samples/tree/main/examples/interactive_segmentation/android)
- Runtime: [GPU op support list](https://ai.google.dev/edge/litert/performance/gpu) · [GPU delegate notes](https://ai.google.dev/edge/litert/android/gpu) · [litert-samples](https://github.com/google-ai-edge/litert-samples)
- Licences: [RMBG-2.0 CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/deed.en) · [ormbg Apache-2.0](https://huggingface.co/schirrmacher/ormbg)
- Prior art in-tree: [segmentation.md](../segmentation.md) · [google-photos-cutout-text-2026-11-14.md](../google-photos-cutout-text-2026-11-14.md)
