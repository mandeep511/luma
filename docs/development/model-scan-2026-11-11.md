# Model scan — 11 November 2026

Second-pass scan after [model-review-2026-11-11.md](model-review-2026-11-11.md) and
[model-decision-2026-11-11.md](model-decision-2026-11-11.md). Scope: face detection, face
recognition, OCR, object detection, and a later segmentation/matting tier.

Method: Hugging Face API (`/api/models/{id}?blobs=true` and `/tree/{revision}`), publisher model
cards, GitHub release assets and licence files, and OpenCV/InsightFace reference inference code.
Every byte count and hash below was read from the API, not from a blog. **No latency number in this
document was measured on a Pixel.** Numbers marked *publisher* or *third-party* are from another
device or another eval harness and must not be read as phone performance.

The prior documents are not contradicted where they were right. Five findings about the current build
and the publisher contracts come first because they matter more than any new model.

---

## 1. Pinned artifacts still resolve

Re-checked the immutable revisions the code actually uses (`ModelPacks.kt`). Every file still
resolves at its pinned revision with the pinned size and LFS SHA-256:

| Pin | File | Bytes | SHA-256 (first 16) |
|---|---|---|---|
| `litert-community/RF-DETR-Nano-LiteRT@de052d53` | `rfdetr_graphA_fp16.tflite` | 48,634,176 | `de71a9c0c3fb2e1c` |
| | `rfdetr_graphB_fp16.tflite` | 7,594,960 | `ced9a6b29f8196c6` |
| `litert-community/PP-OCRv6-Small-LiteRT@3e5c5c63` | det 640 / rec 320 / vocab | 12,380,664 / 21,477,068 / 168,510 | `ec9430b6…` / `569bae77…` / `9c89db8a…` |
| `opencv/face_detection_yunet@3cc26e7f` | `face_detection_yunet_2023mar.onnx` | 232,589 | `8f2383e4dd3cfbb4` |
| `immich-app/buffalo_s@0ff17518` | `detection/model.onnx` | 2,524,817 | `5e4447f50245bbd7` |
| | `recognition/model.onnx` | 13,616,099 | `9cc6e4a75f0e2bf0` |

Nothing needs re-pinning. The PP-OCRv6 repo also ships `rec_640` and `rec_960` heads (same
21,477,068 B weight count, different widths) and `examples/android/*.kt` — useful for the later
wide-line work.

---

## 2. Contract problems in the current face path

These are more valuable than a model swap. All are evidence-backed, none is a device measurement.

1. **ArcFace channel order is probably inverted.** InsightFace's ONNX inference path is
   `cv2.dnn.blobFromImages(imgs, 1/input_std, size, mean, swapRB=True)` — the model consumes **RGB**
   in `[-1, 1]`. `ImagePrep.alignedFace()` feeds **BGR** (`bgr = true`) with the comment
   `// InsightFace/buffalo_s expects BGR in [-1, 1]; RGB lowers identity quality sharply.`
   One of the two is wrong. `raccoon_s`'s manifest confirms mean 127.5 / std 127.5 and
   `preprocessing_version: insightface-arcface-1`; it says nothing that justifies BGR.
   Evidence: <https://github.com/deepinsight/insightface/blob/master/python-package/insightface/model_zoo/arcface_onnx.py>.
2. **YuNet is being run against its design envelope.** The reference demo calls
   `setInputSize([w, h])` on the native image (default 320×320, aspect preserved). The app runs a
   square-stretched 640 input (`AndroidTaskExecutor.kt`, "square-stretched 640"). YuNet detects faces
   "between around 10×10 and 300×300" pixels *at input scale*; a 40 px face in a 4000 px-wide group
   photo becomes ~6 px at 640 and falls below that range. The fix is tiling or aspect-preserving
   input, not a new backbone. Evidence:
   <https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet>.
3. **The YuNet model card advertises a file that does not exist.** The README documents
   `face_detection_yunet_2026may.onnx` (dynamic H/W, OpenCV 5 ORT engine). The repo has one branch
   (`main`) and no such file. Do not plan on it.
4. **MagicTouch pin is still `/latest/` in code.** `ModelPacks.kt` line ~157 uses
   `…/interactive_segmenter_v2/magic_touch/int8/latest/…` while the decision doc requires the
   versioned `…/int8/1/…` path. Code and doc disagree; the doc is right.
