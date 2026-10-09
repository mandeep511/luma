# Segmentation: model decision (Oct 2026)

Gallery is personal, non-commercial, open-source. Every licence is acceptable (non-commercial, AGPL, Meta SAM License); the decision rests on popularity, benchmarks and phone feasibility. Nothing was downloaded or run; numbers are cited from vendor pages, papers and repo APIs fetched 2026-10-09.

Evidence limits: Reddit (www/old/JSON, search) is blocked from the research tooling and returned no usable threads. Community signal comes from Hacker News (Algolia), GitHub issues, HF download counts and GitHub star counts. Latencies are not comparable across rows (different device, delegate, timing method); read the Source column.

## 1. Decision

| Need | Pick | Runner-up | Why |
|---|---|---|---|
| (a) Interactive tap/box/scribble in editor | **EdgeTAM image mode** (SAM-2 decoder contract, Apache-2.0), LiteRT GPU / QNN NPU | **SAM 2.1 Hiera-Tiny** (same decoder contract; "quality mode") | EdgeTAM encoder 2.6-8 ms on Snapdragon NPU (Qualcomm), ~110-220 ms on Pixel 8a GPU (community port) vs SAM 2.1-T 35-67 ms NPU but 580-710 ms Pixel 8a GPU. SAM 2.1 is the most popular/best-supported (20k stars, 124-136k HF dl/mo, 1-click SA-23 mIoU 61.9 vs EdgeTAM 55.5 at B+; equal at 5 clicks, 81.7 vs 83.5). Build one SAM-2-style pipeline and swap the encoder per device tier |
| (b) Automatic subject lift (one tap, no prompt) | **BiRefNet_lite** (MIT) via ONNX Runtime / LiteRT, fp16, with soft alpha | **ML Kit Subject Segmentation** (GMS flavour; zero model work) | BiRefNet is the community default for cutouts (HF 753k dl/mo full, 404k lite; 4.3k stars; HN practitioners call it best on edges, SAM 3 outputs binary masks and traces edges worse). No phone latency published, so it is gated on-device (see 5). Lift from a tapped object uses (a) then optional BiRefNet refine on the crop |
| (c) Garment masks (detector box -> mask) | **Fashionpedia-fine-tuned detector (YOLO26-seg/-det, nano/small) -> EdgeTAM box-prompted mask** | **SegFormer-B2/B3 clothes** (semantic parse, no detector; 340k dl/mo) or RF-DETR-Seg (Apache-2.0) as detector | Box prompting a SAM is the standard pattern; EdgeTAM decoder is ~2-3 ms on NPU. Ultralytics is the most popular detector stack (62k stars, TFLite export proven); AGPL is accepted for this project. No ready-made Fashionpedia YOLO26 weights were verified: expect a short fine-tune |
| (d) Low-end / no-NPU fallback | **MediaPipe Interactive Segmenter "MagicTouch"** (int8, 768x768, ~30.5 MB .task) | **MobileSAM** (encoder 28 MB TFLite GPU + ORT-CPU decoder) | Google's own CPU-first model (Pixel 10: 208 ms CPU, 581 ms GPU, whole pipeline); same family ships in Snapseed's interactive segmentation. MobileSAM is the most-ported lightweight SAM (217 GitHub repos mention it) but its TinyViT encoder is slow on Qualcomm NPU (173-401 ms) |

SAM 3 / 3.1 is not used on device: 848M params, gated checkpoints, SAM License, no mobile export, binary masks. It is a desktop-side teacher/evaluator (text prompts for building garment test sets).

## 2. Popularity (GitHub API / HF API, 2026-10-09; HF downloads = last 30 days)

