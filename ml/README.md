# Luma ML experiments

Status: **prepared, nothing downloaded or installed.** Facts verified 2026-10-09 via HF API / PyPI / vendor docs. No inference has been run; all latency numbers below are vendor claims.

> **Decision (11 November 2026):** objects → RF-DETR Nano LiteRT (Apache-2.0, prebuilt, split
> graph); text → PP-OCRv6 Small LiteRT (Apache-2.0, prebuilt, 18,710-token vocabulary); people →
> keep YuNet + buffalo_s ArcFace-512; segmentation → keep EdgeTAM/BiRefNet/MagicTouch. Add the
> missing `litert-gpu` artifact. Exact pins and adapter work:
> [model decision](../docs/development/model-decision-2026-11-11.md). The shortlist below is the
> historical exploration, not the shipped choice.

## Shortlist

| Model | Role | Repo / URL | Size | License | Gated | Runtime target |
|---|---|---|---|---|---|---|
| EmbeddingGemma 2 (HF ref) | text+image(+audio) embeddings, 768d, Matryoshka 512/256/128 | `google/embeddinggemma-2` | 1.49 GB BF16 (740M total; load text+vision = 440M) | Apache-2.0 | No | PyTorch desktop reference (quality baseline) |
| EmbeddingGemma 2 text+vision 440M LiteRT-LM | on-device search | `litert-community/embeddinggemma-2-text-vision-440m-litert-lm` | 388 MB generic (INT4 text QAT + INT8 vision QAT); NPU builds 447-798 MB each (Tensor G5/G6, Qualcomm SM8550/8650/8750/8850, MediaTek, Intel) | Apache-2.0 | No | LiteRT-LM: CPU/GPU generic; NPU per-SoC |
| EmbeddingGemma 2 740M / text-270M LiteRT-LM | audio-capable / text-only fallback | `litert-community/embeddinggemma-2-740m-litert-lm`, `...-text-270m-litert-lm` | 485 MB generic / 165 MB generic | Apache-2.0 | No | LiteRT-LM |
| EmbeddingGemma 2 ONNX | desktop CPU quant test | `onnx-community/embeddinggemma-2-ONNX` | q4: text 174 MB + vision 109 MB | Apache-2.0 | No | onnxruntime |
| InsightFace buffalo_l (SCRFD-10G + ArcFace R50) | face detect + identity 512d, best-accuracy baseline | `immich-app/buffalo_l` (`detection/model.onnx` 17 MB, `recognition/model.onnx` 174 MB) | 191 MB | InsightFace non-commercial | No | ONNX; convert to tflite or use buffalo_s (MobileFaceNet) for phone |
| EdgeFace-Base | mobile face identity | `Idiap/EdgeFace-Base` (`edgeface_base.pt` 73 MB) | 18M params | CC BY-NC-SA 4.0 | No | PyTorch -> convert |
| YOLO26n / s (+seg, pose) | general objects | `Ultralytics/YOLO26` (`yolo26n.pt` 5.3 MB, `s` 19.5 MB, `n-seg` 6.4 MB) | 2.4M/9.5M params; COCO mAP 40.9 / 48.6; NMS-free | **AGPL-3.0** (or paid Enterprise) | No | TFLite/LiteRT export (fp16/int8); GPU delegate, NPU unproven |
| RF-DETR Nano LiteRT | permissive general objects (YOLO alternative) | `litert-community/RF-DETR-Nano-LiteRT` | 48.6 + 7.6 MB fp16 | Apache-2.0 | No | LiteRT CompiledModel GPU/NPU; card claims S26 GPU ~26 ms, Pixel 8a ~27 ms model / ~100 ms end-to-end |
| YuNet | face boxes + 5 landmarks | `opencv/face_detection_yunet` (233 KB fp32, 100 KB int8) | tiny | MIT (README; confirm LICENSE) | No | ONNX/OpenCV; trivially convertible to tflite; CPU is enough |
| MediaPipe BlazeFace | face boxes (short/full range) | storage.googleapis.com/mediapipe-models/face_detector/blaze_face_short_range/float16/latest/blaze_face_short_range.tflite | ~<1 MB | Model-card licence not confirmed (docs site CC-BY, code Apache) | No | tflite / MediaPipe Tasks |
| SFace (MobileFaceNet) | face identity, 128d | `opencv/face_recognition_sface` (39 MB fp32 / 10 MB int8) | | Apache-2.0 per directory README | No | ONNX -> tflite; **training-data provenance unresolved** |
| RF-DETR / D-FINE / RT-DETR / YOLOX | permissive detector alternatives | roboflow/rf-detr, Peterande/D-FINE, lyuwenyu/RT-DETR, Megvii-BaseDetection/YOLOX | | Apache-2.0 | No | see below |