5. **buffalo_s now has published accuracy, and it is weak on hard sets.** InsightFace's model zoo
   publishes MR-ALL 71.87 and IJB-C(E4) 95.02 for buffalo_s, against MR-ALL 91.25 / IJB-C 97.25 for
   buffalo_l. The earlier statement "no mobile-size upgrade is both more accurate and cheaper" is
   still true, but the size of the accuracy gap (+19.4 MR-ALL) was not previously quantified.
   Evidence: <https://github.com/deepinsight/insightface/blob/master/python-package/docs/model_zoo.md>.

---

## 3. Face detection

WIDER FACE numbers below come from three different harnesses and are **not** directly comparable
across rows; the source is named in each reason.

| Decision | Model | Licence | Size | Runtime path | Evidence | Strongest reason |
|---|---|---|---|---|---|---|
| **Keep** | YuNet 2023mar | MIT | 232,589 B ONNX | ORT 1.31.1, CPU-little (shipping) | <https://huggingface.co/opencv/face_detection_yunet> | Measured 0.7503 WIDER-hard (OpenCV eval) at 232 KB — beats the SCRFD-500M-class detector in the people pack (0.6851 for the 500M row of the SCRFD table) at 1/11 the size. |
| Add optional | YuNet int8bq | MIT | 122,489 B ONNX | ORT, drop-in | same repo, `face_detection_yunet_2023mar_int8bq.onnx` | Same 0.7503 hard AP as fp32 per OpenCV's own table; only worth wiring if the 640 face pass ever shows up in a profile. |
| Add optional tier | SCRFD-2.5G bnkps | InsightFace weights = **non-commercial** (re-upload tags Apache-2.0, which grants nothing) | 3,291,737 B ONNX | ORT, 640², strides 8/16/32, 5 kps | <https://huggingface.co/RuteNL/SCRFD-face-detection-ONNX> | +2.1 WIDER-hard (77.13) over YuNet with the same 5-point alignment contract ArcFace already consumes. Only if device parity shows YuNet missing small faces. |
| Add optional tier | SCRFD-10G bnkps | **non-commercial** | 16,923,827 B ONNX | ORT, 640² | same repo (`10g_bnkps.onnx`); identical bytes to buffalo_l `detection/model.onnx` | 82.80 WIDER-hard, the best accuracy that still fits a mobile download. A charging-only re-scan tier, not the bulk path. |
| Replace? No | YOLO11n-face (Mobilint) | **GPL-3.0** on the card, derived from AGPL-3.0 Ultralytics weights | 10,570,416 B ONNX | ONNX only; no LiteRT | <https://huggingface.co/mobilint/YOLO11n-face> | 0.77786 hard AP (third-party, qbruntime, 3226 WIDER samples) for several GFLOPs at 640 against a 232 KB model, plus a copyleft licence. Not worth it. |
| Replace? No | YOLO26n-face (community) | **AGPL-3.0** | 5,390,597 B `.pt` | **PyTorch only — no ONNX/LiteRT export exists** | <https://huggingface.co/Shubham12864/YOLO26n-face> | There is no official Ultralytics face model; every "YOLO26-face" is a WIDER fine-tune with no published AP and no mobile artifact. |
| Replace? No | YOLOv8n-face (Lindevs) | repo says MIT; weights initialised from **AGPL-3.0** YOLOv8 | 12,250,955 B ONNX / 6,281,321 B `.pt` | ONNX release asset | <https://github.com/lindevs/yolov8-face/releases/tag/1.0.1> | Prebuilt ONNX exists, but 3.0 M params / 8.1 GFLOPs @640 and an MIT label that cannot relicense Ultralytics-derived weights. |
| No | RetinaFace MNet-0.25 (AMD) | Apache-2.0 tag (weights provenance unstated) | 1,767,506 B int8 ONNX | ONNX | <https://huggingface.co/amd/retinaface> | The card publishes no accuracy at all; nothing to rank it above YuNet, at 7.6× the size. |

**Reading the table.** WIDER-hard is dominated by very small faces; a gallery is dominated by
mid-size faces in groups. The real YuNet failure mode is item 2 above, not backbone capacity. Do not
buy a 16 MB detector before fixing the input geometry.

**Rejected outright:** any face detector whose only artifact is `.pt` or CoreML. This app has no
PyTorch runtime and no iOS target.

---

## 4. Face recognition / embeddings