| Model | Stars | Forks | Last push | Open issues | HF dl/mo (likes) | Android/mobile ports found | Licence |
|---|---|---|---|---|---|---|---|
| SAM 3 / 3.1 | 11.9k | 1.8k | 2026-10-07 | 360 | 2.17M (3.9k) | ~0 usable (4 repos in search, none real) | SAM License |
| SAM 2 / 2.1 | 20.0k | 2.6k | 2026-05-30 | 487 | 2.1-T 124k (26), 2.1-S 136k (18) | Qualcomm AI Hub, litert-community, 5+ repos | Apache-2.0 |
| MobileSAM | 5.9k | 588 | 2026-05-05 | 119 | Qualcomm card 57 (12) | 217 repos mention it; Android: mobileSAM-Android-MNN (34), Segment-Anything-Android (65), mobilesam-android | Apache-2.0 |
| EdgeTAM | 993 | 87 | 2026-01-27 | 25 | facebook 54 (33); onnx-community 3.7k | LiteRT zoo, Qualcomm, Flutter demo; 23 repos | Apache-2.0 |
| EdgeSAM | 1.2k | 61 | 2025-05-24 | 29 | ~0 | iOS/Core ML only | NTU S-Lab (non-commercial) |
| EfficientSAM | 2.5k | 163 | 2024-12-24 | 54 | ~0 | none found | Apache-2.0 |
| EfficientViT-SAM (efficientvit repo) | 3.4k | 258 | 2025-09-05 | 108 | n/a | none; "no longer maintained" | Apache-2.0 |
| TinySAM | 560 | 35 | 2025-01-19 | 7 | n/a | none | Apache-2.0 |
| RepViT(-SAM) | 1.1k | 84 | 2024-06-14 | 46 | n/a | none | Apache-2.0 |
| NanoSAM | 919 | 80 | 2023-11-20 | 33 | n/a | Jetson/TensorRT only | Apache-2.0 |
| SAM-HQ / Light HQ-SAM | 4.3k | 260 | 2025-09-12 | 110 | n/a | none | Apache-2.0 |
| SlimSAM (Xenova ONNX) | n/a | n/a | n/a | n/a | 65.5k (30) | browser/ONNX | Apache-2.0 |
| EfficientSAM3 | 691 | 58 | 2026-08-11 | 20 | 0 (26) | none; ONNX/Core ML "planned" | HF card Apache-2.0; derived from SAM 3, GitHub licence unset |
| BiRefNet | 4.3k | 336 | 2026-09-02 | 32 | 753k (650); lite 404k; matting 26.6k | ONNX in-browser/desktop; Android: 2 hobby repos | MIT |
| RMBG-2.0 / 1.4 (BRIA) | n/a | n/a | n/a | n/a | 420k (1.5k) / 282k (2.0k) | ISNet TFLite ports | CC BY-NC 4.0 (fine for Gallery) |
| BEN2 | 289 | 34 | 2026-01-02 | 6 | 93k (249) | none | MIT (base); better model is API-only |
| InSPyReNet | 788 | 88 | 2025-05-14 | 4 | n/a | rembg backend | MIT |
| MODNet | 4.4k | 677 | 2024-05-06 | 71 | Xenova ONNX 120k | LiteRT zoo (26 MB, Pixel 8a ~79 ms) | Apache-2.0, people only |
| rembg (wrapper) | 25.0k | 2.4k | 2026-09-20 | 1 | n/a | desktop | MIT |
| MediaPipe | 37.2k | 6.2k | 2026-10-08 | 373 | n/a | first-party Android | Apache-2.0 |
| Ultralytics (YOLO26) | 62.3k | 11.8k | 2026-10-09 | 84 | n/a | TFLite/ONNX first-party | AGPL-3.0 |
| RF-DETR | 9.7k | 1.2k | 2026-10-08 | 90 | n/a | ONNX | Apache-2.0 |
| SegFormer-B2 clothes (mattmdjaga) | n/a | n/a | 2025-09-19 | n/a | 340k (509) | ONNX 110 MB | HF "other"; ATR dataset terms |
| SCHP | 1.3k | 265 | 2024-08-30 | 42 | pirocheto ports 3.7k | none | MIT code |
| cloth-segmentation (U2Net) | 671 | 115 | 2023-04-17 (archived) | 18 | LiteRT port 112 | LiteRT zoo, Pixel 8a ~88 ms | MIT |
| LiteRT-Models zoo (john-rocky) | 26 | 3 | 2026-10-05 | 5 | n/a | 91 models, Android samples | MIT (per-model upstream) |