## Findings

**EmbeddingGemma 2.** One checkpoint (740M) with modular encoders: text 270M, +vision 440M, +audio 570M, full 740M. 768d native, truncation to 512/256/128 (renormalise; same dim for query and doc). Google: 256d keeps ~95% on image/video/audio retrieval, 128d drops to ~75% for multimodal, so validate 128 before using. Image token budget 70-1120 (default 280; LiteRT build supports 70 or 140). LiteRT supports text token windows 128..8192. Use bf16/fp32 on PyTorch, never fp16 (NaN). Query prompt `SearchQuery`, documents `Document`. The 440M LiteRT build accepts text + images only; video = sampled frames as images; audio needs the 740M build. No MediaPipe build exists (LiteRT-LM only). Desktop Python runner for `.litertlm` is not confirmed (`litert-lm` PyPI 0.18.0 is a 95 KB CLI wheel that downloads/runs from HF); therefore `bench_embeddings.py` benchmarks the HF reference for quality and CPU latency, and the `.litertlm` is for on-phone tests.

**Detection.** YOLO26 (Oct 2025; n/s/m/l/x; pose, seg, obb, cls, depth variants; LiteRT export listed; latest `ultralytics` 8.4.174). No official face or fashion YOLO26 weights. Community: `Shubham12864/YOLO26n-face` (AGPL, 511 dl), `Bingsu/adetailer` has `deepfashion2_yolov8s-seg.pt` (licence unverified, pickle-unsafe warning). **DeepFashion2 dataset itself is research-oriented; treat clothes weights trained on it as non-commercial until proven otherwise.** Faces: use a dedicated small face detector (YuNet / BlazeFace), not YOLO. Fashion: no clean permissive pretrained option found; plan is fine-tuning RF-DETR-Nano (Apache) or a segformer on a commercially usable dataset. `mattmdjaga/segformer_b2_clothes` is `license:other` -> review before use.

**Face identity: EmbeddingGemma is not suitable.** It is a semantic (what/where) embedding space; it does not separate identities or enforce identity invariance across pose/age. Use a face-recognition model on aligned 112x112 crops (5-point landmarks from YuNet). Options:

| Model | Licence | Verdict |
|---|---|---|
| SFace (OpenCV Zoo) | Apache-2.0 files | Best shippable-licence start; accuracy modest; verify training set (MS1M-class data has had takedown/consent issues) |
| EdgeFace (Idiap) | **CC BY-NC-SA 4.0** | Non-commercial + share-alike; fine for lab comparison only; trained on WebFace260M subsets |
| ArcFace / InsightFace buffalo packs (SCRFD, ArcFace) | **non-commercial research only** (OK for personal use) | Best accuracy; use as the quality baseline |
| AdaFace | MIT code (weights via mirror, NVIDIA variant has different terms) | Check upstream weights; training sets (WebFace/MS1M) carry research-only data terms |
| MobileFaceNet trained on a licensed dataset | n/a | Fallback if SFace provenance is rejected |

## Licensing notes

**Decision (user): Luma is personal, non-commercial. AGPL / non-commercial weights are ACCEPTABLE; pick on quality, speed and mobile fit.** Licences stay recorded in the table. The flags below matter only if the app is ever distributed or commercialised. Note AGPL still requires source release if the APK is distributed to others.