| Decision | Model | Licence | Size | Runtime path | Evidence | Strongest reason |
|---|---|---|---|---|---|---|
| **Keep** | buffalo_s `w600k_mbf` (MobileFaceNet, 512-D) | **non-commercial** (signed `MODEL.LICENSE`, grant `non-commercial`, 2026-08-29) | 13,616,099 B ONNX | ORT 1.31.1, 112², 512-D (shipping) | <https://huggingface.co/immich-app/buffalo_s> + model zoo | The only 512-D recogniser already integrated and device-validated here; InsightFace 2.0's new `raccoon_s` ships **the identical file** (`sha256 9cc6e4a7…`), so it has not been superseded. |
| **Add optional quality tier** | buffalo_l `ResNet50@WebFace600K` | **non-commercial** | 174,383,860 B ONNX | ORT, 112², 512-D, same preprocessing | <https://huggingface.co/immich-app/buffalo_l> | MR-ALL 71.87 → 91.25 and IJB-C 95.02 → 97.25 on the publisher's own table. This is the single largest identity-quality lever available, at 12.8× the bytes. |
| Add optional permissive tier | SFace 2021dec | **Apache-2.0** per directory `LICENSE` (training-data provenance still open, opencv_zoo#313) | 38,696,353 B fp32 / 9,896,933 B int8 / 10,667,852 B int8bq | ORT, 112², **128-D**, RGB 0..255 no mean (`swapRB=true`, scale 1) | <https://huggingface.co/opencv/face_recognition_sface> | The only licence-clean swap: 9.9 MB int8, 128-D, 0.9932 on the zoo's own `tools/eval` run. Its hard-set accuracy is unpublished, so it is a licensing fallback, not an upgrade. |
| No | EdgeFace-XXS / S-GAMMA | **CC BY-NC-SA 4.0** | 5,032,125 B / 14,695,737 B `.pt` | PyTorch; ONNX export is yours to write | <https://huggingface.co/Idiap/EdgeFace-XXS> | 1.24 M params / 94.7 MFLOPs is genuinely tiny, but LFW 99.57 and CFP-FP 93.63 are *below* buffalo_s's 99.70 / 98.00, and the licence is still non-commercial and share-alike. |
| No | AdaFace IR-101 (CVLFace) | code MIT, weights trained on WebFace12M — card says "follow the license of the training dataset" | 260,980,552 B | PyTorch → ONNX export | <https://huggingface.co/minchul/cvlface_adaface_ir101_webface12m> | Best-in-class accuracy on academic benchmarks, 19× buffalo_s's size, and the weight licence resolves to the dataset's academic terms. |
| No-op | `raccoon_s` (InsightFace 2.0) | **non-commercial** | 36,573,350 B zip: `det_10g_wo.onnx` 16,940,585 + `face_verifier_mnv2.onnx` 8,885,309 + `w600k_mbf.onnx` 13,616,099 | ORT | <https://github.com/deepinsight/insightface/releases/tag/model-zoo> | Its recogniser is byte-identical to the pinned one. Only the SCRFD-10G detector and a MobileNetV2 verifier are new. |

**Contract to preserve:** 112×112, 5-point similarity warp, 512-D L2-normalised, cosine. Any swap
that changes dimension or alignment template is an index migration (shadow index + RRF), not a slot
edit.

**Open question worth one hour:** `buffalo_s` is 71.87 MR-ALL. If this library is mostly well-lit
frontal faces, the gap may be irrelevant and buffalo_l is wasted 160 MB. If it contains children,
profile shots and masks, it is the difference between "works" and "people keep splitting".

---

## 5. OCR

| Decision | Model | Licence | Size | Runtime path | Evidence | Strongest reason |
|---|---|---|---|---|---|---|
| **Keep** | PP-OCRv6 Small (det 640 + rec 320) | Apache-2.0 | 12,380,664 + 21,477,068 + 168,510 B | LiteRT 2.3.2 (shipping), GPU needs explicit FP32 | <https://huggingface.co/litert-community/PP-OCRv6-Small-LiteRT> | Already producing searchable text with an 18,710-token vocabulary covering zh, zh-Hant, en, ja and 46 Latin-script languages (no Devanagari), and a published parity/evidence bundle (`evaluation.json`, `SHA256SUMS`, fixtures). |
| Add optional low-end tier | PP-OCRv6 **tiny** det + rec | Apache-2.0 | 1,780,590 + 4,462,639 B ONNX | ORT (app already ships ORT) — no LiteRT export | <https://huggingface.co/PaddlePaddle/PP-OCRv6_tiny_det_onnx>, <https://huggingface.co/PaddlePaddle/PP-OCRv6_tiny_rec_onnx> | 6.2 MB total vs 34 MB. Same family, so the DB post-process and CTC loop carry over. Worth a low-RAM/4 GB tier; verify the vocabulary first (see below). |
| Keep as fallback | Tesseract 5 + `tessdata_fast` | Apache-2.0 | 4,113,088 B per script (`eng`) | JNI, independent engine | <https://github.com/tesseract-ocr/tessdata_fast> | Script coverage PP-OCRv6 may miss, with no GMS dependency. An escape hatch, not the bulk path. |
| No | Surya OCR 2.5 | **OpenRAIL-M, free only under $5 M revenue/funding** | 1,378,772,208 B | vLLM/llama.cpp/MLX; no Android path | <https://huggingface.co/datalab-to/surya-ocr-2.5> | 1.38 GB and seconds-per-page class. Wrong tool for per-photo indexing on any phone. |
| No | dots.ocr | MIT **plus an additional licence agreement** (acceptable-use terms on top of MIT) | 4,292,758,192 + 1,785,673,544 B | vLLM/transformers | <https://huggingface.co/dots-studio/dots.ocr> | 6.08 GB Qwen2.5-VL derivative. Even the licence is not plain MIT. |
| No | GOT-OCR2 | Apache-2.0 | 1,432,121,416 B | transformers | <https://huggingface.co/stepfun-ai/GOT-OCR2_0> | 1.43 GB, 580 M params, autoregressive decode. |
| No | PaddleOCR-VL | Apache-2.0 | 1,917,255,968 B + 212,170,944 B layout | transformers | <https://huggingface.co/PaddlePaddle/PaddleOCR-VL> | Same family, 0.9 B parameters. Same verdict as Surya/dots. |
| No | TrOCR-small-printed | MIT | 245,839,136 B | PyTorch; community ONNX only | <https://huggingface.co/microsoft/trocr-small-printed> | 246 MB for line-level Latin recognition with no detector. Strictly worse than PP-OCRv6 Small. |
| No | EasyOCR | Apache-2.0 | CRAFT detector + per-script recognisers, PyTorch | no official ONNX/LiteRT | <https://github.com/JaidedAI/EasyOCR> | PyTorch-only pipeline; nothing to gain over PP-OCRv6. |

**Vocabulary warning on tiny.** `PP-OCRv6_tiny_rec_onnx` publishes `inference.json` (108,959 B), not a
`characters.json`. That is materially smaller than the Small pack's 168,510 B vocabulary and there is
no obvious guarantee it is the same 18,710-token set. Treat the tiny tier as "same family, different
head until proven otherwise".

**Not in scope, deliberately:** every OCR VLM on the trending charts is 1.4–6 GB and decodes
autoregressively. None belongs in a background pass over 50k photos.

---

## 6. Object / thing detection

| Decision | Model | Licence | Size | Runtime path | Evidence | Strongest reason |
|---|---|---|---|---|---|---|
| **Keep** | RF-DETR Nano | **Apache-2.0** | 48,634,176 + 7,594,960 B LiteRT | LiteRT 2.3.2 split graph, 384² (shipping) | <https://huggingface.co/litert-community/RF-DETR-Nano-LiteRT> | 48.4 COCO AP at 384², prebuilt and already producing labels. Nothing cheaper in the Apache column matches it. |
| Add optional (later) | RF-DETR-Seg Nano | **Apache-2.0** | 33.6 M params; no mobile file published | PyTorch → ONNX/LiteRT is yours | <https://github.com/roboflow/rf-detr> (segmentation table) | 40.3 mask AP at 312². Only interesting if box-prompted EdgeTAM proves too slow for wardrobe masks. No export exists today. |
| Add optional (conditional) | D-FINE-S | **Apache-2.0** | 10 M params, 25 GFLOPs, 640² | PyTorch → ONNX export, no mobile artifact | <https://github.com/Peterande/D-FINE> | 48.5 COCO AP — statistically the same as RF-DETR-N with a CNN/`hgnetv2` backbone instead of a ViT. The only reason to try it is if DINOv2 attention is slow on PowerVR. |
| No | DEIM | Apache-2.0 | T/S/M variants | PyTorch → ONNX | <https://github.com/ShihuaHuang95/DEIM> | CVPR'25 convergence work; no published mobile artifact and no accuracy edge over D-FINE at this size. |
| No | YOLO26n | **AGPL-3.0** | 3,349,280 B int8w LiteRT | LiteRT (Arm) | <https://huggingface.co/Arm/yolo26n-int8w-litert> | Card: 39.90 COCO mAP50-95, 47.48 FPS on one Arm CPU core on a **Vivo X300** (third-party). 8.5 AP below RF-DETR-N and copyleft. |
| No | YOLO27 | **AGPL-3.0** (expected) | not released | — | <https://docs.ultralytics.com/models> | Ultralytics' own docs still name YOLO26 (Jan 2026) as the latest release; YOLO27 is a waitlist/"coming soon" announcement. Nothing to evaluate. |
| No | RF-DETR Atto / Femto / Pico | **PML 1.0** — commercial self-hosting requires the Enterprise add-on | 7.4–8.4 M params | LiteRT/ONNX | <https://github.com/roboflow/rf-detr> | The small, phone-shaped RF-DETR variants are *not* Apache. Anyone reaching for "Pico because it is smaller" walks into a licence wall. |

**Licence correction for the record:** RF-DETR is not uniformly Apache-2.0. Nano, Small, Medium,
Large, **every** RF-DETR-Seg size and RF-DETR Keypoint are Apache-2.0; Atto, Femto, Pico, XL and 2XL
are Roboflow PML 1.0. The earlier review's "Apache-2.0" is true for the pinned model only.

**AGPL position.** `docs/architecture/ml-runtime.md` says the project is personal and non-commercial
so AGPL is acceptable; `AGENTS.md` says the licence is unchosen and AGPL is "a consideration". Both
can be true today, but every YOLO row in this table becomes a shipping blocker the moment the repo
is public. Prefer the Apache column while the decision is open.

---

## 7. Segmentation / matting (later tier)

| Decision | Model | Licence | Size | Runtime path | Evidence | Strongest reason |
|---|---|---|---|---|---|---|
| **Keep** | EdgeTAM (encoder + decoder) | Apache-2.0 | 192,225 + 19,532,576 + 213,114 + 20,958,208 B | ORT, CPU-big (shipping) | <https://huggingface.co/onnx-community/EdgeTAM-ONNX> | Working promptable segmentation at 40 MB total. Nothing here changes that. |
| Add optional tier | SAM 2.1 Hiera-Tiny encoder + decoder | Apache-2.0 | 80,278,528 + 16,968,160 B LiteRT fp16 | LiteRT, same decoder contract | <https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Image-Encoder> | Already a candidate in the prior review; the int8 ONNX decoder (8,662,016 B) is an alternative if LiteRT wiring stalls. |
| Add optional (later) | BiRefNet_lite-**matting** | MIT | 88,965,896 B safetensors | PyTorch → ONNX needed | <https://huggingface.co/ZhengPeng7/BiRefNet_lite-matting> | Alpha-specific variant, *smaller* than BiRefNet_lite (177,634,392 B). The right next experiment after "prompt mask → crop → refine" is wired. |
| Keep candidate | ormbg | Apache-2.0 | 176,240,148 B LiteRT | LiteRT | <https://huggingface.co/litert-community/ormbg-LiteRT> | Unchanged from the prior review: fast tier with a real mobile export. |
| No | BEN2 | MIT | 219,121,675 B fp16 ONNX / 222,932,053 B base ONNX | ONNX, **1024×1024 input** | <https://huggingface.co/onnx-community/BEN2-ONNX> | Twice the bytes of BiRefNet_lite and 1024² activations. Quality claim is real; the memory story is not. |
| No | SAM 3 / 3.1 | **SAM License** (custom Meta licence, not OSI; gated download) | 3,439,938,512 B | — | <https://github.com/facebookresearch/sam3/blob/main/LICENSE> | 3.44 GB. The community LiteRT port (`mlboydaisuke/SAM3-LiteRT`) is 606,581,568 B text encoder + 68,374,240 B head + 101,187,584 B token embedding ≈ 776 MB. Still not a phone model. |
| No | BiRefNet-Lite (LiteRT) | MIT | 184,001,424 B fp32 `.tflite` | LiteRT | <https://huggingface.co/litert-community/BiRefNet-Lite> | Strictly worse than the pinned fp16 ONNX (114,538,221 B) it would replace. |

**Where the win is.** The prior review is right: the user-visible quality jump is
`prompt mask → crop → alpha refinement`, not a backbone swap. `BiRefNet_lite-matting` at 89 MB is the
only new artifact here that plausibly improves that chain, and it needs an export before it can be
judged.

---

## 8. What to qualify on device next

Each gate is a fixed corpus and a numeric accept/reject. Do not accept a model on a WIDER/COCO
number alone.

1. **ArcFace channel order (do this first, costs nothing).**
   100 faces from ≥ 10 labelled identities, already-aligned crops. Embed twice: BGR (current) and
   RGB (publisher). Gate: for RGB, same-identity p5 cosine must exceed different-identity p95 by a
   clear margin, and equal-error-rate must drop versus BGR. If RGB wins, that is a
   `preprocessing_version` bump and a face-index rebuild — not a silent change.
2. **YuNet input geometry.**
   100 gallery photos including ≥ 20 group shots. Run three variants: 640 square-stretch (current),
   640 aspect-preserved, and 2×2 tiling at 640. Gate: recall at IoU ≥ 0.5 on faces ≥ 32 px must not
   fall; false positives per image must not rise above the current run; p95 latency recorded per
   variant. Accept only if the chosen variant improves recall or holds it with fewer FPs.
3. **buffalo_l vs buffalo_s.**
   Same 212 face rows / 10 people from the 11 Nov run, plus a labelled same/diff pair set. Gate:
   pairwise same/diff AUC and TAR@FAR=1e-3; **no new false merges** in the cluster proposal. Report
   the 174 MB download and load cost against the accuracy delta.
4. **SFace int8 (licence fallback only).**
   Same aligned crops. Gate: TAR@FAR=1e-3 no worse than buffalo_s by more than 2 points, otherwise it
   is not a viable fallback either. Note the 128-D space means a separate index space.
5. **PP-OCRv6 tiny.**
   100 texty assets from the current index. Gate: character error rate ≤ Small + 1.5 points on the
   same crops, and confirmed identical vocabulary/CTC blank/space convention before any DB write.
6. **RF-DETR GPU parity (already on the list).**
   Keep the existing gate: 8 golden inputs, box IoU ≥ 0.9 against the CPU reference; disable the
   delegate if it fails.

Corpus rules: same files, same crops, same preprocessing version, one variable at a time. Every run
records model SHA-256, runtime version, `Build.FINGERPRINT`, and thermal state. A result without
those four is not evidence.

---

## 9. What I could not verify

- **Any phone latency.** No Pixel 9, Pixel 11 Pro or PowerVR measurement was taken. The only device
  figure quoted in this document is Arm's 47.48 FPS on one Arm core on a Vivo X300 (third-party).
- **Whether BGR is actually wrong in production.** The publisher code is unambiguous (RGB via
  `swapRB=True`), but the app's device run produced real identities with BGR. It may be that the
  MobileFaceNet export tolerates the swap, or that the current clustering threshold was tuned around
  the degradation. Only gate 1 settles it.
- **`face_detection_yunet_2026may.onnx`.** Documented in the model card, absent from the repo's only
  branch. Do not cite it as available.
- **The `PP-OCRv6` tiny vocabulary.** Its `inference.json` is a Paddle program blob, not a character
  list; the character set is not published as a file.
- **`raccoon_l` contents.** Downloaded and inspected `raccoon_s` only (36.5 MB). `raccoon_l` is
  255 MB and was not fetched; it may contain a larger recogniser.
- **Any YOLO26-face ONNX or LiteRT export.** None found on HF, GitHub or Ultralytics. All hits are
  `.pt` fine-tunes, CoreML, or face *parsing* (semantic masks), not detection.
- **Cross-harness WIDER comparability.** YuNet 0.7503 (OpenCV eval), SCRFD 77.13 (InsightFace paper
  table), YOLO11n-face 0.77786 (Mobilint qbruntime). Different code, different thresholds. The
  ordering is suggestive; it is not a controlled comparison.
- **RetinaFace accuracy.** The AMD card publishes no AP for its MNet-0.25 export, so it cannot be
  ranked at all.
- **dots.ocr's licence as a whole.** MIT is declared, but the repo also ships a separate 15 KB
  "dots.ocr LICENSE AGREEMENT" with additional terms. A lawyer would need to reconcile them; for an
  on-device decision it is moot at 6 GB.
- **Twitter/X.** Not reliably retrievable this session; not treated as evidence.
- **Whether RF-DETR-Seg or D-FINE have usable ONNX exports in the wild.** None verified; both would
  need an export pipeline this repo does not have (`ml/scripts/export_litert.py` is already known
  broken on Windows).
