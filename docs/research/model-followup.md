# Models → features: follow-up after feature discovery

7 October 2026. Reconciles Search/People, Viewer/Editor, Folders/Organization, Wardrobe and the product spec (`../spec.md`) against the model inventory. No inference, conversion, quantization or physical-phone benchmark was run; no huge checkpoints were downloaded. Initial research remains in `model-research.md`.

## Hard corrections before interface commitments

1. The **440M LiteRT package lists text and images**. Visual video search can decode timestamped frames and embed them as images; native audio inputs require an audio-enabled package. A model-family video capability is not proof the downloaded 440M artifact accepts a video file.
2. Audio embeddings retrieve sound meaning; they do not produce a transcript. “Search words spoken in a video” requires separate speech recognition and text timestamps, not merely audio vectors.
3. ML Kit text recognition v2 does not support every Indian script. Latin plus Devanagari serves a useful English/Hindi/Marathi baseline, with measured script-specific coverage. Bengali/Tamil/Telugu/etc require additional engines/packs.
4. ML Kit Document Scanner is a **Google Play services downloaded UI flow**, not an exposed headless four-corner model usable inside any custom crop screen. Keep independent corner editing/perspective transform.
5. Eye-state classification is separate from identity, blur and facial contours. ML Kit contour detection concentrates on the most prominent face; do not use it for a claim that every group member's eyes are scored.
6. No source reviewed establishes a commercially cleared, small Android wardrobe reconstruction model. Use original masks/collages by default, and conditioned generation as an optional evaluated path.

The spec matches these constraints. Video moments use frame sampling with the 440M package, with audio/transcription gated separately. OCR follows the India-script and non-GMS fallback policy. SFace remains a candidate with directory Apache2 license and unresolved training-data/commercial provenance review; it is not final approval to ship.

## Feature → minimum practical implementation

| Feature | Initial dependency | Load/compute scope | Required distinction |
|---|---|---|---|
| All/Folders/date rail, file operations | MediaStore/SAF/database/EXIF; no ML | Catalog and visible thumbnails | Never require an AI download to browse |
| Exact copies | File size prefilter + cryptographic hash | Background bytes, verified access | Semantic similarity cannot prove byte duplicates |
| Similar/burst candidates | Time metadata + perceptual hash/local pixel metrics; optional Gemma | Small candidate sets | Similarity suggests review, never deletion |
| Description/image/region search | EmbeddingGemma2 text+vision440M | Incremental index, single query/crop | Approximate retrieval; dimensions normalized consistently |
| Receipt/screenshot words | MLKitv2 Latin/Devanagari + SQLite FTS | Per-script jobs; demand recheck selected image | Literal match index, confidence/coverage, no invented text |
| India other scripts / independently distributed non-GMS OCR | Tesseract5 + selected `tessdata_fast` | Only enabled language/script packs | Evaluate natural photos; no all-language quality claim |
| QR/barcode action or suggested redaction | ZXing-C++ | Selected viewer/share image; optional indexing | Decode is not authorization to open a URL |
| Keep everyone crop | Person/face geometry + ratio constraint solver | Selected image | Pose optional; a box cannot measure aesthetic merit |
| Document crop/perspective | OpenCV contours/quadrilateral proposal + manual corners + transform | Selected image | Detection is confidence-gated; OCR does not establish paper corners |
| Horizon/straighten suggestion | Line candidates + confidence checks, manual angle fallback | Selected image | A long line may be a wall, not the true horizon |
| People | Face boxes/landmarks + dedicated identity model | Opt-in background crops | YOLO boxes and Gemma semantics are insufficient for identity |
| Best burst frame | Normalized sharpness/exposure + optional eyes-open | User-selected small comparison set | Blur is an image metric; eyes-open is an uncertain classifier |
| Protect faces/words | Detector + OCR + manual solid masks | Selected share copy | Review every mask and export; detection may miss content |
| Wardrobe discovery | Fashion instance masks + wearer association + Gemma candidate retrieval | Selected self/photo scope | Person identity, garment ownership and exact-item identity differ |
| Clean cutout | Garment mask/refinement or matting candidate | Selected garment | Matting does not separate arbitrary layered clothes |
| Outfit board | Original cutout layout | Immediate local render | No generator required |
| Studio garment/outfit preview | Licensed image-conditioned editor / inverse try-off / try-on | Explicit optional generation job | Reconstruction can invent unseen details; preserve source evidence |
| Video visual moments | MediaCodec frame decode/shot sampling +440M image vectors | Bounded single decoder, timestamped jobs | Frame hits seek into original; don't load whole video tensor |
| Optional audio similarity |740M LiteRT package or supported570M configuration | Separate enabled worker | Audio semantic retrieval is not ASR |
| Video face redaction | Face detections + tracking + reviewed intervals | Later export pipeline | No guaranteed anonymity; tracking IDs are not identity vectors |

## OCR and barcode additions