1. (Now accepted for personal use.) **Ultralytics is AGPL-3.0 for code, pretrained weights and exports** (including the `.tflite`). The app is Apache-2.0; AGPL weights shipped in the APK or Ultralytics code used in the app would impose AGPL on the combined work (network-use clause irrelevant on-device but copyleft on distribution is not). Options: buy Enterprise licence, make the app AGPL, or avoid YOLO. Recommendation: use Ultralytics here only for measurement; ship RF-DETR (Apache-2.0) or a trained-from-scratch permissive detector. Models fine-tuned from AGPL weights remain AGPL.
2. RF-DETR: Nano-Large and code are Apache-2.0; XL/2XL need `rfdetr[plus]` under PML 1.0, avoid. Weights are COCO-trained; COCO annotations are CC-BY, images have Flickr terms, generally accepted.
3. Face recognition weights: SCRFD/ArcFace (InsightFace) non-commercial; EdgeFace CC BY-NC-SA. SFace Apache-2.0 but training-data provenance unresolved.
4. DeepFashion2-derived weights: dataset terms restrict use; unsigned community licences (`other`, none) are not clearance.
5. EmbeddingGemma 2 is Apache-2.0 (the older 300M model is under the Gemma terms, `license:gemma`). Confirm the LICENSE file in the repo at pin time.
6. Pickle `.pt` files (Ultralytics, community) can execute code on load; scripts only load files from the pinned official repos. Prefer safetensors/ONNX for community weights.
7. Gating: none of the repos in the shortlist reported `gated: true`. If a login prompt appears anyway, stop and ask.

## Permissive detector alternatives

| Model | Licence | Mobile suitability |
|---|---|---|
| RF-DETR Nano/Small | Apache-2.0 | Best: prebuilt LiteRT fp16, 384px, GPU/NPU claims; split-graph needs host NMS code; DETR quantises poorly |
| D-FINE (N/S) | Apache-2.0 | Accurate; no ready LiteRT build seen; transformer heavy; convert yourself |
| RT-DETRv2 | Apache-2.0 expected (verify repo LICENSE) | Heavier than YOLO nano; GPU-oriented |
| YOLOX-Nano/Tiny | Apache-2.0 | Old (2021), mobile-proven (NCNN/TFLite), lower accuracy, anchor-free NMS needed |
| PicoDet (PaddleDet) | Apache-2.0 | Designed for mobile; Paddle->ONNX->tflite conversion effort |
| MobileNet SSD / EfficientDet-Lite (TF/MediaPipe) | Apache-2.0 | Most turnkey on LiteRT; lower accuracy |

## Experiment plan

Setup (after approval): `python -m venv ml/.venv`, install `ml/requirements.txt` into it, run scripts with `ml/.venv/Scripts/python -I`. Put 50-200 of your own photos in a folder passed via `--images` (never copied into the repo).

Downloads are cached once per pinned revision. `download_models.py` resolves the commit, fetches each file into `ml/.model-cache/<repo>@<sha>/` (git-ignored) and hard-links it into `ml/models/<name>/`; the same repo+commit+path is never downloaded twice, whatever `--out` you pass or however often `ml/models/` is deleted. Deleting `ml/.model-cache/` is the only way to force a refetch, and it is safe to delete when short of space. The cache is also the reason a re-run reports `linked`/`present` instead of a multi-hundred-megabyte transfer.

1. **E1 embeddings quality (desktop CPU):** `download_models.py --dry-run emb-hf` then `--yes emb-hf`; `bench_embeddings.py` with ~10 queries and an `--expect` file. Compare 768/512/256/128 (recall, rank overlap, bytes/vector), CPU latency per image/text.
2. **E2 faces:** `yunet` vs SCRFD (`insightface-buffalo`) on the folder, inspect crops. Then ArcFace R50 vs SFace vs EdgeFace on aligned crops (script to add) for clustering sanity; with non-commercial now OK, ArcFace/SCRFD are the quality default, SFace/EdgeFace the mobile-size candidates.
3. **E3 detection:** `yolo26n/s` via Ultralytics vs RF-DETR-Nano LiteRT (graph A/B per the model card, needs LiteRT runtime: WSL/Linux or phone). Report boxes on personal photos for classes needed by features (person, pet, document, food, vehicle).
4. **E4 export:** `export_litert.py yolo --precision fp16` / `int8` with calibration folder; check parity vs .pt on the same images. Needs tensorflow/onnx2tf (separate approval).
5. **E5 on-phone:** push `embeddinggemma-2-text-vision-440m.litertlm` and RF-DETR graphs to a test phone; measure cold load, per-image latency, memory with GPU vs CPU vs the SoC NPU build.
6. Decide: embedding dim (256 vs 512), detector (YOLO26 is now the default candidate; RF-DETR as Apache comparison), face-ID model.

## Layout

```
ml/README.md  ml/requirements.txt  ml/scripts/{download_models,bench_embeddings,bench_detection,export_litert}.py
ml/.venv/ (gitignored)  ml/models/ (gitignored)  ml/out/ (gitignored)
ml/.model-cache/ (gitignored shared download cache; hard-linked into ml/models/)
```
