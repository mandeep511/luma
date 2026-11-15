# Model decision — 11 November 2026

This records the model choice for the object, text and people build-out. It supersedes the
2026-10-09 exploration shortlist where they disagree. Pins were checked against the Hugging Face
API and the resolve endpoints on 11 November 2026; hashes are the LFS `sha256` (or the SHA-256 of
the bytes for small non-LFS files). Nothing here is a device-performance claim.

## Choice

| Role | Model | Why |
|---|---|---|
| Objects | **RF-DETR Nano LiteRT** (Apache-2.0) | Highest-accuracy current mobile COCO choice: 48.4 COCO mAP vs YOLO26n 40.3, prebuilt split graph. A prebuilt YOLO26n LiteRT does exist (Arm), but it is smaller/faster rather than more accurate; it is an optional experiment, not the default. |
| Text/OCR | **PP-OCRv6 Small LiteRT** (Apache-2.0) | Prebuilt and numerically validated, offline, one 18,710-token vocabulary covering zh, zh-Hant, en, ja and 46 Latin-script languages (no Devanagari), pinnable; fits the existing `media_text`/FTS path. |
| People | **Keep YuNet + InsightFace buffalo_s ArcFace-512** | No mobile-size upgrade is both more accurate and cheaper to integrate; ArcFace already produces 512-D identities on aligned crops. |
| Segmentation | **Keep EdgeTAM + BiRefNet_lite + MagicTouch** | Right size/quality point. MagicTouch is now pinnable. |
| Runtime | LiteRT 2.3.2 + `litert-gpu` 2.3.2; ORT 1.31.1 | `litert-gpu` is missing from the module today, which makes the GPU accelerator unavailable. |

Faces and segmentation need **no model change**; the work is enabling, managing, indexing and
surfacing them. Objects and text need model slots, pack entries and executors.

## Verified pins

### RF-DETR Nano (objects)

Revision `de052d53117ab26ccae6718713628ab6fe1683c5` in `litert-community/RF-DETR-Nano-LiteRT`.

| File | URL | Bytes | SHA-256 |
|---|---|---|---|
| graph A | `…/resolve/de052d53…/rfdetr_graphA_fp16.tflite` | 48,634,176 | `de71a9c0c3fb2e1c617f3a79b2ce3541ea33b7ceb9bd5e7edd752b067efe33a1` |
| graph B | `…/resolve/de052d53…/rfdetr_graphB_fp16.tflite` | 7,594,960 | `ced9a6b29f8196c6d66c9864a11f4fd2d7e23bb5ab2d0d83f49101f85321fc86` |

- A input `[1,3,384,384]` RGB, ImageNet mean/std, NCHW → `enc_class[1,576,91]`,
  `enc_coord[1,576,4]`, `memory[1,576,256]`.
- B inputs (`memory`, `refpoint_ts[1,300,4]`) → `boxes[1,300,4]` cxcywh, `logits[1,300,91]`.
- Host: top-300 by max class logit → gather coords → graph B → sigmoid → threshold 0.45 →
  cxcywh→xyxy → per-class NMS 0.6 → map COCO-91 ids to the contiguous COCO-80 ids `CocoLabels`
  expects.
- Use square resize (no letterbox padding), not the existing `letterboxRgb01`; box mapping is full
  frame.

### PP-OCRv6 Small (text)

Revision `3e5c5c6367eca9ec18e5c49e4d6119f96f4b5ed6` in `litert-community/PP-OCRv6-Small-LiteRT`.

| File | URL | Bytes | SHA-256 |
|---|---|---|---|
| detection 640 | `…/resolve/3e5c5c63…/ppocrv6_small_det_640_fp32.tflite` | 12,380,664 | `ec9430b6e592ffb28e83b6bab539262a30d267d2475c136b193926ad83835768` |
| recognition 320 | `…/resolve/3e5c5c63…/ppocrv6_small_rec_320_fp32.tflite` | 21,477,068 | `569bae77214a57476106ae66996f4ba4ef3ac66f81d150966c44e31a8fb0ae36` |
| vocabulary | `…/resolve/3e5c5c63…/characters.json` | 168,510 | `9c89db8aa95ad30c83ee305d53d366c6bba3f85ff2eab0375ef345fd50b0674a` |

- Detection input `[1,3,640,640]` RGB→BGR, mean/std → `[1,1,640,640]` probability map. DB
  post-process `thresh 0.2`, `box 0.45`, `unclip 1.4`, `max_candidates 3000`, `min_size 3`.