Community sentiment (HN, paraphrased):
- SAM 3 launch thread ([HN 45982073](https://news.ycombinator.com/item?id=45982073), 692 pts): too heavy for real time, valued as a teacher for small CNNs; one commenter found BiRefNet v2 still traces drawings and edges better for background removal; another found SAM 2 sufficient and saw little need for SAM 3; licence described as custom, commercial use allowed, with military/export restrictions.
- FeyNoBg thread ([HN 49072462](https://news.ycombinator.com/item?id=49072462)): BiRefNet is the reference for background removal; a user ported non-LLM models to Android; licence objections to a CC-BY-NC fine-tune of BiRefNet (irrelevant to a non-commercial app); BEN and others named as alternatives.
- EdgeTAM GitHub issues: most-discussed items are Core ML export (#14), ONNX export (#7), TFLite request (#3), and #24 claiming the headline iPhone "FPS" excludes the image-encoder step. Treat the iPhone 40 FPS number as decoder-rate; rely on Qualcomm encoder timings and the Pixel 8a port.
- MobileSAM issues: top threads are "run on mobile / TFLite / TorchScript" (#141, PR #112, #32) and "too slow" (#115): popular, but mobile conversion was never solved upstream.

## 3. Benchmarks

Encoder/decoder latency on phones (1024x1024 input unless noted):

| Model | Params | Device / runtime | Encoder | Decoder | Source |
|---|---|---|---|---|---|
| EdgeTAM w8a8 TFLite | enc 8.3M, dec 6.2M | Snapdragon 8 Elite Gen 5 / 8 Elite / 8 Gen 3, NPU | 2.6 / ~3 / 4.5 ms | 1.4-3.4 ms | [Qualcomm HF](https://huggingface.co/qualcomm/EdgeTAM) |
| EdgeTAM float TFLite | | same | 8.1 / n/a / 16.0 ms (8 Gen 1: 91 ms) | | same |
| EdgeTAM w8a8, 8 Gen 1 | | NPU | **~2.0 s anomaly** (validate quantised builds per SoC) | | same |
| EdgeTAM LiteRT GPU | 9.1M | Pixel 8a | ~110-220 ms (incl. shader compile) | ~60 ms | [LiteRT-Models](https://github.com/john-rocky/LiteRT-Models) |
| SAM 2.1 Hiera-T w8a8 TFLite | enc 33.5M, dec 6.2M | 8 Elite Gen 5 / 8 Gen 3 / 8 Gen 1, NPU | 34.7 / 56.7 / 108 ms | 1.4-3.5 ms | [Qualcomm HF](https://huggingface.co/qualcomm/Segment-Anything-Model-2) |
| SAM 2.1 Hiera-T float | | same | 67 / 124 / 264 ms | 3-11 ms | same |
| SAM 2.1 Hiera-T fp16 LiteRT GPU | | Galaxy S26 (8 Elite Gen 5) / Pixel 8a | 178-208 ms / 577-710 ms | 10 ms / 30 ms (GPU), 8 ms S26 NPU | [litert-community encoder](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Image-Encoder), [decoder](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Mask-Decoder) |
| MobileSAM float | enc 6.95M, dec 6.16M | 8 Elite Gen 5 / 8 Gen 3, ONNX NPU | 346 / 173 ms (TFLite 401 / 490 ms) | 2.7-4.1 ms | [Qualcomm HF](https://huggingface.co/qualcomm/MobileSam) |
| EdgeSAM | 9.6M | iPhone 14 Core ML | >30 FPS (decoder rate caveat applies) | | [paper](https://arxiv.org/abs/2312.06660) |
| MagicTouch int8 (768) | n/a | Pixel 10 CPU / GPU | 208 / 581 ms whole pipeline | | [Google AI Edge](https://developers.google.com/edge/mediapipe/solutions/vision/interactive_segmenter) |
| ormbg (IS-Net class) | ~44M | Pixel 8a GPU | 246 ms incl. readback, 1024^2 | | LiteRT-Models |
| DIS IS-Net | | Galaxy S26 GPU / NPU | 72 / 24 ms | | LiteRT-Models |
| MODNet | | Pixel 8a GPU | ~79 ms | | LiteRT-Models |
| U2Net cloth seg | | Pixel 8a GPU | ~88 ms (coarse 4 classes) | | LiteRT-Models |
| BiRefNet / lite, BEN2, RMBG-2.0 | ~44M lite, 94.6M BEN2 | none published for phones | A100 ~87 ms; ~17 FPS on RTX 4090 | | BiRefNet repo, [invideo](https://invideo.io/blog/ai-background-removal-models/) |

Quality (papers; zero-shot interactive, SA-23 mIoU, 1-click (5-click)): SAM 1 58.1 (81.3); SAM 2.1 61.9 (83.5); EdgeTAM 55.5 (81.7) ([EdgeTAM paper](https://huggingface.co/papers/2501.07256), SAM 2.1 figures are for the larger B+ checkpoint, Hiera-T numbers not verified). EdgeSAM +2.3 COCO / +3.1-3.2 LVIS mIoU over MobileSAM (EdgeSAM paper). TinySAM 42.3 COCO AP, EfficientSAM/RepViT-SAM/EfficientViT-SAM: paper claims only, no phone data. EdgeTAM video J&F: DAVIS 87.7, SA-V val 72.3 (vs SAM 2.1-B+ 90.2 / 76.8).

Known complaints: SAM-family masks are binary 256x256 low-res logits upsampled, so hair/thin straps/fur are soft-edged; SAM 3 is a segmenter not a matte and loses fine edges; BiRefNet-HR can over-correct; EdgeTAM 1-click is weaker than SAM 2.1 on ambiguous objects (use positive+negative refine points, multimask output).

Formats and sizes:

| Model | Formats available | Notes |
|---|---|---|
| EdgeTAM | PyTorch 56 MB; ONNX (onnx-community: enc 19.5 MB, dec 21 MB fp32; fp16 9.7 / 10.5; int8 4.9 / 8.7); Qualcomm TFLite/ONNX/QNN-DLC float+w8a8 (zip 45 MB / 11.4 MB); community LiteRT (enc 10 MB, dec 17 MB; repo reference not resolvable, rebuild from conversion script) | Pixel 8a port needed: single-axis means (multi-axis SUM over ~65k elems gives NaN), ConvTranspose rewrite, prompt encoder in Kotlin |
| SAM 2.1 Hiera-T | PyTorch 156 MB; ONNX (enc fp16 67 MB, dec fp16 10.5 MB); litert-community TFLite fp16 (enc 80 MB, dec 17 MB); Qualcomm TFLite w8a8 zip 34 MB | Keep batch dim in attention (rank-3 attention silently wrong on ML Drift) |
| MobileSAM | ONNX, TFLite (Qualcomm float zip 40 MB), QNN-DLC; community enc 28 MB + ORT dec 16 MB | |
| BiRefNet_lite | safetensors 178 MB; ONNX 224 MB fp32 / 115 MB fp16; no TFLite | Swin-based; no mobile conversion published |
| MagicTouch | .task (TFLite) 30.5 MB via MediaPipe Tasks | Model-card terms in Google PDF; record them |

## 4. Architecture

- One SAM-2-style contract: encoder once per image -> (embedding + 2 FPN maps) -> decoder per prompt -> 3 masks + IoU. EdgeTAM and SAM 2.1-T share it, so tier selection is a model-file swap.
- Run the encoder lazily when the user enters the mask tool; embeddings live in RAM for the one open image, keyed by (asset id, revision), dropped on exit/`onTrimMemory`. Persist resulting masks, not embeddings.
- Background indexing: detector -> per-box decoder call -> intersect with wearer's person mask; class label from detector. Run only on NPU-capable or charging/idle devices; GPU-only phones restrict to selected-person photos.
- LiteRT NPU/GPU failures fall back silently to CPU: check delegate residency and read back output when timing. Validate w8a8 builds per SoC (8 Gen 1 anomaly).
- Delegate order: Qualcomm QNN NPU (Qualcomm devices) -> LiteRT GPU (ML Drift) -> ONNX Runtime CPU. Non-Qualcomm NPUs (Tensor, Exynos, Dimensity) have no published SAM numbers.

## 5. Must validate on-device (before locking)

1. EdgeTAM image-mode encoder + decoder on Pixel (Tensor GPU), Snapdragon flagship NPU, Exynos, Dimensity; record first-run, steady-state with readback, peak RAM.
2. EdgeTAM vs SAM 2.1-T mask quality on 100 gallery photos (hair, straps, glass, mirrors, layered clothes) with 1 tap and 3 taps; set the tier switch rule.
3. BiRefNet_lite fp16 on a mid-tier phone: latency, RAM, ONNX Runtime vs LiteRT. Gate: if over ~1.5 s or over ~1 GB, fall back to ormbg/IS-Net (246 ms Pixel 8a) for auto lift and keep BiRefNet for desktop.
4. Fine-tune a YOLO26 (nano/small) detector on Fashionpedia (27 apparel classes, CC BY 4.0 claimed) and measure box -> EdgeTAM mask IoU on hand-masked garments incl. sari/dupatta/kurta.
5. MagicTouch model-card terms and edge quality vs EdgeTAM on a low-end device.

## 6. First experiment downloads (not yet downloaded)

Desktop (PyTorch/ONNX, quality comparison):

| Repo / file | Size |
|---|---|
| `facebook/EdgeTAM` / `edgetam.pt` | 56.1 MB |
| `onnx-community/EdgeTAM-ONNX` / `onnx/vision_encoder.onnx` + `.onnx_data`; `onnx/prompt_encoder_mask_decoder.onnx` + `.onnx_data` (fp32) | 19.5 MB + 21.0 MB (+ small graph files); fp16 variants 9.7 + 10.5 MB |
| `facebook/sam2.1-hiera-tiny` / `sam2.1_hiera_tiny.pt` (or `model.safetensors`) | 156 MB |
| `onnx-community/sam2.1-hiera-tiny-ONNX` / `onnx/vision_encoder_fp16.onnx(+_data)`, `onnx/prompt_encoder_mask_decoder_fp16.onnx(+_data)` | 67.0 MB + 10.5 MB |
| `ZhengPeng7/BiRefNet_lite` / `model.safetensors` | 177.6 MB |
| `onnx-community/BiRefNet_lite-ONNX` / `onnx/model_fp16.onnx` | 114.5 MB (fp32 224 MB) |
| `PramaLLC/BEN2` / `BEN2_Base.onnx` (comparison only) | 222.9 MB |
| `mattmdjaga/segformer_b2_clothes` / `onnx/model.onnx` | 110 MB |
| `ChaoningZhang/MobileSAM` weights via Qualcomm `mobilesam-onnx-float.zip` (optional baseline) | ~40 MB class |

Phone (LiteRT / QNN, latency):

| Source / file | Size |
|---|---|
| Qualcomm `edgetam-tflite-w8a8.zip` (v0.64.0, `qaihub-public-assets.s3.us-west-2.amazonaws.com/qai-hub-models/models/edgetam/releases/v0.64.0/`) | 11.4 MB |
| Qualcomm `edgetam-tflite-float.zip` (same path) | 44.8 MB |
| Qualcomm `edgetam-onnx-w8a8.zip` (same path) | 36.8 MB |
| Qualcomm `sam2-tflite-w8a8.zip` (`.../models/sam2/releases/v0.64.0/`; SAM 2.1 Hiera-T) | 34.0 MB |
| `litert-community/SAM2.1-Hiera-Tiny-Image-Encoder` / `sam2_tiny_image_encoder_v2_fp16.tflite` | 80.3 MB |
| `litert-community/SAM2.1-Hiera-Tiny-Mask-Decoder` / `sam2_tiny_mask_decoder_v2_fp16.tflite` | 17.0 MB |
| Qualcomm `mobilesam-tflite-float.zip` (`.../models/mobilesam/releases/v0.64.0/`) | 40.5 MB |
| MediaPipe MagicTouch `https://storage.googleapis.com/mediapipe-models/interactive_segmenter_v2/magic_touch/int8/latest/interactive_segmentation.task` | 30.5 MB |
| `litert-community/ormbg-LiteRT` / `ormbg.tflite` (auto-lift fallback) | 176.2 MB |
| `litert-community/MODNet-LiteRT` / `modnet.tflite` (people-only baseline) | 26.2 MB |
| Reference app: `github.com/john-rocky/LiteRT-Models` (EdgeTAM/SAM2/MobileSAM Android samples, conversion scripts, GPU-compat notes) | source only |

Total phone experiment set about 0.3 GB; desktop set about 0.9 GB. Qualcomm zips are universal assets (not chipset-compiled); compile/pre-compile for the target SoC with the QAIRT 2.50 toolchain.

## Sources

- Repos (stars/forks/dates via GitHub API): https://github.com/facebookresearch/sam3 , /sam2 , /EdgeTAM , https://github.com/chongzhou96/EdgeSAM , https://github.com/ChaoningZhang/MobileSAM , https://github.com/yformer/EfficientSAM , https://github.com/mit-han-lab/efficientvit , https://github.com/xinghaochen/TinySAM , https://github.com/THU-MIG/RepViT , https://github.com/NVIDIA-AI-IOT/nanosam , https://github.com/SysCV/sam-hq , https://github.com/ZhengPeng7/BiRefNet , https://github.com/PramaLLC/BEN2 , https://github.com/roboflow/rf-detr , https://github.com/ultralytics/ultralytics , https://github.com/SimonZeng7108528/efficientsam3
- Qualcomm AI Hub on HF: https://huggingface.co/qualcomm/EdgeTAM , https://huggingface.co/qualcomm/Segment-Anything-Model-2 , https://huggingface.co/qualcomm/MobileSam
- LiteRT: https://github.com/john-rocky/LiteRT-Models , https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Image-Encoder , https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Mask-Decoder
- Papers: https://huggingface.co/papers/2501.07256 (EdgeTAM), https://arxiv.org/abs/2312.06660 (EdgeSAM), https://arxiv.org/abs/2511.15833 (EfficientSAM3)
- HF model pages: https://huggingface.co/facebook/sam3 , https://huggingface.co/onnx-community/EdgeTAM-ONNX , https://huggingface.co/onnx-community/sam2.1-hiera-tiny-ONNX , https://huggingface.co/ZhengPeng7/BiRefNet_lite , https://huggingface.co/onnx-community/BiRefNet_lite-ONNX , https://huggingface.co/mattmdjaga/segformer_b2_clothes
- SAM License: https://github.com/facebookresearch/sam3/blob/main/LICENSE
- Google: https://developers.google.com/edge/mediapipe/solutions/vision/interactive_segmenter , https://developers.google.com/ml-kit/vision/subject-segmentation/android
- Community: https://news.ycombinator.com/item?id=45982073 , https://news.ycombinator.com/item?id=49072462 , https://github.com/facebookresearch/EdgeTAM/issues/24 , https://github.com/ChaoningZhang/MobileSAM/issues/141 , https://invideo.io/blog/ai-background-removal-models/