ML Kit Android docs list bundled `com.google.mlkit:text-recognition:16.0.1` and `text-recognition-devanagari:16.0.1`, about4MB per script per architecture. Unbundled counterparts download through GMS; requests before readiness can return no results. The installation section currently requires API23 even though its page summary still mentions21; follow the concrete integration requirement and dependency manifest. [Android OCR](https://developers.google.com/ml-kit/vision/text-recognition/v2/android), [supported languages](https://developers.google.com/ml-kit/vision/text-recognition/v2/languages).

Proposal: ship/evaluate bundled Latin+Devanagari for immediate useful offline readiness, explicitly test non-GMS devices. Maintain a Tesseract5 integration as an independent engine path, rather than relying on GMS downloads or assuming a bundled proprietary SDK is an OSS artifact. Select `eng`, `hin`, `mar` or Devanagari script according to evaluation, then optional requested scripts/languages. `tessdata_fast` is already integerized LSTM data and explicitly Apache2 for all repository data; it is a speed/quality compromise. No handset latency or exact pack byte sizes were measured here. [Tesseract engine](https://github.com/tesseract-ocr/tesseract), [trained artifact license and script inventory](https://github.com/tesseract-ocr/tessdata_fast).

ZXing-C++ provides a compact non-neural barcode path with Android integration and Apache2 repository license. This avoids a new neural download; actual library binary size depends on ABI/formats/build flags. [Original repository](https://github.com/zxing-cpp/zxing-cpp). ML Kit bundled barcode scanning is another candidate, but its SDK terms and data-disclosure behavior require separate review; don't label all ML Kit weights Apache2 because documentation sample code is Apache2. [ML Kit barcode options](https://developers.google.com/ml-kit/vision/barcode-scanning/android).

## Faces, quality and crop assistance

ML Kit face detection offers bundled/downloaded choices, landmarks, classification and tracking. Classification supplies eyes-open/smile probabilities; contours describe only the most prominent face. Use landmarks+classification without contour mode for burst faces, accept missing probabilities, and quality-gate pose/size. Tracking across frames does not recognize identities across the user's photo library. [Android configuration](https://developers.google.com/ml-kit/vision/face-detection/android), [concepts](https://developers.google.com/ml-kit/vision/face-detection/face-detection-concepts).

Blur/exposure baseline should not add an aesthetic neural model initially: local gradient/sharpness at fixed scale and luminance clipping provide inexpensive explanatory signals. These are engineering proposals; thresholds need photos with intentional bokeh, motion, noise and exposure variation. Compare only similar candidates/regions, retain user choice.

For doc corners use downsampled contours, quadrilateral plausibility and manual adjustment; for straightening use line candidates with confidence gating. Both can fail on patterned tables, curved pages, sky/sea ambiguity and architectural perspective. No model download is needed for the baseline. [OpenCV contour geometry](https://docs.opencv.org/4.x/dd/d49/tutorial_py_contour_features.html), [line transform](https://docs.opencv.org/4.x/d9/db0/tutorial_hough_lines.html). Optional GMS Document Scanner exposes its own flow and import settings, requires API21 and at least1.7GB total device RAM; keep it an explicit alternate action if adopted. [Official scanner integration](https://developers.google.com/ml-kit/vision/doc-scanner/android).

Optional smallest publisher pose bundle to benchmark: MediaPipe Pose Landmarker **lite**, detector224×224 and landmarker256×256, float16; estimates33 landmarks. It can help frame/person association but doesn't identify garment instances. The guide's Apache2 code-sample footer does not automatically settle every downloaded bundle's weight license; record the linked model card/license and artifact hash before shipping. No size/RAM/latency measured. [Official bundle links and specifications](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker). Run only if a measured failure mode improves over person geometry; don't add it universally to each image.

## Video, audio and admission control

The existing440M artifact's modality table is text/images; full740M includes video/audio. Its published download sizes are388MB and485MB respectively. Family model configs can omit encoders, but a570M text/audio family configuration is not proof of a separate published570M Android file. [LiteRT package inventory](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm), [modular configuration guide](https://developers.googleblog.com/en/embeddinggemma-2-the-developer-guide/).

Start video with sparse/shot-aware frames indexed independently as image embeddings. Keep frame time, asset revision and decoder orientation. Increase local sampling around a hit on demand. Avoid promising arbitrary moment recall from a sparse index. Spoken-text search needs a separate chosen ASR model and language/compute review; no ASR is selected for the initial release. Full-model audio adds indexing cost and does not create text.

One admitted AI task class initially: query work preempts bulk work; selected viewer tasks preempt background scan. Queue bounded IDs, not decoded bitmaps. Detach idle model engines under memory pressure. OCR, face and semantic passes may reuse a downsampled image only while its bounded lifetime is valid; do not load every model simultaneously to save one decode. Generation runs as a separate job and never shares memory assumptions with ordinary browsing.

## Artifact checklist at implementation time

Pin revision/hash, exact checkpoint and preprocessing, license for code **and weights**, dataset constraints, native binary ABI/minSDK, allowed redistribution and SDK terms. Record cold-load and accelerator memory; developer-guide or desktop speed is not end-to-end phone evidence. Measure real retrieve/crop/recognize flows with 4/6/8GB phones, Devanagari mixed-script receipts, missing GMS, offline first-use, low storage and model cancellation. No model suggested in this report was experimentally run here.