- Recognition `[1,3,48,W]` → `[1,W/8,18710]` softmax probabilities; greedy CTC, blank 0, space last.
- Wider lines can use the 640/960 recognition heads later; ship 320 first.
- GPU requires **explicit FP32**; CPU is an acceptable fallback. Validate parity on PowerVR before
  trusting the GPU path.

### Unchanged

- YuNet `opencv/face_detection_yunet@3cc26e7f…`, 232,589 B,
  `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4` (MIT).
- ArcFace `immich-app/buffalo_s@0ff17518…/recognition/model.onnx`, 13,616,099 B,
  `9cc6e4a75f0e2bf0b1aed94578f144d15175f357bdc05e815e5c4a02b319eb4f` (InsightFace
  non-commercial; personal use accepted).

  **Correction (11 November 2026):** the recognition graph expects **RGB** in [-1,1], not BGR.
  InsightFace's ONNX reference calls `blobFromImages(..., swapRB=True)` with mean=std=127.5. The
  app fed BGR (slot version `…-bgr`), which silently degraded identities: measured on 92 faces,
  same-person cosine mean 0.514 / different 0.326, and at the 0.57 threshold only 34.3% of
  same-person pairs passed while 5.7% of different-person pairs did. The pipeline now feeds RGB
  (`…-rgb`) and re-embeds; the threshold must be recalibrated from the new distribution rather
  than kept at 0.57.
- EdgeTAM, BiRefNet_lite: already pinned in `ModelPacks.kt`.

### MagicTouch pin (cleanup)

Use the immutable versioned path, not `/latest/`:

`https://storage.googleapis.com/mediapipe-models/interactive_segmenter_v2/magic_touch/int8/1/interactive_segmentation.task`
— 30,525,312 B, SHA-256
`38431bc66b883404e8397f74c3579404315b9b52b04a46c6346fe906a7309b03`.

## Integration plan

1. **Runtime**: bump LiteRT to 2.3.2 and add `litert-gpu`; ORT 1.31.1. Keep the worker on CPU until
   GPU parity passes. Do not make GPU a blocker.
2. **Objects**: add a two-graph `ObjectDetector` slot (multi-input/output runner, square ImageNet
   preprocessing, host top-k/NMS, 91→80 map), replace the unpinned YOLO entry, update the pack and
   license. Materialize detections into the catalog so object search and evidence can use them.
3. **Text**: add an `ocr` pack and detection/recognition slots; implement DB polygons, perspective
   crops, CTC, `media_text` + FTS ingestion, `MlTask.Ocr`, and the DAG `ocr.latin` node. Wire the
   Search text surface and Viewer copy.
4. **People**: make the People pack downloadable/manageable, run the face DAG, and surface people
   and identity review truthfully. No embedder change.
5. **Model management**: list every pack (search/objects, people, text, editing) with real
   downloaded/verified/loaded/update/remove actions; no fake states.
6. **Corrections**:
   - `ml/scripts/export_litert.py` uses removed Ultralytics exports and cannot run on Windows.
     Rewrite around `YOLO.export(format="litert", quantize=32 | "w8a32" | 8)` on Linux/WSL/macOS if
     YOLO is ever A/B'd.
   - `ModelCatalog.ObjectDetector` names a non-existent 5.5 MB artifact. Replace it; do not keep a
     placeholder pin.
   - `Yolo26Detector`'s `SCORE_THRESHOLD = 0.25` is YOLO-specific; keep thresholds per model.
   - Record `Build.SOC_MODEL`; Tensor SDK also targets G6, so key any NPU artifact on the reported
     SoC rather than the marketing name.

## Verified on device (11 November 2026)

- All four packs (search, objects, people, text) downloaded, SHA-verified and `.ok`-marked on the
  Pixel 11 Pro.
- RF-DETR opened with the documented split tensors and produced real labels; PP-OCRv6 produced
  searchable text; YuNet+ArcFace produced real face observations and people. The catalog ended the
  partial run with 1,099 object rows over 726 photos, 49 text rows, 212 faces and 10 people.
- Corpus limitation discovered: buffalo_s identities had to be read little-endian across the
  process boundary; before that fix the catalog saw near-orthogonal vectors.

## Not yet verified

- Real latency and delegate placement on **this** Pixel 11 Pro for RF-DETR and PP-OCRv6.
- PowerVR parity for RF-DETR fp16 and PP-OCRv6 FP32.
- Whether the September 2025 Pixel OpenCL cold-init regression is gone on this OS build.
- Full-library accuracy/relevance and labelled identity quality; all results above are a partial
  index.
- Google Tensor NPU is AOT-only (Tensor SDK beta); do not plan around a JIT NPU path. CPU/GPU with
  an honest degraded state is the supported story.
